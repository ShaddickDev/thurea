//! Buddies on a computer: `thurea buddy`, and the service's side (see thurea_core::buddy).
//!
//! The service keeps this computer's buddy state in `buddies.json` (private) and what Thurea's
//! window shows in `buddies-view.json` (readable, like `state.json`). It sends alerts only from
//! an adult's computer, only for adults' accounts, and only when the household has a buddy.

use crate::config::{self, Config};
use crate::platform;
use serde_json::{json, Value};
use std::process::{Command, Stdio};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use thurea_core::buddy::{self, Alert, Buddy, Invite};
use thurea_core::buddynet::{self, Heard, Mailbox, MailboxCursor, Station};
use thurea_core::family::Role;
use thurea_core::{crypto, Policy, Report, State};

/// Protection must stay off this long before a buddy hears about it (a re-apply that fixes
/// itself within a minute or two isn't news).
const OFF_FOR: u64 = 5 * 60;

pub const HELP: &str = "\
Buddy (opt-in: someone you choose hears when something happens, never what you looked at):
  thurea buddy                     Your buddies, and the people you're a buddy for
  thurea buddy add NAME [--me NAME]
                                   Add a buddy (a parent, or admin without a family); prints the
                                   invite to send them
  thurea buddy invite NAME|ID      Show a buddy's invite again (admin)
  thurea buddy remove NAME|ID      Remove a buddy (they're told)
  thurea buddy accept CODE         Become someone's buddy with the invite they sent you
  thurea buddy leave NAME|ID       Stop being someone's buddy
  thurea buddy sites open|block    Let adults open escort and hook-up advert sites (your buddy is
                                   told), or block them again (the default)";

fn private_path() -> std::path::PathBuf {
    config::state_dir().join("buddies.json")
}

pub fn view_path() -> std::path::PathBuf {
    config::state_dir().join("buddies-view.json")
}

fn save(st: &Station) {
    let _ = std::fs::create_dir_all(config::state_dir());
    let p = private_path();
    let tmp = p.with_extension("tmp");
    if std::fs::write(&tmp, serde_json::to_vec_pretty(st).unwrap()).is_ok() {
        let _ = platform::lock_down_private_file(&tmp);
        let _ = std::fs::rename(&tmp, &p);
    }
    let _ = platform::write_if_changed(&view_path(), serde_json::to_string_pretty(&st.view(thurea_core::now())).unwrap().as_bytes());
}

/// ntfy over curl (on every Linux package's dependencies, and in Windows 10 and 11).
struct Curl;

fn curl() -> Command {
    #[cfg(windows)]
    {
        let sys = std::env::var_os("SystemRoot").map(std::path::PathBuf::from).unwrap_or_else(|| r"C:\Windows".into());
        let mut c = Command::new(sys.join(r"System32\curl.exe"));
        use std::os::windows::process::CommandExt;
        c.creation_flags(0x0800_0000); // no console window
        c
    }
    #[cfg(not(windows))]
    Command::new("curl")
}

impl Mailbox for Curl {
    fn post(&mut self, server: &str, topic: &str, body: &str) -> Result<(), String> {
        use std::io::Write;
        let mut c = curl()
            .args(["-sS", "--fail", "--max-time", "20", "-H", "Cache: yes", "--data-binary", "@-", &format!("{server}/{topic}")])
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::piped())
            .spawn()
            .map_err(|e| e.to_string())?;
        c.stdin.take().unwrap().write_all(body.as_bytes()).map_err(|e| e.to_string())?;
        let o = c.wait_with_output().map_err(|e| e.to_string())?;
        if o.status.success() { Ok(()) } else { Err(String::from_utf8_lossy(&o.stderr).trim().to_string()) }
    }

    fn poll(&mut self, server: &str, topic: &str, since: &str) -> Result<Vec<(String, String)>, String> {
        let o = curl().args(["-sS", "--fail", "--max-time", "20", &format!("{server}/{topic}/json?poll=1&since={since}")]).stdin(Stdio::null()).output().map_err(|e| e.to_string())?;
        if !o.status.success() {
            return Err(String::from_utf8_lossy(&o.stderr).trim().to_string());
        }
        Ok(buddynet::parse_ntfy(&String::from_utf8_lossy(&o.stdout)))
    }
}

