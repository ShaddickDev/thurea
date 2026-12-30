//! Buddies: an adult's opt-in accountability partner, without surveillance.
//!
//! An adult can name a buddy (a friend, a spouse, a pastor). Nothing happens until they do:
//! Thurea has no buddy by default and never adds one by itself. The buddy then hears only
//! *that something happened*, never *what was looked at*:
//!
//! * the browser locked after a porn search (and for how long),
//! * protection stopped on one of the adult's devices, and when it came back,
//! * a rule was loosened (a buddy removed, a site unblocked),
//! * the adult's devices went quiet for a day (Thurea off or removed, or simply switched off).
//!
//! No addresses, searches, page titles, screenshots or app lists ever leave the device. The
//! adult's own Thurea shows exactly what the buddy has been told ([`Outbox::sent`]).
//!
//! **Keys.** A buddy link has no secret of its own in the policy (which is readable on every
//! computer): its key is derived from the household key and the link's id
//! ([`link_key`]), so every one of the adult's devices can send, and only the household's
//! own Thurea can hand the key out, inside an [`Invite`]. The buddy's device keeps the key
//! (a [`Watch`]); it can read the adult's alerts and say "seen", nothing else. It can't change
//! a rule, can't see the household, and can't speak on the household mesh.
//!
//! **Transport.** Alerts are sealed with the link key (XChaCha20-Poly1305) and carried by the
//! same relay as the household mesh, in the link's own room ([`crate::relay::room`] of the link
//! key). The relay sees ciphertext and room numbers only. Each of the adult's devices keeps
//! what it has to say until the buddy's device acknowledges it ([`Outbox`]), so a buddy whose
//! phone was off still hears everything when it comes back, and no server stores anything.

use crate::crypto;
use crate::policy::Policy;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// How long an alert waits for the buddy before it's dropped.
pub const KEEP_SECS: u64 = 14 * 24 * 3600;
/// Most alerts kept per link (oldest dropped first).
pub const KEEP_MAX: usize = 200;
/// Alerts per packet: keeps every datagram under a normal MTU.
pub const PER_PACKET: usize = 4;
/// How far a packet's clock may differ from ours.
pub const MAX_SKEW: u64 = 300;
/// The buddy's device tells the adult's devices it's there this often (and keeps its relay
/// room open; the relay forgets members after 120 s).
pub const SEEN_EVERY: u64 = 30;
/// The adult's devices say they're still there this often.
pub const ALIVE_EVERY: u64 = 60;
/// The buddy counts as listening this long after its last "seen".
pub const LISTENING_FOR: u64 = 90;
/// No word from any of the adult's devices for this long, while the buddy's device was on:
/// the buddy hears about it (once, until they're heard from again).
pub const QUIET_AFTER: u64 = 24 * 3600;
/// Notes a buddy's device keeps per person.
const WATCH_KEEP: usize = 100;
/// Most buddies a household may have.
pub const MAX_BUDDIES: usize = 8;
const INVITE_PREFIX: &str = "THUREA-BUDDY-";
/// Opens an invite in Thurea on a phone that has it (what the QR code holds).
const INVITE_LINK: &str = "thurea://buddy/";
/// Thurea for Android: installed like any app, a buddy's phone needs nothing else.
pub const PHONE_APP: &str = "https://github.com/ShaddickDev/thurea/releases/latest/download/thurea-android.apk";

/// A buddy, as the adult named them. Part of the family policy (no secret in it).
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Buddy {
    /// The link's id (16 hex characters): with the household key, it makes the link key.
    pub id: String,
    /// The buddy's name ("Sam").
    pub name: String,
    /// Whose buddy they are ("Luke"): what the buddy's device shows.
    pub person: String,
    /// When the adult added them (seconds since the epoch).
    pub added: u64,
}

/// The link's key: only devices with the household key (and the buddy, from the invite) have it.
pub fn link_key(household: &[u8], id: &str) -> [u8; 32] {
    crypto::mac(household, format!("thurea buddy link v1 {id}").as_bytes())
}

