//! Carries buddy alerts ([`crate::buddy`]) over the relay: one small UDP socket per device,
//! one relay room per buddy link. Used unchanged by the desktop service and the Android app.
//!
//! A device can be on both sides at once: the adult's own devices send alerts to their
//! buddies ([`Station::buddies`]), and any device can be someone else's buddy
//! ([`Station::watches`]). Nothing here is sent unless one of those lists has something in it.

use crate::buddy::{self, Buddy, Envelope, Freshness, Note, Outbox, Packet, Watch};
use crate::relay;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::io;
use std::net::{SocketAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Something the device should show its user.
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Heard {
    /// Whose buddy this device is ("Luke").
    pub person: String,
    pub note: Note,
}

/// This device's buddy side: what it says as an adult, and who it looks out for.
#[derive(Serialize, Deserialize, Default, Debug)]
pub struct Station {
    /// This device's random id on buddy links (not the household id, not its name).
    pub me: String,
    /// This device's name, as its alerts show it.
    pub device: String,
    /// The household key, if this device is in a household (needed to send).
    #[serde(skip)]
    pub household: Option<Vec<u8>>,
    /// The household's buddies (from the policy). Empty: nothing is sent.
    #[serde(skip)]
    pub buddies: Vec<Buddy>,
    /// Only adults' devices speak to buddies (never a child's phone).
    #[serde(skip)]
    pub sending: bool,
    /// The relay for this household's links.
    #[serde(skip)]
    pub relay: Option<String>,
    pub outbox: Outbox,
    pub watches: Vec<Watch>,
    /// Sealed packets waiting for a mailbox (see [`mailbox_round`]).
    #[serde(skip)]
    pub mailbox_out: Vec<Outgoing>,
    #[serde(skip)]
    seq: u64,
    #[serde(skip)]
    fresh: Freshness,
    #[serde(skip)]
    last_alive: BTreeMap<String, u64>,
    #[serde(skip)]
    last_seen: BTreeMap<String, u64>,
    /// Links where the person's device was just heard: say "seen" soon, so it knows the buddy
    /// is listening without waiting for the next round.
    #[serde(skip)]
    reply_soon: Vec<String>,
    /// The first waiting alert per link when it last went out (a new one goes at once).
    #[serde(skip)]
    last_first: BTreeMap<String, String>,
    /// When this device's Thurea started.
    #[serde(skip)]
    pub awake_since: u64,
}

/// Where a link meets when the household has no relay of its own: ntfy.sh, a free, open-source
/// public message service with no account. It holds sealed packets for a few hours under a
/// topic name derived from the link key; it can't read them, and Thurea costs nothing to run.
/// Any ntfy server works ("https://ntfy.example.org"), and so does the household's own relay.
pub const DEFAULT_MAILBOX: &str = "https://ntfy.sh";

/// How a link's packets travel.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Via {
    /// The household's self-hosted UDP relay ("host:port"): live, every few seconds.
    Relay(String),
    /// An ntfy server ("https://ntfy.sh"): store and forward, a few messages an hour at most
    /// (ntfy.sh allows 250 messages a day per address).
    Mailbox(String),
}

impl Via {
    pub fn parse(s: &str) -> Via {
        let s = s.trim().trim_end_matches('/');
        if s.starts_with("https://") || s.starts_with("http://") {
            Via::Mailbox(s.to_string())
        } else {
            Via::Relay(s.to_string())
        }
    }
}

/// How often things are sent on each kind of link.
struct Timing {
    alive: u64,
    seen: u64,
    resend: u64,
    /// Alerts only go out once the buddy's device was heard this recently (a live relay drops
    /// packets for absent devices; a mailbox keeps them).
    listening: Option<u64>,
    skew: u64,
}

fn timing(v: &Via) -> Timing {
    match v {
        Via::Relay(_) => Timing { alive: buddy::ALIVE_EVERY, seen: buddy::SEEN_EVERY, resend: 3, listening: Some(buddy::LISTENING_FOR), skew: buddy::MAX_SKEW },
        // Per link and device: about 12 "still here" + 12 "seen" a day, alerts at once and again
        // every 4 hours until confirmed (the mailbox keeps them 12 hours).
        Via::Mailbox(_) => Timing { alive: 2 * 3600, seen: 2 * 3600, resend: 4 * 3600, listening: None, skew: 24 * 3600 },
    }
}