/// The service's buddy side.
pub struct Buddies {
    station: Arc<Mutex<Station>>,
    off_since: Option<(u64, String)>,
    off_told: bool,
}

fn sending(policy: &Policy, me: &str) -> bool {
    policy.family.role(me) == Role::Adult
}

fn on_heard(h: &Heard) {
    platform::notify(&h.note.line(&h.person), true);
}

impl Buddies {
    pub fn start(cfg: &Config, policy: &Policy) -> Self {
        let now = thurea_core::now();
        let mut st: Station = std::fs::read_to_string(private_path()).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_else(|| Station::new(&cfg.name, now));
        if st.me.is_empty() {
            st.me = crypto::new_device_id();
        }
        st.device = cfg.name.clone();
        st.awake_since = now;
        st.set_policy(cfg.key_bytes().ok(), policy.buddies.clone(), sending(policy, &cfg.id), policy.relay.clone(), now);
        save(&st);
        let station = Arc::new(Mutex::new(st));
        let s = station.clone();
        std::thread::spawn(move || {
            let stop = AtomicBool::new(false);
            loop {
                if let Err(e) = buddynet::run(s.clone(), &stop, &mut on_heard, &mut save) {
                    eprintln!("thurea: buddy socket: {e}; retrying in 30 s");
                }
                std::thread::sleep(Duration::from_secs(30));
            }
        });
        let s = station.clone();
        std::thread::spawn(move || {
            let mut cursor: MailboxCursor = std::fs::read_to_string(config::state_dir().join("buddies-cursor.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
            loop {
                let busy = !s.lock().unwrap().mailboxes().is_empty();
                if busy {
                    for h in buddynet::mailbox_round(&s, &mut Curl, &mut cursor) {
                        on_heard(&h);
                    }
                    save(&s.lock().unwrap());
                    let _ = std::fs::write(config::state_dir().join("buddies-cursor.json"), serde_json::to_string(&cursor).unwrap());
                }
                std::thread::sleep(Duration::from_secs(60));
            }
        });
        Buddies { station, off_since: None, off_told: false }
    }

    /// A new policy: tell buddies what it loosened (before a removed buddy stops hearing), then follow it.
    pub fn policy_changed(&self, cfg: &Config, old: &Policy, new: &Policy) {
        let now = thurea_core::now();
        let mut st = self.station.lock().unwrap();
        // Every one of the adult's devices sees the same change and tells the buddy; the note's
        // id comes from the change itself, so the buddy's side shows it once.
        for change in buddy::loosened(old, new) {
            let id = crypto::hex(&crypto::sha256(format!("{} {change}", new.version).as_bytes())[..8]);
            st.note_as(&id, Alert::Loosened { change }, now);
        }
        st.set_policy(cfg.key_bytes().ok(), new.buddies.clone(), sending(new, &cfg.id), new.relay.clone(), now);
        save(&st);
    }

    /// This computer's protection, after each re-apply.
    pub fn report(&mut self, r: &Report) {
        let now = thurea_core::now();
        if r.overall() == State::Ok {
            if self.off_told {
                self.note(Alert::ProtectionBack);
            }
            self.off_since = None;
            self.off_told = false;
            return;
        }
        let detail = r.problems().map(|c| c.detail.clone()).next().unwrap_or_else(|| "a check failed".into());
        match &self.off_since {
            None => self.off_since = Some((now, detail)),
            Some((since, d)) if !self.off_told && now.saturating_sub(*since) >= OFF_FOR => {
                let d = d.clone();
                self.note(Alert::ProtectionOff { detail: d });
                self.off_told = true;
            }
            _ => {}
        }
    }

    /// The browser on this computer locked after a porn search (an adult's account only).
    pub fn lockout(&self, cfg: &Config, policy: &Policy, user: &str, minutes: u32) {
        if policy.family.child_of_account(&cfg.id, user).is_some() {
            return; // a child's account: the parents' business, not a buddy's
        }
        self.note(Alert::Lockout { minutes: minutes.clamp(1, 24 * 60) });
    }

    /// Queues an alert and keeps it on disk at once (a restart must not lose it).
    fn note(&self, alert: Alert) {
        let mut st = self.station.lock().unwrap();
        st.note(alert, thurea_core::now());
        save(&st);
    }

    pub fn watch(&self, code: &str) -> Result<String, String> {
        let i = Invite::decode(code)?;
        let mut st = self.station.lock().unwrap();
        let r = st.watch(&i, thurea_core::now());
        save(&st);
        r
    }

    pub fn unwatch(&self, id: &str) {
        let mut st = self.station.lock().unwrap();
        st.unwatch(id);
        save(&st);
    }
}

// ── The command line (and what Thurea's window calls) ──

fn view() -> Value {
    std::fs::read_to_string(view_path()).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_else(|| json!({ "buddies": [], "watches": [] }))
}

/// What Thurea's window shows on its Buddy page.
pub fn state_json() -> Value {
    let p = crate::family::current_policy();
    let v = view();
    let now = thurea_core::now();
    let buddies: Vec<Value> = p
        .buddies
        .iter()
        .map(|b| {
            let live = v["buddies"].as_array().and_then(|a| a.iter().find(|x| x["id"] == b.id.as_str())).cloned().unwrap_or_default();
            json!({ "id": b.id, "name": b.name, "person": b.person, "added": b.added,
                    "last_heard": live["last_heard"], "waiting": live["waiting"], "told": live["told"] })
        })
        .collect();
    json!({
        "buddies": buddies,
        "watches": v["watches"],
        "adult_services_open": p.adult_services_open,
        "via": p.relay.clone().filter(|r| !r.trim().is_empty()).unwrap_or_else(|| buddynet::DEFAULT_MAILBOX.to_string()),
        "me": default_person(),
        "now": now,
    })
}

fn find_buddy<'a>(p: &'a Policy, which: &str) -> Result<&'a Buddy, String> {
    let w = which.trim();
    p.buddies.iter().find(|b| b.id == w || b.name.eq_ignore_ascii_case(w)).ok_or_else(|| format!("no buddy called {w}"))
}