/// What happened, in as few words as possible.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
#[serde(tag = "what", rename_all = "snake_case")]
pub enum Alert {
    /// The browser locked after a porn search.
    Lockout { minutes: u32 },
    /// Protection stopped on this device (`detail`: Thurea's own short check line).
    ProtectionOff { detail: String },
    /// Protection is back on this device.
    ProtectionBack,
    /// A rule was loosened ("Removed Sam as a buddy", "Unblocked example.org").
    Loosened { change: String },
    /// No word from any of the person's devices for a while (made by the buddy's own device).
    Quiet { hours: u64 },
}

/// One alert, from one device.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct Note {
    pub id: String,
    /// The device's name ("Luke's laptop").
    pub device: String,
    pub at: u64,
    #[serde(flatten)]
    pub alert: Alert,
}

impl Note {
    pub fn new(device: &str, at: u64, alert: Alert) -> Self {
        Note { id: crypto::new_device_id(), device: device.into(), at, alert }
    }

    /// One line for a notification, from the buddy's side.
    pub fn line(&self, person: &str) -> String {
        match &self.alert {
            Alert::Lockout { minutes } => format!("{person}'s browser locked for {minutes} min after a search Thurea blocks ({})", self.device),
            Alert::ProtectionOff { detail } => format!("Protection stopped on {person}'s {}: {detail}", self.device),
            Alert::ProtectionBack => format!("Protection is back on {person}'s {}", self.device),
            Alert::Loosened { change } => format!("{person} loosened a rule: {change}"),
            Alert::Quiet { hours } => format!("No word from {person}'s devices for {hours} hours. They may just be switched off; it's worth checking in."),
        }
    }

    /// One line for the adult's own device: what their buddy was told.
    pub fn told(&self) -> String {
        match &self.alert {
            Alert::Lockout { minutes } => format!("Your browser locked for {minutes} min ({})", self.device),
            Alert::ProtectionOff { detail } => format!("Protection stopped on {}: {detail}", self.device),
            Alert::ProtectionBack => format!("Protection came back on {}", self.device),
            Alert::Loosened { change } => format!("You loosened a rule: {change}"),
            Alert::Quiet { hours } => format!("Your devices were quiet for {hours} hours"),
        }
    }
}

/// What travels between the adult's devices and the buddy's.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Packet {
    /// From one of the adult's devices: alerts the buddy hasn't confirmed yet (at most
    /// [`PER_PACKET`]). Empty: "still here".
    Notes { device: String, notes: Vec<Note> },
    /// From the buddy's device: "I'm listening", and which alerts arrived.
    Seen { acks: Vec<String> },
    /// From one of the adult's devices: this link has ended (the adult removed the buddy). The
    /// buddy's device keeps what it was told, and stops waiting for more.
    Ended { device: String },
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Envelope {
    /// The sending device's random id (not its name).
    pub from: String,
    pub seq: u64,
    pub sent_at: u64,
    pub packet: Packet,
}

#[derive(Serialize, Deserialize)]
struct Wire {
    /// Format: "b1".
    v: String,
    c: String,
}

fn cipher_key(link: &[u8]) -> [u8; 32] {
    crypto::mac(link, b"thurea buddy encryption v1")
}

pub fn seal(link: &[u8], e: &Envelope) -> Vec<u8> {
    let m = serde_json::to_vec(e).expect("envelope serializes");
    serde_json::to_vec(&Wire { v: "b1".into(), c: crypto::base64url(&crypto::encrypt(&cipher_key(link), &m)) }).expect("wire serializes")
}

pub fn open(link: &[u8], bytes: &[u8]) -> Option<Envelope> {
    let w: Wire = serde_json::from_slice(bytes).ok()?;
    if w.v != "b1" {
        return None;
    }
    let m = crypto::decrypt(&cipher_key(link), &crypto::unbase64url(&w.c)?)?;
    serde_json::from_slice(&m).ok()
}

