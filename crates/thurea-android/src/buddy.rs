//! Buddies on the phone (see thurea_core::buddy): the same opt-in buddy as on a computer.
//!
//! The relay path runs here in Rust ([`buddynet::run`]); the free mailbox (ntfy) is reached by
//! the Java side with Android's own HTTPS: it asks [`mailbox_out`] what to post and
//! [`mailboxes`] what to read, and hands what it read to [`mailbox_in`]. Alerts for the person
//! using this phone come back as events (`{"buddy": "..."}`) like the household's.

use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, OnceLock};
use thurea_core::buddy::{self, Alert, Buddy, Invite};
use thurea_core::buddynet::{self, Heard, MailboxCursor, Station, Via};
use thurea_core::family::Role;
use thurea_core::{crypto, Policy, State};

struct Side {
    station: Arc<Mutex<Station>>,
    dir: PathBuf,
    cursor: MailboxCursor,
    off_since: Option<(u64, String)>,
    off_told: bool,
}

fn side() -> &'static Mutex<Option<Side>> {
    static S: OnceLock<Mutex<Option<Side>>> = OnceLock::new();
    S.get_or_init(|| Mutex::new(None))
}

fn save_to(dir: &Path, st: &Station) {
    let p = dir.join("buddies.json");
    let tmp = dir.join("buddies.json.tmp");
    if std::fs::write(&tmp, serde_json::to_vec(st).unwrap()).is_ok() {
        let _ = std::fs::rename(tmp, p);
    }
}

fn heard_event(h: &Heard) -> Value {
    json!({ "text": h.note.line(&h.person), "buddy": true, "warning": true })
}