/// Changes the policy the way this computer allows: a parent signs; without a family, admin.
fn change(edit: impl FnOnce(&mut Policy)) -> Result<Policy, String> {
    let current = crate::family::current_policy();
    if current.family.parents.is_empty() {
        crate::need_admin_for_config()?;
        let mut p = current.clone();
        edit(&mut p);
        p.version = (p.version + 1).max(thurea_core::now());
        p.validate()?;
        p.save(&config::policy_path()).map_err(|e| e.to_string())?;
        return Ok(p);
    }
    crate::family::change(edit)?;
    Ok(crate::family::current_policy())
}

/// The invite for a buddy (needs the household key: admin).
pub fn invite(b: &Buddy, p: &Policy) -> Result<Invite, String> {
    let cfg = Config::load().map_err(|_| "showing an invite needs admin (it holds the buddy's key)".to_string())?;
    let place = p.relay.clone().filter(|r| !r.trim().is_empty()).unwrap_or_else(|| buddynet::DEFAULT_MAILBOX.to_string());
    Ok(Invite::new(b, &cfg.key_bytes()?, &place))
}

fn invite_text(i: &Invite, json_out: bool) -> String {
    let code = i.encode();
    if json_out {
        let rows = thurea_core::qr::QrCode::encode(code.as_bytes(), thurea_core::qr::Ecc::Low).map(|q| q.to_matrix()).unwrap_or_default();
        return json!({ "code": code, "qr": rows, "buddy": i.buddy, "person": i.person, "via": i.relay }).to_string();
    }
    format!(
        "Send {} this invite (a message, an email, or show the QR code in Thurea's window). In their \
         Thurea: Buddy → I'm someone's buddy → paste it, or `thurea buddy accept CODE`.\n\n{code}\n\n\
         They'll hear when your browser locks, when protection stops on one of your devices, or when \
         you loosen a rule. Never which sites, searches or apps.",
        i.buddy
    )
}