/// Rejects replays and stale packets, per sender.
#[derive(Default, Clone, Debug, Serialize, Deserialize)]
pub struct Freshness {
    last: BTreeMap<String, u64>,
}

impl Freshness {
    pub fn accept(&mut self, e: &Envelope, now: u64) -> bool {
        self.accept_within(e, now, MAX_SKEW)
    }

    /// `skew`: how old a packet may be (a mailbox holds packets for hours).
    pub fn accept_within(&mut self, e: &Envelope, now: u64, skew: u64) -> bool {
        if e.sent_at.abs_diff(now) > skew {
            return false;
        }
        let last = self.last.entry(e.from.clone()).or_insert(0);
        if e.seq <= *last {
            return false;
        }
        *last = e.seq;
        if self.last.len() > 64 {
            // Forget the quietest senders (devices come and go).
            let oldest = self.last.iter().min_by_key(|(_, s)| **s).map(|(k, _)| k.clone());
            if let Some(k) = oldest {
                self.last.remove(&k);
            }
        }
        true
    }
}

/// The invite the adult gives their buddy: a code to paste, or a QR code to scan.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Invite {
    pub v: u8,
    pub id: String,
    /// Whose buddy this makes them.
    pub person: String,
    /// The buddy's name, as the adult typed it.
    pub buddy: String,
    /// The link key, hex.
    pub key: String,
    /// Where to meet ("host:port").
    pub relay: String,
}

impl Invite {
    pub fn new(b: &Buddy, household: &[u8], relay: &str) -> Self {
        Invite { v: 1, id: b.id.clone(), person: b.person.clone(), buddy: b.name.clone(), key: crypto::hex(&link_key(household, &b.id)), relay: relay.into() }
    }

    pub fn encode(&self) -> String {
        format!("{INVITE_PREFIX}{}", crypto::base64url(&serde_json::to_vec(self).expect("invite serializes")))
    }

    /// The invite as a link (for the QR code).
    pub fn link(&self) -> String {
        format!("{INVITE_LINK}{}", self.encode())
    }

    /// The whole message to send a buddy: what it's for, how to join, and the invite. The code
    /// comes last, so pasting the message into a one-line box still works ([`Invite::decode`]).
    pub fn message(&self) -> String {
        format!(
            "Will you be my Thurea buddy? You'd hear when something happens on my devices, never what I looked at.\n\n\
             1. On your Android phone, install Thurea: {PHONE_APP}\n\
             (An ordinary app here: nothing is reset, blocked or signed out, and you can uninstall it.)\n\
             2. Copy this whole message, open Thurea and tap \"Paste the invite\".\n\n\
             Already have Thurea, on a phone or computer? Just paste this under Buddy.\n\n{}",
            self.encode()
        )
    }

    /// Reads an invite: the code, its link, or the whole message it came in, forgiving spaces
    /// and line breaks from copying it.
    pub fn decode(text: &str) -> Result<Self, String> {
        let at = text.rfind(INVITE_PREFIX).ok_or("that isn't a Thurea buddy invite (it has THUREA-BUDDY- in it)")?;
        // The code may be broken over lines, or have words after it: take pieces until it's whole.
        let mut body = String::new();
        let mut found = None;
        for piece in text[at + INVITE_PREFIX.len()..].split_whitespace() {
            let end = piece.find(|c: char| !c.is_ascii_alphanumeric() && c != '-' && c != '_').unwrap_or(piece.len());
            body.push_str(&piece[..end]);
            found = crypto::unbase64url(&body).and_then(|raw| serde_json::from_slice::<Invite>(&raw).ok());
            if found.is_some() || end < piece.len() {
                break;
            }
        }
        let i = found.ok_or("the invite is cut short: copy all of it")?;
        if i.v != 1 {
            return Err("this invite is from a newer Thurea: update Thurea first".into());
        }
        let key_ok = crypto::unhex(&i.key).is_some_and(|k| k.len() == 32);
        if !key_ok || i.id.len() != 16 || i.person.trim().is_empty() || i.relay.trim().is_empty() {
            return Err("the invite is damaged: ask for a new one".into());
        }
        Ok(i)
    }