/// The topic a link uses on an ntfy server: unguessable without the link key.
pub fn topic(key: &[u8]) -> String {
    format!("thurea-{}", &crate::crypto::hex(&crate::crypto::mac(key, b"thurea buddy topic v1"))[..40])
}

/// One room to be in: a link, its key, how it travels, and whether this device is the buddy.
pub struct Room {
    pub id: String,
    pub key: Vec<u8>,
    pub via: Via,
    pub watching: bool,
}

/// A sealed packet to send.
#[derive(Debug, Clone)]
pub struct Outgoing {
    pub via: Via,
    /// The relay room (for [`Via::Relay`]).
    pub room: relay::Room,
    /// The ntfy topic (for [`Via::Mailbox`]).
    pub topic: String,
    pub bytes: Vec<u8>,
}

impl Station {
    pub fn new(device: &str, now: u64) -> Self {
        Station { me: crate::crypto::new_device_id(), device: device.into(), awake_since: now, ..Default::default() }
    }

    /// Follows the policy (call whenever it changes).
    pub fn set_policy(&mut self, household: Option<Vec<u8>>, buddies: Vec<Buddy>, sending: bool, relay: Option<String>, now: u64) {
        self.household = household;
        self.buddies = if sending { buddies } else { Vec::new() };
        self.sending = sending;
        self.relay = relay.filter(|r| !r.trim().is_empty());
        self.outbox.sync(&self.buddies, now);
    }

    /// Something happened on this device: queue it for every buddy (none: dropped, nothing kept).
    pub fn note(&mut self, alert: buddy::Alert, now: u64) {
        if self.sending && !self.buddies.is_empty() {
            let n = Note::new(&self.device, now, alert);
            self.outbox.push(&self.buddies.clone(), n);
        }
    }

    /// The same, with a chosen id (every device reporting one shared event uses the same id,
    /// so the buddy sees it once).
    pub fn note_as(&mut self, id: &str, alert: buddy::Alert, now: u64) {
        if self.sending && !self.buddies.is_empty() {
            let mut n = Note::new(&self.device, now, alert);
            n.id = id.into();
            self.outbox.push(&self.buddies.clone(), n);
        }
    }

    /// Becomes someone's buddy.
    pub fn watch(&mut self, invite: &buddy::Invite, now: u64) -> Result<String, String> {
        if self.buddies.iter().any(|b| b.id == invite.id) {
            return Err("that invite is for someone else: send it to your buddy".into());
        }
        if let Some(w) = self.watches.iter_mut().find(|w| w.id == invite.id) {
            // The same buddy again: a fresh invite may carry a new key or meeting place (the
            // household was set up again, or got its own relay). What was heard stays.
            w.ended = false;
            w.key = invite.key.clone();
            w.relay = invite.relay.clone();
            return Ok(format!("You're already {}'s buddy.", w.person));
        }
        if self.watches.len() >= 16 {
            return Err("you're already a buddy for 16 people".into());
        }
        self.watches.push(Watch::from_invite(invite, now));
        Ok(format!("You're now {}'s buddy. Thurea tells you when something happens, never what they looked at.", invite.person))
    }

    pub fn unwatch(&mut self, id: &str) -> bool {
        let n = self.watches.len();
        self.watches.retain(|w| w.id != id);
        n != self.watches.len()
    }

    fn household_key(&self, id: &str) -> Option<Vec<u8>> {
        self.household.as_ref().map(|h| buddy::link_key(h, id).to_vec())
    }

    /// The rooms to be in right now.
    /// Where this household's links meet: its own relay, else the free mailbox.
    pub fn meeting_place(&self) -> String {
        self.relay.clone().unwrap_or_else(|| DEFAULT_MAILBOX.to_string())
    }