fn default_person() -> String {
    let p = crate::family::current_policy();
    if let Some(key) = crate::family::parent_key().and_then(|k| crypto::parent_public(&k)) {
        if let Some(parent) = p.family.parents.iter().find(|x| x.key == key) {
            return parent.name.clone();
        }
    }
    let u = std::env::var("SUDO_USER").or_else(|_| std::env::var(if cfg!(windows) { "USERNAME" } else { "USER" })).unwrap_or_default();
    let mut c = u.chars();
    c.next().map(|f| f.to_uppercase().chain(c).collect()).unwrap_or_else(|| "Your friend".into())
}

pub fn add(name: &str, person: Option<&str>, json_out: bool) -> Result<String, String> {
    let name = buddy::name_ok(name)?;
    let person = buddy::name_ok(&person.map(str::to_string).unwrap_or_else(default_person))?;
    if !config::submit_dir().exists() && !config::config_path().exists() {
        return Err("set up your household first (Thurea → Family → Start our household): a buddy's key comes from it".into());
    }
    let current = crate::family::current_policy();
    if current.buddies.iter().any(|b| b.name.eq_ignore_ascii_case(&name)) {
        return Err(format!("{name} is already your buddy"));
    }
    if current.buddies.len() >= buddy::MAX_BUDDIES {
        return Err(format!("at most {} buddies", buddy::MAX_BUDDIES));
    }
    let b = Buddy { id: crypto::new_device_id(), name: name.clone(), person, added: thurea_core::now() };
    let bb = b.clone();
    let p = change(move |p| p.buddies.push(bb))?;
    match invite(&b, &p) {
        Ok(i) => Ok(invite_text(&i, json_out)),
        Err(_) if json_out => Ok(json!({ "added": b.id, "needs_admin": true }).to_string()),
        Err(_) => Ok(format!("{name} is your buddy. To show their invite: sudo thurea buddy invite {name}")),
    }
}

pub fn show_invite(which: &str, json_out: bool) -> Result<String, String> {
    let p = crate::family::current_policy();
    let b = find_buddy(&p, which)?.clone();
    Ok(invite_text(&invite(&b, &p)?, json_out))
}

pub fn remove(which: &str) -> Result<String, String> {
    let p = crate::family::current_policy();
    let b = find_buddy(&p, which)?.clone();
    let id = b.id.clone();
    change(move |p| p.buddies.retain(|x| x.id != id))?;
    Ok(format!("{} is no longer your buddy. Thurea tells them, so it's never a surprise.", b.name))
}

pub fn sites(open: bool) -> Result<String, String> {
    change(move |p| p.adult_services_open = open)?;
    Ok(if open {
        "Escort, massage and hook-up advert sites now open on adults' accounts. If you have a buddy, they're told.".into()
    } else {
        "Escort, massage and hook-up advert sites are blocked again on every account.".into()
    })
}

fn submit(name: &str, body: &Value) -> Result<(), String> {
    crate::family::write_submission(&format!("{}.{name}.json", crypto::new_device_id()), &body.to_string())
}

pub fn accept(code: &str) -> Result<String, String> {
    let i = Invite::decode(code)?;
    submit("watch", &json!({ "code": code }))?;
    Ok(format!("You're now {}'s buddy. Thurea tells you when something happens, never what they looked at.", i.person))
}

pub fn leave(which: &str) -> Result<String, String> {
    let v = view();
    let w = which.trim();
    let found = v["watches"].as_array().into_iter().flatten().find(|x| x["id"] == w || x["person"].as_str().is_some_and(|p| p.eq_ignore_ascii_case(w)));
    let Some(found) = found else { return Err(format!("you aren't {w}'s buddy")) };
    submit("unwatch", &json!({ "id": found["id"] }))?;
    Ok(format!("You're no longer {}'s buddy.", found["person"].as_str().unwrap_or(w)))
}