    pub fn key_bytes(&self) -> Vec<u8> {
        crypto::unhex(&self.key).unwrap_or_default()
    }
}

/// A short name check for buddies and people: what a person would type.
pub fn name_ok(name: &str) -> Result<String, String> {
    let n = name.trim();
    if n.is_empty() || n.chars().count() > 40 || n.chars().any(|c| c.is_control()) {
        return Err("a name is 1 to 40 characters".into());
    }
    Ok(n.to_string())
}

// ── The adult's side ──

/// Alerts one device still has to deliver, per link, and what each link has been told.
#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)]
pub struct Outbox {
    /// Link id → alerts not yet confirmed by the buddy.
    #[serde(default)]
    pub pending: BTreeMap<String, Vec<Note>>,
    /// Link id → alerts the buddy confirmed (newest last), so the adult sees what was told.
    #[serde(default)]
    pub sent: BTreeMap<String, Vec<Note>>,
    /// Link id → when the buddy's device was last heard.
    #[serde(default)]
    pub heard: BTreeMap<String, u64>,
    /// The links this device last knew of (to notice one being removed).
    #[serde(default)]
    pub links: Vec<String>,
    /// Links the adult removed: link id → until when this device keeps telling the buddy's
    /// device the link ended (a week, so a phone that was off hears it too).
    #[serde(default)]
    pub ending: BTreeMap<String, u64>,
}

impl Outbox {
    /// Queues an alert for every current buddy.
    pub fn push(&mut self, buddies: &[Buddy], note: Note) {
        for b in buddies {
            let q = self.pending.entry(b.id.clone()).or_default();
            q.push(note.clone());
            let n = q.len();
            if n > KEEP_MAX {
                q.drain(..n - KEEP_MAX);
            }
        }
    }

    /// Follows the policy: links that went away start ending, links that came back are kept.
    pub fn sync(&mut self, buddies: &[Buddy], now: u64) {
        let ids: Vec<&str> = buddies.iter().map(|b| b.id.as_str()).collect();
        let gone: Vec<String> = self.links.iter().chain(self.pending.keys()).chain(self.sent.keys()).chain(self.heard.keys()).filter(|k| !ids.contains(&k.as_str())).cloned().collect();
        for id in gone {
            self.pending.remove(&id);
            self.sent.remove(&id);
            self.heard.remove(&id);
            self.ending.entry(id).or_insert(now + 7 * 24 * 3600);
        }
        self.links = ids.iter().map(|s| s.to_string()).collect();
        self.ending.retain(|id, until| *until > now && !ids.contains(&id.as_str()));
        for q in self.pending.values_mut() {
            q.retain(|n| n.at + KEEP_SECS > now);
        }
    }

    /// Takes a packet from a buddy's device on link `id`.
    pub fn receive(&mut self, id: &str, p: &Packet, now: u64) {
        if let Packet::Seen { acks } = p {
            if self.ending.contains_key(id) {
                return;
            }
            self.heard.insert(id.into(), now);
            if let Some(q) = self.pending.get_mut(id) {
                let (done, keep): (Vec<Note>, Vec<Note>) = q.drain(..).partition(|n| acks.contains(&n.id));
                *q = keep;
                let s = self.sent.entry(id.into()).or_default();
                s.extend(done);
                let n = s.len();
                if n > KEEP_MAX {
                    s.drain(..n - KEEP_MAX);
                }
            }
        }
    }

    /// Is the buddy's device listening right now?
    pub fn listening(&self, id: &str, now: u64) -> bool {
        self.heard_within(id, now, LISTENING_FOR)
    }

    pub fn heard_within(&self, id: &str, now: u64, secs: u64) -> bool {
        self.heard.get(id).is_some_and(|t| now.saturating_sub(*t) < secs)
    }