    pub fn rooms(&self) -> Vec<Room> {
        let mut out = Vec::new();
        if self.sending {
            let via = Via::parse(&self.meeting_place());
            let ending = self.outbox.ending.keys().cloned();
            for id in self.buddies.iter().map(|b| b.id.clone()).chain(ending) {
                if let Some(key) = self.household_key(&id) {
                    out.push(Room { id, key, via: via.clone(), watching: false });
                }
            }
        }
        for w in &self.watches {
            if !w.ended {
                out.push(Room { id: w.id.clone(), key: w.key_bytes(), via: Via::parse(&w.relay), watching: true });
            }
        }
        out
    }

    fn envelope(&mut self, packet: Packet, now: u64) -> Envelope {
        // Sequence numbers from the clock: they keep rising across restarts.
        self.seq = (self.seq + 1).max(now * 1000);
        Envelope { from: self.me.clone(), seq: self.seq, sent_at: now, packet }
    }

    /// Packets due now, sealed.
    pub fn due(&mut self, now: u64) -> Vec<Outgoing> {
        let mut out = Vec::new();
        let since = |m: &BTreeMap<String, u64>, id: &str| m.get(id).map(|l| now.saturating_sub(*l));
        for r in self.rooms() {
            let t = timing(&r.via);
            let mut packets = Vec::new();
            if r.watching {
                let w = self.watches.iter_mut().find(|w| w.id == r.id).unwrap();
                let s = since(&self.last_seen, &r.id);
                let soon = self.reply_soon.contains(&r.id) && s.map_or(true, |s| s >= 2);
                if !w.to_ack.is_empty() || soon || s.map_or(true, |s| s >= t.seen) {
                    self.reply_soon.retain(|x| x != &r.id);
                    packets.push(w.seen());
                    self.last_seen.insert(r.id.clone(), now);
                }
            } else if self.outbox.ending.contains_key(&r.id) {
                if since(&self.last_alive, &r.id).map_or(true, |s| s >= t.alive) {
                    packets.push(Packet::Ended { device: self.device.clone() });
                    self.last_alive.insert(r.id.clone(), now);
                }
            } else {
                let s = since(&self.last_alive, &r.id);
                let alive_due = s.map_or(true, |s| s >= t.alive);
                let deliverable = t.listening.map_or(true, |w| self.outbox.heard_within(&r.id, now, w));
                if let Some(p) = self.outbox.outgoing(&r.id, &self.device, deliverable, alive_due) {
                    let has_notes = matches!(&p, Packet::Notes { notes, .. } if !notes.is_empty());
                    // New alerts go at once (a new one changes what's first in the queue);
                    // waiting ones again every `resend` until confirmed.
                    let first = has_notes && self.last_first.get(&r.id) != self.outbox.pending.get(&r.id).and_then(|q| q.first()).map(|n| &n.id);
                    let resend = has_notes && s.map_or(true, |s| s >= t.resend);
                    if alive_due || resend || first {
                        if let Some(n) = self.outbox.pending.get(&r.id).and_then(|q| q.first()) {
                            self.last_first.insert(r.id.clone(), n.id.clone());
                        }
                        packets.push(p);
                        self.last_alive.insert(r.id.clone(), now);
                    }
                }
            }
            for p in packets {
                let e = self.envelope(p, now);
                out.push(Outgoing { via: r.via.clone(), room: relay::room(&r.key), topic: topic(&r.key), bytes: buddy::seal(&r.key, &e) });
            }
        }
        out
    }

    /// A packet from an ntfy topic.
    pub fn receive_mailbox(&mut self, topic_name: &str, bytes: &[u8], now: u64) -> Vec<Heard> {
        let room = self.rooms().into_iter().find(|r| topic(&r.key) == topic_name).map(|r| relay::room(&r.key));
        match room {
            Some(room) => self.receive(&room, bytes, now),
            None => Vec::new(),
        }
    }

    /// The ntfy topics to poll: (server, topic).
    pub fn mailboxes(&self) -> Vec<(String, String)> {
        let mut out: Vec<(String, String)> = Vec::new();
        for r in self.rooms() {
            if let Via::Mailbox(server) = &r.via {
                let t = (server.clone(), topic(&r.key));
                if !out.contains(&t) {
                    out.push(t);
                }
            }
        }
        out
    }