/// Starts the buddy side (once): `key` is the household key if the phone is in a household.
pub fn start(dir: &Path, device: &str, me: &str, key: Option<Vec<u8>>, policy: &Policy, events: impl Fn(Value) + Send + Sync + 'static) {
    let mut g = side().lock().unwrap_or_else(|e| e.into_inner());
    let now = thurea_core::now();
    if let Some(s) = g.as_ref() {
        let mut st = s.station.lock().unwrap();
        st.set_policy(key, policy.buddies.clone(), policy.family.role(me) == Role::Adult, policy.relay.clone(), now);
        return;
    }
    let mut st: Station = std::fs::read_to_string(dir.join("buddies.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_else(|| Station::new(device, now));
    if st.me.is_empty() {
        st.me = crypto::new_device_id();
    }
    st.device = device.to_string();
    st.awake_since = now;
    st.set_policy(key, policy.buddies.clone(), policy.family.role(me) == Role::Adult, policy.relay.clone(), now);
    let station = Arc::new(Mutex::new(st));
    let cursor = std::fs::read_to_string(dir.join("buddies-cursor.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
    *g = Some(Side { station: station.clone(), dir: dir.to_path_buf(), cursor, off_since: None, off_told: false });
    let d = dir.to_path_buf();
    let _ = std::thread::Builder::new().name("thurea-buddy".into()).spawn(move || {
        let stop = AtomicBool::new(false);
        loop {
            let _ = buddynet::run(station.clone(), &stop, &mut |h| events(heard_event(h)), &mut |st| save_to(&d, st));
            std::thread::sleep(std::time::Duration::from_secs(30));
        }
    });
}

fn with<T>(f: impl FnOnce(&mut Side) -> T) -> Option<T> {
    side().lock().unwrap_or_else(|e| e.into_inner()).as_mut().map(f)
}

fn note(alert: Alert) {
    with(|s| {
        let mut st = s.station.lock().unwrap();
        st.note(alert, thurea_core::now());
        save_to(&s.dir, &st);
    });
}

/// A new policy: buddies hear what it loosened; then the phone follows it.
pub fn policy_changed(old: &Policy, new: &Policy, me: &str, key: Option<Vec<u8>>) {
    with(|s| {
        let now = thurea_core::now();
        let mut st = s.station.lock().unwrap();
        for change in buddy::loosened(old, new) {
            let id = crypto::hex(&crypto::sha256(format!("{} {change}", new.version).as_bytes())[..8]);
            st.note_as(&id, Alert::Loosened { change }, now);
        }
        st.set_policy(key, new.buddies.clone(), new.family.role(me) == Role::Adult, new.relay.clone(), now);
        save_to(&s.dir, &st);
    });
}

/// The phone's protection, each time the app reports it.
pub fn report(state: State, first_problem: Option<String>) {
    let now = thurea_core::now();
    let mut tell = None;
    with(|s| {
        if state == State::Ok {
            if s.off_told {
                tell = Some(Alert::ProtectionBack);
            }
            s.off_since = None;
            s.off_told = false;
            return;
        }
        if state != State::Degraded {
            return;
        }
        match &s.off_since {
            None => s.off_since = Some((now, first_problem.unwrap_or_else(|| "a check failed".into()))),
            Some((since, d)) if !s.off_told && now.saturating_sub(*since) >= 5 * 60 => {
                tell = Some(Alert::ProtectionOff { detail: d.clone() });
                s.off_told = true;
            }
            _ => {}
        }
    });
    if let Some(a) = tell {
        note(a);
    }
}

/// What the Buddy page shows.
pub fn view(policy: &Policy) -> String {
    let now = thurea_core::now();
    let v = with(|s| s.station.lock().unwrap().view(now)).unwrap_or_else(|| json!({ "buddies": [], "watches": [] }));
    let buddies: Vec<Value> = policy
        .buddies
        .iter()
        .map(|b| {
            let live = v["buddies"].as_array().and_then(|a| a.iter().find(|x| x["id"] == b.id.as_str())).cloned().unwrap_or_default();
            json!({ "id": b.id, "name": b.name, "person": b.person, "added": b.added, "last_heard": live["last_heard"], "waiting": live["waiting"], "told": live["told"] })
        })
        .collect();
    json!({
        "buddies": buddies,
        "watches": v["watches"],
        "via": policy.relay.clone().filter(|r| !r.trim().is_empty()).unwrap_or_else(|| buddynet::DEFAULT_MAILBOX.to_string()),
        "now": now,
    })
    .to_string()
}

/// A new buddy (the caller changes the policy): the buddy and its invite.
pub fn new_buddy(policy: &Policy, name: &str, me: &str) -> Result<Buddy, String> {
    let name = buddy::name_ok(name)?;
    let person = buddy::name_ok(me)?;
    if policy.buddies.iter().any(|b| b.name.eq_ignore_ascii_case(&name)) {
        return Err(format!("{name} is already your buddy"));
    }
    if policy.buddies.len() >= buddy::MAX_BUDDIES {
        return Err(format!("at most {} buddies", buddy::MAX_BUDDIES));
    }
    Ok(Buddy { id: crypto::new_device_id(), name, person, added: thurea_core::now() })
}

/// The invite for a buddy as JSON: code and QR rows.
pub fn invite_json(b: &Buddy, policy: &Policy, key: &[u8]) -> String {
    let place = policy.relay.clone().filter(|r| !r.trim().is_empty()).unwrap_or_else(|| buddynet::DEFAULT_MAILBOX.to_string());
    let i = Invite::new(b, key, &place);
    let code = i.encode();
    let rows = thurea_core::qr::QrCode::encode(i.link().as_bytes(), thurea_core::qr::Ecc::Low).map(|q| q.to_matrix()).unwrap_or_default();
    json!({ "code": code, "message": i.message(), "qr": rows, "buddy": b.name, "person": b.person }).to_string()
}

/// Whose invite this is, before accepting it: {"person"} or {"error"}.
pub fn peek(code: &str) -> String {
    match Invite::decode(code) {
        Ok(i) => json!({ "person": i.person }),
        Err(e) => json!({ "error": e }),
    }
    .to_string()
}

pub fn accept(code: &str) -> String {
    let i = match Invite::decode(code) {
        Ok(i) => i,
        Err(e) => return format!("! {e}"),
    };
    with(|s| {
        let mut st = s.station.lock().unwrap();
        let r = st.watch(&i, thurea_core::now());
        save_to(&s.dir, &st);
        match r {
            Ok(m) => format!("✓ {m}"),
            Err(e) => format!("! {e}"),
        }
    })
    .unwrap_or_else(|| "! Thurea is still starting: try again in a moment".into())
}

pub fn leave(id: &str) -> String {
    with(|s| {
        let mut st = s.station.lock().unwrap();
        let ok = st.unwatch(id);
        save_to(&s.dir, &st);
        if ok { "✓ Done".to_string() } else { "! Not found".to_string() }
    })
    .unwrap_or_else(|| "! Not found".into())
}

// ── The free mailbox, reached from Java ──

/// What to post: [{"url": "https://ntfy.sh/<topic>", "body": "..."}]. Clears the queue.
pub fn mailbox_out() -> String {
    let out = with(|s| std::mem::take(&mut s.station.lock().unwrap().mailbox_out)).unwrap_or_default();
    let items: Vec<Value> = out
        .into_iter()
        .filter_map(|o| match o.via {
            Via::Mailbox(server) => Some(json!({ "url": format!("{server}/{}", o.topic), "body": String::from_utf8_lossy(&o.bytes) })),
            Via::Relay(_) => None,
        })
        .collect();
    Value::Array(items).to_string()
}

/// What to read: [{"url": "https://ntfy.sh/<topic>/json?poll=1&since=…", "topic": "…"}].
pub fn mailboxes() -> String {
    let items: Vec<Value> = with(|s| {
        let boxes = s.station.lock().unwrap().mailboxes();
        boxes
            .into_iter()
            .map(|(server, topic)| {
                let since = s.cursor.after.get(&topic).cloned().unwrap_or_else(|| "12h".into());
                json!({ "url": format!("{server}/{topic}/json?poll=1&since={since}"), "topic": topic })
            })
            .collect()
    })
    .unwrap_or_default();
    Value::Array(items).to_string()
}

/// What Java read from one topic (ntfy's JSON lines). Returns alerts to show, as JSON lines.
pub fn mailbox_in(topic: &str, text: &str) -> String {
    let heard = with(|s| {
        let now = thurea_core::now();
        let mut st = s.station.lock().unwrap();
        let mut heard = Vec::new();
        for (id, body) in buddynet::parse_ntfy(text) {
            heard.extend(st.receive_mailbox(topic, body.as_bytes(), now));
            s.cursor.after.insert(topic.to_string(), id);
        }
        heard.extend(st.tick(now));
        save_to(&s.dir, &st);
        let _ = std::fs::write(s.dir.join("buddies-cursor.json"), serde_json::to_string(&s.cursor).unwrap());
        heard
    })
    .unwrap_or_default();
    Value::Array(heard.iter().map(heard_event).collect()).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_phone_is_someones_buddy_through_the_mailbox() {
        let dir = std::env::temp_dir().join(format!("thurea-buddy-{}", crypto::new_device_id()));
        std::fs::create_dir_all(&dir).unwrap();
        start(&dir, "Sam's phone", "sam-id", None, &Policy::default(), |_| {});
        // Luke's laptop, elsewhere, no relay: the free mailbox.
        let hh = vec![3u8; 32];
        let b = Buddy { id: "00000000000000e1".into(), name: "Sam".into(), person: "Luke".into(), added: 1 };
        let code = Invite::new(&b, &hh, buddynet::DEFAULT_MAILBOX).encode();
        assert!(peek(&format!("hi {code}")).contains("Luke") && peek("hi").contains("error"));
        assert!(accept(&code).starts_with('✓'));
        let boxes: Value = serde_json::from_str(&mailboxes()).unwrap();
        let topic = boxes[0]["topic"].as_str().unwrap().to_string();
        assert!(boxes[0]["url"].as_str().unwrap().starts_with("https://ntfy.sh/thurea-"));
        let mut luke = Station::new("Laptop", 0);
        let now = thurea_core::now();
        luke.set_policy(Some(hh), vec![b], true, None, now);
        luke.note(Alert::Lockout { minutes: 5 }, now);
        let o = luke.due(now).into_iter().next().unwrap();
        let line = json!({ "id": "abc", "event": "message", "message": String::from_utf8(o.bytes).unwrap() }).to_string();
        let heard: Value = serde_json::from_str(&mailbox_in(&topic, &line)).unwrap();
        assert!(heard[0]["text"].as_str().unwrap().contains("Luke's browser locked for 5 min"));
        assert!(mailboxes().contains("since=abc"), "reads on from where it got to");
        let _ = std::fs::remove_dir_all(dir);
    }
}