    /// What to send on link `id` now: waiting alerts if they can reach the buddy (`deliverable`:
    /// the buddy is listening, or a mailbox holds them), else a "still here" (`alive_due`).
    pub fn outgoing(&self, id: &str, device: &str, deliverable: bool, alive_due: bool) -> Option<Packet> {
        let waiting: Vec<Note> = self.pending.get(id).map(|q| q.iter().take(PER_PACKET).cloned().collect()).unwrap_or_default();
        if !waiting.is_empty() && deliverable {
            return Some(Packet::Notes { device: device.into(), notes: waiting });
        }
        alive_due.then(|| Packet::Notes { device: device.into(), notes: Vec::new() })
    }
}

/// What changed for the worse between two policies, in words for the buddy. Only what
/// loosens protection: tightening it is nobody's business but the adult's.
pub fn loosened(old: &Policy, new: &Policy) -> Vec<String> {
    let mut out = Vec::new();
    for b in &old.buddies {
        if !new.buddies.iter().any(|n| n.id == b.id) {
            out.push(format!("removed {} as a buddy", b.name));
        }
    }
    let removed = old.blocklist.iter().filter(|d| !new.blocklist.contains(d)).count();
    if removed > 0 {
        out.push(if removed == 1 { "unblocked a site".into() } else { format!("unblocked {removed} sites") });
    }
    if old.browser.safe_search && !new.browser.safe_search {
        out.push("switched SafeSearch off".into());
    }
    if old.browser.block_private_windows && !new.browser.block_private_windows {
        out.push("allowed private windows".into());
    }
    if new.browser.youtube_restrict < old.browser.youtube_restrict {
        out.push("relaxed YouTube Restricted Mode".into());
    }
    out
}

// ── The buddy's side ──

/// Someone this device is a buddy for.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Watch {
    pub id: String,
    pub person: String,
    /// Link key, hex.
    pub key: String,
    pub relay: String,
    pub added: u64,
    /// When any of their devices was last heard (0: not yet).
    #[serde(default)]
    pub last_heard: u64,
    /// Their devices by name → last heard.
    #[serde(default)]
    pub devices: BTreeMap<String, u64>,
    /// What they've been told, newest last.
    #[serde(default)]
    pub notes: Vec<Note>,
    /// A "quiet" note was made and they haven't been heard from since.
    #[serde(default)]
    pub quiet_noted: bool,
    /// The adult ended the link.
    #[serde(default)]
    pub ended: bool,
    /// Alerts that arrived since the last "seen" went out.
    #[serde(default, skip)]
    pub to_ack: Vec<String>,
}

impl Watch {
    pub fn from_invite(i: &Invite, now: u64) -> Self {
        Watch { id: i.id.clone(), person: i.person.clone(), key: i.key.clone(), relay: i.relay.clone(), added: now, last_heard: 0, devices: BTreeMap::new(), notes: Vec::new(), quiet_noted: false, ended: false, to_ack: Vec::new() }
    }

    pub fn key_bytes(&self) -> Vec<u8> {
        crypto::unhex(&self.key).unwrap_or_default()
    }

    /// Takes a packet from one of the person's devices; returns alerts heard for the first time.
    pub fn receive(&mut self, p: &Packet, now: u64) -> Vec<Note> {
        let (device, notes) = match p {
            Packet::Notes { device, notes } => (device, notes.as_slice()),
            Packet::Ended { device } => {
                self.devices.insert(device.clone(), now);
                if self.ended {
                    return Vec::new();
                }
                self.ended = true;
                let n = Note { id: format!("ended-{}", self.id), device: device.clone(), at: now, alert: Alert::Loosened { change: "removed you as their buddy".into() } };
                self.notes.push(n.clone());
                return vec![n];
            }
            Packet::Seen { .. } => return Vec::new(),
        };
        self.last_heard = now;
        self.quiet_noted = false;
        self.devices.insert(device.clone(), now);
        let mut fresh = Vec::new();
        for n in notes {
            if !self.to_ack.contains(&n.id) {
                self.to_ack.push(n.id.clone());
            }
            if !self.notes.iter().any(|x| x.id == n.id) {
                self.notes.push(n.clone());
                fresh.push(n.clone());
            }
        }
        self.notes.sort_by_key(|n| n.at);
        let k = self.notes.len();
        if k > WATCH_KEEP {
            self.notes.drain(..k - WATCH_KEEP);
        }
        fresh
    }