    /// A packet from the relay. Returns alerts to show (this device is someone's buddy).
    pub fn receive(&mut self, room: &relay::Room, bytes: &[u8], now: u64) -> Vec<Heard> {
        let mut heard = Vec::new();
        for r in self.rooms() {
            if relay::room(&r.key) != *room {
                continue;
            }
            let Some(e) = buddy::open(&r.key, bytes) else { continue };
            if e.from == self.me || !self.fresh.accept_within(&e, now, timing(&r.via).skew) {
                continue;
            }
            if r.watching {
                if let Some(w) = self.watches.iter_mut().find(|w| w.id == r.id) {
                    if matches!(e.packet, Packet::Notes { .. }) && !self.reply_soon.contains(&r.id) {
                        self.reply_soon.push(r.id.clone());
                    }
                    for note in w.receive(&e.packet, now) {
                        heard.push(Heard { person: w.person.clone(), note });
                    }
                }
            } else {
                self.outbox.receive(&r.id, &e.packet, now);
            }
        }
        heard
    }

    /// Notices people who went quiet.
    pub fn tick(&mut self, now: u64) -> Vec<Heard> {
        let since = self.awake_since;
        self.watches.iter_mut().filter_map(|w| w.tick(now, since).map(|note| Heard { person: w.person.clone(), note })).collect()
    }

    /// What the device's own screens show (the adult's side and the buddy's side).
    pub fn view(&self, now: u64) -> serde_json::Value {
        let buddies: Vec<serde_json::Value> = self
            .buddies
            .iter()
            .map(|b| {
                serde_json::json!({
                    "id": b.id, "name": b.name, "person": b.person, "added": b.added,
                    "listening": self.outbox.listening(&b.id, now),
                    "last_heard": self.outbox.heard.get(&b.id).copied().unwrap_or(0),
                    "waiting": self.outbox.pending.get(&b.id).map_or(0, Vec::len),
                    "told": self.outbox.sent.get(&b.id).map(|v| v.iter().rev().take(30).map(|n| serde_json::json!({ "at": n.at, "line": n.told() })).collect::<Vec<_>>()).unwrap_or_default(),
                })
            })
            .collect();
        let watches: Vec<serde_json::Value> = self
            .watches
            .iter()
            .map(|w| {
                serde_json::json!({
                    "id": w.id, "person": w.person, "added": w.added, "last_heard": w.last_heard, "ended": w.ended,
                    "devices": w.devices,
                    "notes": w.notes.iter().rev().take(50).map(|n| serde_json::json!({ "at": n.at, "line": n.line(&w.person), "what": n.alert })).collect::<Vec<_>>(),
                })
            })
            .collect();
        serde_json::json!({ "buddies": buddies, "watches": watches, "relay": self.relay, "sending": self.sending })
    }
}

/// Runs the buddy socket until `stop` is set: sends what's due (packets for a mailbox wait in
/// [`Station::mailbox_out`] for [`mailbox_round`]), takes in what the relay forwards. `on_heard`
/// shows alerts; `save` is called whenever something worth keeping changed.
pub fn run(station: Arc<Mutex<Station>>, stop: &AtomicBool, on_heard: &mut dyn FnMut(&Heard), save: &mut dyn FnMut(&Station)) -> io::Result<()> {
    let sock = UdpSocket::bind(("0.0.0.0", 0))?;
    sock.set_read_timeout(Some(Duration::from_millis(500)))?;
    let mut buf = vec![0u8; 4096];
    let mut addrs: BTreeMap<String, (Option<SocketAddr>, Instant)> = BTreeMap::new();
    let mut last_round = Instant::now() - Duration::from_secs(10);
    let mut dirty = false;
    while !stop.load(Ordering::Relaxed) {
        if last_round.elapsed() >= Duration::from_secs(1) {
            last_round = Instant::now();
            let now = crate::now();
            let (due, quiet) = {
                let mut s = station.lock().unwrap();
                (s.due(now), s.tick(now))
            };
            for h in &quiet {
                on_heard(h);
                dirty = true;
            }
            for o in due {
                let relay = match &o.via {
                    Via::Relay(r) => r.clone(),
                    Via::Mailbox(_) => {
                        let mut s = station.lock().unwrap();
                        s.mailbox_out.push(o);
                        let n = s.mailbox_out.len();
                        if n > 200 {
                            s.mailbox_out.drain(..n - 200);
                        }
                        continue;
                    }
                };
                let stale = addrs.get(&relay).map_or(true, |(_, at)| at.elapsed() > Duration::from_secs(300));
                if stale {
                    let a = crate::net::resolve(&[relay.clone()], relay::PORT).into_iter().find(|a| a.is_ipv4());
                    addrs.insert(relay.clone(), (a, Instant::now()));
                }
                if let Some((Some(a), _)) = addrs.get(&relay) {
                    let _ = sock.send_to(&relay::wrap(&o.room, &o.bytes), a);
                }
            }
            if dirty {
                save(&station.lock().unwrap());
                dirty = false;
            }
        }
        match sock.recv_from(&mut buf) {
            Ok((n, _)) => {
                if let Some((room, inner)) = relay::unwrap(&buf[..n]) {
                    let heard = station.lock().unwrap().receive(&room, inner, crate::now());
                    for h in &heard {
                        on_heard(h);
                    }
                    dirty = true;
                }
            }
            Err(e) if matches!(e.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut) => {}
            Err(_) => std::thread::sleep(Duration::from_millis(200)),
        }
    }
    save(&station.lock().unwrap());
    Ok(())
}