/// The browser extension's helper reports a lockout (as the signed-in user).
pub fn report_lockout(user: &str, minutes: u32) -> Result<(), String> {
    submit("lockout", &json!({ "user": user, "minutes": minutes }))
}

fn date(t: u64) -> String {
    let days = (t as i64 + crate::prefs::utc_offset()) / 86400;
    // Civil date from days since 1970-01-01 (Howard Hinnant's algorithm).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = yoe + era * 400 + i64::from(m <= 2);
    format!("{y}-{m:02}-{d:02}")
}

fn ago(t: u64) -> String {
    let s = thurea_core::now().saturating_sub(t);
    match s {
        0..=89 => "just now".into(),
        90..=5399 => format!("{} min ago", s / 60),
        5400..=129_599 => format!("{} h ago", s / 3600),
        _ => format!("{} days ago", s / 86400),
    }
}

fn status() -> String {
    let v = view();
    let p = crate::family::current_policy();
    let mut out = String::new();
    if p.buddies.is_empty() {
        out.push_str("No buddy. It's opt-in: `thurea buddy add NAME` when you want one.\n");
    }
    for b in &p.buddies {
        let live = v["buddies"].as_array().and_then(|a| a.iter().find(|x| x["id"] == b.id.as_str())).cloned().unwrap_or_default();
        let heard = live["last_heard"].as_u64().unwrap_or(0);
        out.push_str(&format!(
            "Buddy: {} (since {}){}\n",
            b.name,
            date(b.added),
            if heard == 0 { " — hasn't accepted the invite yet".into() } else { format!(" — last heard {}", ago(heard)) }
        ));
        for t in live["told"].as_array().into_iter().flatten().take(5) {
            out.push_str(&format!("  told: {} ({})\n", t["line"].as_str().unwrap_or(""), ago(t["at"].as_u64().unwrap_or(0))));
        }
    }
    for w in v["watches"].as_array().into_iter().flatten() {
        let person = w["person"].as_str().unwrap_or("?");
        out.push_str(&format!("\nYou're {person}'s buddy{}\n", if w["ended"] == true { " (they ended it)" } else { "" }));
        for n in w["notes"].as_array().into_iter().flatten().take(10) {
            out.push_str(&format!("  {} ({})\n", n["line"].as_str().unwrap_or(""), ago(n["at"].as_u64().unwrap_or(0))));
        }
    }
    out.push_str(&format!("\nEscort and hook-up advert sites: {}\n", if p.adult_services_open { "open for adults" } else { "blocked (default)" }));
    out
}

pub fn run(args: &[String]) -> Result<String, String> {
    let sub = args.get(1).map(String::as_str).unwrap_or("");
    let rest = |i: usize| args.get(i..).map(|a| a.iter().filter(|x| !x.starts_with("--")).cloned().collect::<Vec<_>>().join(" ")).unwrap_or_default();
    let json_out = args.iter().any(|a| a == "--json");
    let flag = |n: &str| args.iter().position(|a| a == n).and_then(|i| args.get(i + 1)).cloned();
    match sub {
        "" | "status" => Ok(status()),
        "add" => {
            let me = flag("--me");
            let name: Vec<&String> = args[2..].iter().take_while(|a| !a.starts_with("--")).collect();
            add(&name.iter().map(|s| s.as_str()).collect::<Vec<_>>().join(" "), me.as_deref(), json_out)
        }
        "invite" => show_invite(&rest(2), json_out),
        "remove" => remove(&rest(2)),
        "accept" => accept(&rest(2)),
        "leave" => leave(&rest(2)),
        "view" => Ok(view().to_string()),
        "sites" => match args.get(2).map(String::as_str) {
            Some("open") => sites(true),
            Some("block") => sites(false),
            _ => Err("usage: thurea buddy sites open|block".into()),
        },
        _ => Err(HELP.into()),
    }
}