    /// The "seen" to send (and forget what it acknowledges).
    pub fn seen(&mut self) -> Packet {
        Packet::Seen { acks: std::mem::take(&mut self.to_ack) }
    }

    /// Call now and then. `awake_since`: when this device's Thurea started (so a buddy whose
    /// own laptop was closed for a week isn't told the person went quiet).
    pub fn tick(&mut self, now: u64, awake_since: u64) -> Option<Note> {
        if self.ended || self.quiet_noted {
            return None;
        }
        let since = self.last_heard.max(self.added);
        let quiet = now.saturating_sub(since);
        if quiet >= QUIET_AFTER && now.saturating_sub(awake_since) >= 3600 {
            self.quiet_noted = true;
            let n = Note::new("", now, Alert::Quiet { hours: quiet / 3600 });
            self.notes.push(n.clone());
            return Some(n);
        }
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const L1: &str = "00000000000000a1";

    fn buddy(id: &str) -> Buddy {
        let id = format!("{id:0>16}");
        Buddy { id, name: "Sam".into(), person: "Luke".into(), added: 1 }
    }

    #[test]
    fn invite_round_trip_and_forgives_line_breaks() {
        let hh = [7u8; 32];
        let i = Invite::new(&buddy("0123456789abcdef"), &hh, "relay.example.org:47830");
        let code = i.encode();
        assert!(code.starts_with("THUREA-BUDDY-"));
        let broken = format!("{}\n {}", &code[..30], &code[30..]);
        assert_eq!(Invite::decode(&broken).unwrap(), i);
        assert_eq!(i.key_bytes(), link_key(&hh, "0123456789abcdef").to_vec());
        assert!(Invite::decode("hello").is_err());
        assert!(Invite::decode(&code[..code.len() - 10]).is_err());
        // The link in the QR code, and the whole message, also with its line breaks lost
        // (a one-line box) or a reply under it.
        assert_eq!(Invite::decode(&i.link()).unwrap(), i);
        let m = i.message();
        assert!(m.ends_with(&code) && m.contains(PHONE_APP));
        assert_eq!(Invite::decode(&m).unwrap(), i);
        assert_eq!(Invite::decode(&m.replace('\n', "")).unwrap(), i);
        assert_eq!(Invite::decode(&format!("{m}\n\nThanks, Luke")).unwrap(), i);
        assert_eq!(Invite::decode(&format!("({code}).")).unwrap(), i);
        assert!(Invite::decode("THUREA-BUDDY-").is_err());
    }

    #[test]
    fn link_keys_differ_per_link_and_household() {
        assert_ne!(link_key(&[1; 32], "a"), link_key(&[1; 32], "b"));
        assert_ne!(link_key(&[1; 32], "a"), link_key(&[2; 32], "a"));
    }

    #[test]
    fn packets_are_sealed_and_need_the_link_key() {
        let k = link_key(&[3; 32], "x");
        let e = Envelope { from: "d1".into(), seq: 5, sent_at: 100, packet: Packet::Seen { acks: vec!["n".into()] } };
        let wire = seal(&k, &e);
        assert!(!String::from_utf8_lossy(&wire).contains("acks"));
        assert_eq!(open(&k, &wire), Some(e.clone()));
        assert_eq!(open(&link_key(&[3; 32], "y"), &wire), None);
        let mut f = Freshness::default();
        assert!(f.accept(&e, 100));
        assert!(!f.accept(&e, 100), "replay");
        let late = Envelope { seq: 6, sent_at: 100, ..e.clone() };
        assert!(!f.accept(&late, 100 + MAX_SKEW + 1), "stale");
    }

    #[test]
    fn alerts_wait_for_the_buddy_then_are_confirmed() {
        let b = [buddy("a1")];
        let mut out = Outbox::default();
        let n = Note::new("Laptop", 1000, Alert::Lockout { minutes: 5 });
        out.push(&b, n.clone());
        // Nobody listening: only "still here", when it's due.
        assert_eq!(out.outgoing(L1, "Laptop", out.listening(L1, 1000), false), None);
        assert_eq!(out.outgoing(L1, "Laptop", out.listening(L1, 1000), true), Some(Packet::Notes { device: "Laptop".into(), notes: vec![] }));
        // The buddy's phone comes online.
        let mut w = Watch::from_invite(&Invite::new(&b[0], &[1; 32], "r:1"), 900);
        out.receive(L1, &w.seen(), 1001);
        let p = out.outgoing(L1, "Laptop", out.listening(L1, 1001), false).unwrap();
        let fresh = w.receive(&p, 1001);
        assert_eq!(fresh, vec![n.clone()]);
        assert_eq!(w.receive(&p, 1002), vec![], "a resend isn't news");
        out.receive(L1, &w.seen(), 1003);
        assert!(out.pending[L1].is_empty());
        assert_eq!(out.sent[L1], vec![n]);
        assert!(fresh[0].line("Luke").contains("locked for 5 min"));
    }

    #[test]
    fn a_removed_buddy_is_told_and_then_forgotten() {
        let mut out = Outbox::default();
        out.sync(&[buddy("a1")], 10);
        out.receive(L1, &Packet::Seen { acks: vec![] }, 11);
        assert!(out.listening(L1, 12));
        out.sync(&[], 20);
        assert!(out.ending.contains_key(L1));
        assert!(!out.listening(L1, 21));
        out.sync(&[], 20 + 8 * 24 * 3600);
        assert!(out.ending.is_empty());
    }

    #[test]
    fn quiet_is_noticed_once_and_only_while_the_buddy_was_awake() {
        let mut w = Watch::from_invite(&Invite::new(&buddy("a1"), &[1; 32], "r:1"), 0);
        w.receive(&Packet::Notes { device: "Phone".into(), notes: vec![] }, 100);
        let day = QUIET_AFTER;
        // The buddy's own device only just started: wait.
        assert!(w.tick(100 + day, 100 + day - 60).is_none());
        let n = w.tick(100 + day + 10, 100).unwrap();
        assert_eq!(n.alert, Alert::Quiet { hours: 24 });
        assert!(w.tick(100 + day + 20, 100).is_none(), "once");
        w.receive(&Packet::Notes { device: "Phone".into(), notes: vec![] }, 100 + day + 30);
        assert!(!w.quiet_noted);
        // An ended link is never "quiet".
        w.receive(&Packet::Ended { device: "Phone".into() }, 100 + day + 40);
        assert!(w.tick(100 + 3 * day, 0).is_none());
    }

    #[test]
    fn only_loosening_is_reported() {
        let old = Policy { buddies: vec![buddy("a1")], ..Policy::default() };
        let mut new = old.clone();
        assert!(loosened(&old, &new).is_empty());
        new.blocklist.push("example.org".into()); // tighter: not the buddy's business
        assert!(loosened(&old, &new).is_empty());
        new.buddies.clear();
        new.blocklist.retain(|d| d != &old.blocklist[0]);
        new.browser.safe_search = false;
        assert_eq!(loosened(&old, &new), vec!["removed Sam as a buddy", "unblocked a site", "switched SafeSearch off"]);
    }

    #[test]
    fn notes_carry_no_address() {
        // The shape on the wire: what happened, which device, when. Nothing else.
        let n = Note::new("Laptop", 5, Alert::Lockout { minutes: 10 });
        let v = serde_json::to_value(&n).unwrap();
        let keys: Vec<&str> = v.as_object().unwrap().keys().map(String::as_str).collect();
        assert_eq!(keys.len(), 5, "{keys:?}");
        for k in ["id", "device", "at", "what", "minutes"] {
            assert!(keys.contains(&k));
        }
    }
}