/// An ntfy server, reached the platform's way (curl on computers, Java on Android).
pub trait Mailbox {
    /// Publishes one message (plain text, under 4 KB) to a topic.
    fn post(&mut self, server: &str, topic: &str, body: &str) -> Result<(), String>;
    /// The topic's messages after `since` (a message id, or "12h"): (id, body), oldest first.
    fn poll(&mut self, server: &str, topic: &str, since: &str) -> Result<Vec<(String, String)>, String>;
}

/// Where each mailbox topic was read up to: topic → last message id.
#[derive(Default, Debug, Serialize, Deserialize)]
pub struct MailboxCursor {
    pub after: BTreeMap<String, String>,
}

/// Sends what waits for a mailbox, then reads every topic once. Call about once a minute.
/// Returns alerts heard.
pub fn mailbox_round(station: &Mutex<Station>, mb: &mut dyn Mailbox, cursor: &mut MailboxCursor) -> Vec<Heard> {
    let out: Vec<Outgoing> = std::mem::take(&mut station.lock().unwrap().mailbox_out);
    let mut failed = Vec::new();
    for o in out {
        if let Via::Mailbox(server) = &o.via {
            let body = String::from_utf8_lossy(&o.bytes).into_owned();
            if let Err(e) = mb.post(server, &o.topic, &body) {
                crate::net::debug(&format!("buddy: post to {server} failed: {e}"));
                failed.push(o);
            }
        }
    }
    if !failed.is_empty() {
        // Try again next round (alerts are resent anyway; this keeps "seen" timely).
        let mut s = station.lock().unwrap();
        failed.extend(std::mem::take(&mut s.mailbox_out));
        s.mailbox_out = failed;
    }
    let boxes = station.lock().unwrap().mailboxes();
    let mut heard = Vec::new();
    for (server, topic_name) in boxes {
        let since = cursor.after.get(&topic_name).cloned().unwrap_or_else(|| "12h".into());
        let Ok(msgs) = mb.poll(&server, &topic_name, &since) else { continue };
        let now = crate::now();
        let mut s = station.lock().unwrap();
        for (id, body) in msgs {
            heard.extend(s.receive_mailbox(&topic_name, body.as_bytes(), now));
            cursor.after.insert(topic_name.clone(), id);
        }
    }
    cursor.after.retain(|t, _| station.lock().unwrap().mailboxes().iter().any(|(_, x)| x == t));
    heard
}

/// Reads ntfy's `/json?poll=1` answer: one JSON object per line; only "message" events.
pub fn parse_ntfy(text: &str) -> Vec<(String, String)> {
    text.lines()
        .filter_map(|l| serde_json::from_str::<serde_json::Value>(l).ok())
        .filter(|v| v["event"] == "message")
        .filter_map(|v| Some((v["id"].as_str()?.to_string(), v["message"].as_str()?.to_string())))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::buddy::{Alert, Invite};

    fn pair() -> (Station, Station, Buddy) {
        let hh = vec![9u8; 32];
        let b = Buddy { id: "00000000000000b1".into(), name: "Sam".into(), person: "Luke".into(), added: 1 };
        let mut luke = Station::new("Laptop", 0);
        luke.set_policy(Some(hh.clone()), vec![b.clone()], true, Some("relay.test:47830".into()), 0);
        let mut sam = Station::new("Sam's phone", 0);
        sam.watch(&Invite::new(&b, &hh, "relay.test:47830"), 0).unwrap();
        (luke, sam, b)
    }

    /// Delivers every due packet from `a` to `b` (as the relay would: same room only).
    fn deliver(a: &mut Station, b: &mut Station, now: u64) -> Vec<Heard> {
        let mut heard = Vec::new();
        for o in a.due(now) {
            heard.extend(b.receive(&o.room, &o.bytes, now));
        }
        heard
    }

    #[test]
    fn a_lockout_reaches_the_buddy_and_is_confirmed() {
        let (mut luke, mut sam, _) = pair();
        luke.note(Alert::Lockout { minutes: 5 }, 100);
        assert!(deliver(&mut luke, &mut sam, 100).is_empty(), "first only a 'still here': the buddy isn't listening yet");
        deliver(&mut sam, &mut luke, 101); // Sam's phone: "seen"
        let heard = deliver(&mut luke, &mut sam, 105);
        assert_eq!(heard.len(), 1);
        assert_eq!(heard[0].person, "Luke");
        assert!(heard[0].note.line("Luke").contains("locked for 5 min"));
        deliver(&mut sam, &mut luke, 106); // acks
        assert_eq!(luke.outbox.pending.values().map(Vec::len).sum::<usize>(), 0);
        assert!(luke.view(106)["buddies"][0]["told"][0]["line"].as_str().unwrap().contains("Your browser locked"));
    }

    #[test]
    fn a_fresh_invite_moves_the_link_and_keeps_what_was_heard() {
        let (mut luke, mut sam, b) = pair();
        luke.note(Alert::Lockout { minutes: 5 }, 1);
        deliver(&mut sam, &mut luke, 2);
        deliver(&mut luke, &mut sam, 5);
        assert_eq!(sam.watches[0].notes.len(), 1);
        // Luke's household gets a new key and relay; Sam pastes the new invite.
        let hh = vec![7u8; 32];
        luke.set_policy(Some(hh.clone()), vec![b.clone()], true, Some("new.test:47830".into()), 10);
        sam.watch(&Invite::new(&b, &hh, "new.test:47830"), 11).unwrap();
        assert_eq!((sam.watches.len(), sam.watches[0].notes.len()), (1, 1));
        luke.note(Alert::Lockout { minutes: 9 }, 100);
        deliver(&mut sam, &mut luke, 100);
        assert_eq!(deliver(&mut luke, &mut sam, 105).len(), 1);
    }

    #[test]
    fn nothing_is_kept_or_sent_without_a_buddy_or_on_a_childs_device() {
        let mut s = Station::new("Kid's phone", 0);
        s.set_policy(Some(vec![1; 32]), vec![], true, Some("r:1".into()), 0);
        s.note(Alert::Lockout { minutes: 5 }, 1);
        assert!(s.outbox.pending.is_empty() && s.due(1).is_empty());
        let (mut child, _, b) = pair();
        child.set_policy(Some(vec![9; 32]), vec![b], false, Some("r:1".into()), 0);
        child.note(Alert::Lockout { minutes: 5 }, 1);
        assert!(child.outbox.pending.is_empty() && child.due(1).is_empty());
    }

    #[test]
    fn a_stranger_in_the_room_learns_nothing_and_can_not_forge() {
        let (mut luke, _, b) = pair();
        let mut stranger = Station::new("x", 0);
        // A guessed invite with the wrong key.
        stranger.watch(&Invite::new(&b, &[8u8; 32], "relay.test:47830"), 0).unwrap();
        luke.note(Alert::Lockout { minutes: 5 }, 1);
        deliver(&mut stranger, &mut luke, 2);
        assert!(!luke.outbox.listening(&b.id, 3), "a packet under the wrong key isn't the buddy");
        assert!(deliver(&mut luke, &mut stranger, 70).is_empty());
    }

    #[test]
    fn removing_a_buddy_tells_them_once_they_listen() {
        let (mut luke, mut sam, _) = pair();
        deliver(&mut sam, &mut luke, 1);
        deliver(&mut luke, &mut sam, 2);
        luke.set_policy(Some(vec![9; 32]), vec![], true, Some("relay.test:47830".into()), 10);
        let heard = deliver(&mut luke, &mut sam, 100);
        assert!(sam.watches[0].ended);
        assert_eq!(heard.len(), 1, "the buddy is told, once");
        assert!(heard[0].note.line("Luke").contains("removed you as their buddy"));
        assert!(deliver(&mut luke, &mut sam, 200).is_empty());
        assert!(sam.tick(10 * 24 * 3600).is_empty(), "an ended link never goes 'quiet'");
    }

    /// An ntfy server in memory.
    #[derive(Default)]
    struct FakeNtfy {
        topics: BTreeMap<String, Vec<(String, String)>>,
        posts: usize,
    }

    impl Mailbox for FakeNtfy {
        fn post(&mut self, server: &str, topic: &str, body: &str) -> Result<(), String> {
            assert_eq!(server, DEFAULT_MAILBOX);
            assert!(body.len() < 4096, "ntfy takes messages under 4 KB");
            assert!(!body.contains("Laptop") && !body.contains("Luke"), "only ciphertext");
            self.posts += 1;
            let q = self.topics.entry(topic.into()).or_default();
            q.push((format!("m{}", self.posts), body.into()));
            Ok(())
        }
        fn poll(&mut self, _: &str, topic: &str, since: &str) -> Result<Vec<(String, String)>, String> {
            let q = self.topics.get(topic).cloned().unwrap_or_default();
            let from = q.iter().position(|(id, _)| id == since).map_or(0, |i| i + 1);
            Ok(q[from..].to_vec())
        }
    }

    #[test]
    fn with_no_relay_alerts_go_through_the_free_mailbox() {
        let hh = vec![4u8; 32];
        let b = Buddy { id: "00000000000000d1".into(), name: "Sam".into(), person: "Luke".into(), added: 1 };
        let mut luke = Station::new("Laptop", 0);
        luke.set_policy(Some(hh.clone()), vec![b.clone()], true, None, 0);
        assert_eq!(luke.meeting_place(), DEFAULT_MAILBOX);
        let invite = Invite::new(&b, &hh, &luke.meeting_place());
        let mut sam = Station::new("Sam's phone", 0);
        sam.watch(&invite, 0).unwrap();
        let (luke, sam) = (Mutex::new(luke), Mutex::new(sam));
        let mut ntfy = FakeNtfy::default();
        let (mut cl, mut cs) = (MailboxCursor::default(), MailboxCursor::default());
        let now = crate::now();
        let step = |st: &Mutex<Station>, c: &mut MailboxCursor, ntfy: &mut FakeNtfy, t: u64| {
            let due = st.lock().unwrap().due(t);
            st.lock().unwrap().mailbox_out.extend(due);
            mailbox_round(st, ntfy, c)
        };
        // Sam's phone is off when it happens: the mailbox holds it.
        luke.lock().unwrap().note(Alert::ProtectionOff { detail: "DNS is 8.8.8.8".into() }, now);
        step(&luke, &mut cl, &mut ntfy, now);
        let heard = step(&sam, &mut cs, &mut ntfy, now + 60);
        assert_eq!(heard.len(), 1);
        assert!(heard[0].note.line("Luke").contains("Protection stopped on Luke's Laptop"));
        step(&sam, &mut cs, &mut ntfy, now + 90); // its "seen", with the confirmation
        step(&luke, &mut cl, &mut ntfy, now + 120);
        assert!(luke.lock().unwrap().outbox.pending.values().all(Vec::is_empty), "confirmed through the mailbox");
        // Quiet between rounds: no posting every minute (ntfy.sh allows 250 a day).
        let before = ntfy.posts;
        for i in 1..60 {
            step(&luke, &mut cl, &mut ntfy, now + 120 + i * 60);
            step(&sam, &mut cs, &mut ntfy, now + 120 + i * 60);
        }
        assert!(ntfy.posts - before <= 2, "an hour costs at most a couple of messages, was {}", ntfy.posts - before);
    }
}
