//! Thurea's Android logic in Rust, called from the app's thin Java layer
//! (`com.thurea.guard.Native`). Java keeps only what needs Android's own APIs (device
//! owner, accessibility, VPN slot); the policy, the protection verdicts and the
//! household mesh — including its network loop — live here, shared with the desktop.
//!
//! Files (in the app's private storage): `policy.json`, `mesh.json` (device id, name,
//! household key; arrives only over USB or the setup QR), `parent.key` (this phone's parent
//! signing key, if it is a parent's), `inbox.json` (children's requests waiting for a
//! parent), `asks.json` (this child's own open requests).

use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use serde_json::{json, Value};
use thurea_core::family::{self, ItemKind, Request, Role};
use thurea_core::mesh::{Body, Event, Mesh};
use thurea_core::screen::{self, Clock, UsageReport, Used};
use thurea_core::net::{self, Host, NodeConfig};
use thurea_core::status::dns_verdict;
use thurea_core::policy::write_atomic;
use thurea_core::{crypto, Check, Policy, Report, State};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

pub mod buddy;
pub mod chrome;
pub mod morphe;
pub mod releases;
pub mod screen_time;
pub mod twitch;
pub mod update;
pub mod upkeep;

pub const PLATFORM: &str = "android";

#[derive(Default)]
struct Shared {
    dir: PathBuf,
    policy: Policy,
    /// The policy couldn't be read on a child's phone: `policy` is a stand-in (see `ChildMark`).
    hold: bool,
    report: Report,
    /// Events for Java to show, oldest first.
    events: Vec<Value>,
    peers: Vec<Value>,
    household: String,
    running: bool,
    /// Tells the running mesh thread to stop (re-pairing, new peers).
    stop: Option<Arc<AtomicBool>>,
    /// A parent changed the rules on this phone: push them out now.
    announce: bool,
    /// This child's use today (from the app's own counting), for the parents.
    usage: Option<UsageReport>,
    usage_sent: u64,
}

fn shared() -> &'static Arc<Mutex<Shared>> {
    static S: OnceLock<Arc<Mutex<Shared>>> = OnceLock::new();
    S.get_or_init(|| Arc::new(Mutex::new(Shared::default())))
}

fn lock() -> std::sync::MutexGuard<'static, Shared> {
    shared().lock().unwrap_or_else(|e| e.into_inner())
}

// ── Plain Rust API (tested on the desktop; the JNI functions below only convert) ──

pub fn init(dir: PathBuf) -> String {
    // Mesh debugging: create files/debug (adb, root) to get files/mesh.log.
    if dir.join("debug").exists() {
        std::env::set_var("THUREA_DEBUG_FILE", dir.join("mesh.log"));
    }
    let mut s = lock();
    let path = dir.join("policy.json");
    s.hold = false;
    s.policy = match (Policy::load_or_backup(&path), child_mark(&dir)) {
        (Ok(p), _) => p,
        // A child's phone whose rules are gone stays a child's, on the strictest rules, until a
        // family device sends the real ones. Not saved: the next start tries the files again.
        (Err(_), Some(m)) => {
            s.hold = true;
            m.policy()
        }
        (Err(_), None) => {
            let p = Policy::default();
            let _ = p.save(&path);
            p
        }
    };
    s.dir = dir;
    if s.household.is_empty() {
        s.household = "Not joined to a household".into();
    }
    let out = s.policy.to_json();
    drop(s);
    buddy_start();
    out
}

/// Starts (or updates) the buddy side with this phone's household key and policy.
fn buddy_start() {
    let (dir, policy) = {
        let s = lock();
        (s.dir.clone(), s.policy.clone())
    };
    let f = mesh_file(&dir);
    let name = f.as_ref().map(|f| f.name.clone()).unwrap_or_else(|| "Phone".into());
    let me = f.as_ref().map(|f| f.id.clone()).unwrap_or_default();
    let key = f.and_then(|f| crypto::parse_key(&f.key));
    buddy::start(&dir, &name, &me, key, &policy, |e| lock().events.push(e));
}

/// Tells buddies what a new policy loosened, and follows it.
fn buddy_policy(old: &Policy, new: &Policy, dir: &std::path::Path) {
    let f = mesh_file(dir);
    let me = f.as_ref().map(|f| f.id.clone()).unwrap_or_default();
    buddy::policy_changed(old, new, &me, f.and_then(|f| crypto::parse_key(&f.key)));
}

pub fn policy_json() -> String {
    lock().policy.to_json()
}

pub fn is_blocked(site: &str) -> bool {
    lock().policy.domains().is_blocked(site)
}

/// Is the VPN rule off? Only a child's phone must keep its VPNs on family DNS; every other
/// phone (a single adult's, a parent's, another adult's in a family) may run any VPN.
pub fn vpn_free() -> bool {
    let s = lock();
    s.policy.family.role(&my_id(&s.dir)) != Role::Child
}

/// "free" (not a child's phone: any VPN may run), "ok", "unknown" (no DNS servers reported
/// yet), or "bad:<server>".
pub fn vpn_verdict(dns: &[String]) -> String {
    if vpn_free() {
        return "free".into();
    }
    let fam = lock().policy.family_dns.servers.clone();
    match dns_verdict(dns, &fam) {
        (State::Ok, _) => "ok".into(),
        (State::Unknown, _) => "unknown".into(),
        (State::Degraded, bad) => format!("bad:{}", bad.unwrap_or_default()),
    }
}

/// Java's status lines become this device's report, by the app's own rule
/// (`MainActivity.bad`): "!" lines and "Thurea is not…" are problems, "?" lines are
/// unconfirmed, everything else ("✓ …", "📌 YouTube pinned …") is fine.
pub fn set_status(lines: &str) -> String {
    let mut r = Report::default();
    for (i, l) in lines.lines().map(str::trim).filter(|l| !l.is_empty()).enumerate() {
        let id = format!("android{i}");
        let bad = l.starts_with('!') || l.contains(" ! ") || l.contains("— !") || l.starts_with("Thurea is not") || l.starts_with("Thurea is not");
        let state = if bad {
            State::Degraded
        } else if l.starts_with('?') {
            State::Unknown
        } else {
            State::Ok
        };
        let text = l.trim_start_matches(['✓', '!', '?']).trim();
        r.push(Check::new(&id, state, text));
    }
    let overall = r.overall();
    let first = r.problems().map(|c| c.detail.clone()).next();
    lock().report = r;
    buddy::report(overall, first);
    serde_json::to_string(&overall).unwrap()
}

#[derive(serde::Serialize, serde::Deserialize)]
struct MeshFile {
    id: String,
    name: String,
    key: String,
    #[serde(default)]
    peers: Vec<String>,
}

/// Written while this phone is a child's (`child.json`): enough to know it still is one when
/// `mesh.json` or `policy.json` can't be read. Removed once the family's rules say otherwise.
#[derive(serde::Serialize, serde::Deserialize, PartialEq)]
struct ChildMark {
    device: String,
    child: String,
    parents: Vec<family::Parent>,
}

impl ChildMark {
    /// Stands in for a lost policy: this phone is the child's, with a new child's rules, and only
    /// the family's own parents can replace it.
    fn policy(&self) -> Policy {
        let mut p = Policy::default();
        p.family.parents = self.parents.clone();
        p.family.set_role(&self.device, &self.child, Role::Child, Some(&self.child));
        p
    }
}

fn child_mark(dir: &std::path::Path) -> Option<ChildMark> {
    std::fs::read_to_string(dir.join("child.json")).ok().and_then(|s| serde_json::from_str(&s).ok())
}

/// Keeps `child.json` in step with the role the policy gives this phone.
fn mark_child(s: &Shared, me: &str, child: Option<&str>) {
    let path = s.dir.join("child.json");
    match child {
        Some(c) => {
            let m = ChildMark { device: me.into(), child: c.into(), parents: s.policy.family.parents.clone() };
            if child_mark(&s.dir).as_ref() != Some(&m) {
                let _ = write_atomic(&path, serde_json::to_string(&m).unwrap().as_bytes());
            }
        }
        None => {
            let _ = std::fs::remove_file(path);
        }
    }
}

/// This phone's device id ("" outside a household).
fn my_id(dir: &std::path::Path) -> String {
    mesh_file(dir).map(|f| f.id).or_else(|| child_mark(dir).map(|m| m.device)).unwrap_or_default()
}

fn save_mesh(dir: &std::path::Path, f: &MeshFile) -> bool {
    let json = serde_json::to_string_pretty(f).unwrap();
    let ok = write_atomic(&dir.join("mesh.json"), json.as_bytes()).is_ok();
    ok && write_atomic(&dir.join("mesh.bak"), json.as_bytes()).is_ok()
}

/// Stops the mesh thread so the next `mesh_start` uses the new settings.
fn restart_mesh() {
    if let Some(stop) = lock().stop.take() {
        stop.store(true, Ordering::Relaxed);
    }
}

/// Mesh debugging on or off (from adb, through the DUMP-guarded Remote activity): log to files/mesh.log.
pub fn mesh_debug(on: bool, log: &str) {
    let dir = lock().dir.clone();
    if on {
        let _ = std::fs::write(dir.join("debug"), "");
        std::env::set_var("THUREA_DEBUG_FILE", if log.is_empty() { dir.join("mesh.log") } else { PathBuf::from(log) });
    } else {
        let _ = std::fs::remove_file(dir.join("debug"));
        std::env::remove_var("THUREA_DEBUG_FILE");
    }
}

/// The debug log's last lines (for adb: Remote shows it as the screen note).
pub fn mesh_log() -> String {
    let dir = lock().dir.clone();
    let t = std::fs::read_to_string(dir.join("mesh.log")).unwrap_or_default();
    let lines: Vec<&str> = t.lines().collect();
    lines[lines.len().saturating_sub(40)..].join("\n")
}

/// Adds peers reached by address ("100.64.0.7", "laptop:47823"), comma separated.
pub fn mesh_add_peers(list: &str) -> bool {
    let dir = lock().dir.clone();
    let Some(mut f) = mesh_file(&dir) else {
        return false;
    };
    for p in list.split(',').map(str::trim).filter(|p| !p.is_empty()) {
        if !f.peers.iter().any(|x| x == p) {
            f.peers.push(p.to_string());
        }
    }
    let ok = save_mesh(&dir, &f);
    restart_mesh();
    buddy_start(); // the household key: this phone's buddies can hear from it now
    ok
}

pub fn mesh_join(key: &str, name: &str) -> bool {
    let Some(k) = crypto::parse_key(key) else { return false };
    let dir = lock().dir.clone();
    let old = mesh_file(&dir);
    // The same id as before, or the family wouldn't know this phone any more.
    let id = Some(my_id(&dir)).filter(|i| !i.is_empty()).unwrap_or_else(crypto::new_device_id);
    let f = MeshFile {
        id,
        name: if name.trim().is_empty() { "Phone".into() } else { name.trim().into() },
        key: crypto::hex(&k),
        peers: old.map(|o| o.peers).unwrap_or_default(),
    };
    let ok = save_mesh(&dir, &f);
    restart_mesh();
    buddy_start(); // the household key: this phone's buddies can hear from it now
    ok
}

struct AndroidHost(Arc<Mutex<Shared>>);

impl AndroidHost {
    fn s(&self) -> std::sync::MutexGuard<'_, Shared> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }
}

impl Host for AndroidHost {
    fn local_report(&mut self) -> Report {
        self.s().report.clone()
    }
    fn policy(&self) -> Policy {
        self.s().policy.clone()
    }
    fn adopt_policy(&mut self, p: Policy) {
        let mut s = self.s();
        if !thurea_core::mesh::newer(&p, &s.policy) {
            return;
        }
        let _ = p.save(&s.dir.join("policy.json"));
        s.hold = false;
        let old = std::mem::replace(&mut s.policy, p);
        s.events.push(json!({ "policy_updated": true }));
        let (dir, new) = (s.dir.clone(), s.policy.clone());
        drop(s);
        buddy_policy(&old, &new, &dir);
    }
    fn on_event(&mut self, e: &Event) {
        if let Event::Usage { report } = e {
            let s = self.s();
            let mut all: std::collections::BTreeMap<String, UsageReport> =
                std::fs::read_to_string(s.dir.join("usage.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
            all.insert(format!("{}/{}", report.device, report.child), report.clone());
            let _ = write_atomic(&s.dir.join("usage.json"), serde_json::to_string(&all).unwrap().as_bytes());
            return;
        }
        if let Event::NewerThurea { version, .. } = e {
            // Another device already has a newer release: the phone checks for it now.
            self.s().events.push(json!({ "update_now": version }));
            return;
        }
        if let Event::Request { request } = e {
            let mut s = self.s();
            if s.policy.family.decided(request) || !am_parent(&s.dir, &s.policy) {
                return;
            }
            let mut inbox = read_list::<Request>(&s.dir, "inbox.json");
            if !inbox.iter().any(|r| r.id == request.id) {
                inbox.push(request.clone());
                write_list(&s.dir, "inbox.json", &inbox);
                s.events.push(json!({ "text": e.alert_text().unwrap_or_default(), "request": true }));
            }
            return;
        }
        if let Some(text) = e.alert_text() {
            self.s().events.push(json!({ "text": text, "warning": e.is_warning() }));
        }
    }
    fn tick(&mut self) -> bool {
        std::mem::take(&mut self.s().announce)
    }
    fn outgoing(&mut self) -> Vec<Body> {
        let mut s = self.s();
        let mut out: Vec<Body> = open_asks(&s.dir, &s.policy).into_iter().map(Body::Request).collect();
        let now = thurea_core::now();
        if now.saturating_sub(s.usage_sent) >= 60 {
            if let Some(u) = s.usage.clone() {
                out.push(Body::Usage(u));
                s.usage_sent = now;
            }
        }
        out
    }
    fn on_peers(&mut self, mesh: &Mesh) {
        let mut s = self.s();
        s.peers = mesh
            .peers()
            .map(|p| {
                json!({
                    "id": p.id,
                    "accounts": p.heartbeat.as_ref().map(|h| h.accounts.clone()).unwrap_or_default(),
                    "name": p.name(),
                    "platform": p.heartbeat.as_ref().map(|h| h.platform.clone()).unwrap_or_default(),
                    "app_version": p.heartbeat.as_ref().map(|h| h.app_version.clone()).unwrap_or_default(),
                    "state": p.state(),
                    "last_seen": p.last_seen,
                })
            })
            .collect();
        s.household = net::household_line(mesh, s.report.overall());
    }
}

/// Starts the mesh thread once a household key is present. Returns whether it runs.
pub fn mesh_start() -> bool {
    // A thread told to stop exits within a second (its socket wakes every 500 ms).
    for _ in 0..40 {
        let s = lock();
        if !s.running || s.stop.is_some() {
            break;
        }
        drop(s);
        std::thread::sleep(std::time::Duration::from_millis(50));
    }
    let (dir, running) = {
        let s = lock();
        (s.dir.clone(), s.running)
    };
    if running {
        return true;
    }
    let Some(f) = mesh_file(&dir) else {
        return false;
    };
    let Some(key) = crypto::parse_key(&f.key) else { return false };
    let mut cfg = NodeConfig::new(f.id, f.name, PLATFORM, key);
    cfg.peers = f.peers;
    let stop = Arc::new(AtomicBool::new(false));
    {
        let mut s = lock();
        s.running = true;
        s.stop = Some(stop.clone());
    }
    let state = shared().clone();
    std::thread::Builder::new()
        .name("thurea-mesh".into())
        .spawn(move || {
            let mut host = AndroidHost(state.clone());
            while !stop.load(Ordering::Relaxed) {
                if net::run(&cfg, &mut host, &stop).is_ok() {
                    break;
                }
                std::thread::sleep(std::time::Duration::from_secs(10));
            }
            state.lock().unwrap_or_else(|e| e.into_inner()).running = false;
        })
        .is_ok()
}

/// Pending events as a JSON array; clears them.
pub fn poll_events() -> String {
    let ev = std::mem::take(&mut lock().events);
    Value::Array(ev).to_string()
}

/// {"line": "3 of 3 devices protected", "peers": [...]}
pub fn household() -> String {
    let s = lock();
    json!({ "line": s.household, "peers": s.peers, "joined": mesh_file(&s.dir).is_some() }).to_string()
}

// ── Family: parents decide, children ask ──

fn read_list<T: serde::de::DeserializeOwned>(dir: &std::path::Path, file: &str) -> Vec<T> {
    std::fs::read_to_string(dir.join(file)).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default()
}

fn write_list<T: serde::Serialize>(dir: &std::path::Path, file: &str, v: &[T]) {
    let _ = write_atomic(&dir.join(file), serde_json::to_string(v).unwrap().as_bytes());
}

/// `mesh.json`, or the copy `save_mesh` keeps beside it if that is damaged.
fn mesh_file(dir: &std::path::Path) -> Option<MeshFile> {
    ["mesh.json", "mesh.bak"].iter().find_map(|f| serde_json::from_str(&std::fs::read_to_string(dir.join(f)).ok()?).ok())
}

fn parent_secret(dir: &std::path::Path) -> Option<String> {
    std::fs::read_to_string(dir.join("parent.key")).ok().map(|s| s.trim().to_string()).filter(|s| crypto::parent_public(s).is_some())
}

/// This phone's parent key, made now if it has none. `None` if it can't be stored: a family whose
/// only parent key was lost could never be changed again.
fn own_parent_key(dir: &std::path::Path) -> Option<String> {
    parent_secret(dir).or_else(|| {
        let (sk, _) = crypto::new_parent_key();
        write_atomic(&dir.join("parent.key"), sk.as_bytes()).ok().map(|_| sk)
    })
}

/// Is this phone one of the family's parents?
fn am_parent(dir: &std::path::Path, policy: &Policy) -> bool {
    parent_secret(dir).and_then(|k| crypto::parent_public(&k)).is_some_and(|k| policy.family.is_parent(&k))
}

/// This child's requests that no parent has answered yet.
fn open_asks(dir: &std::path::Path, policy: &Policy) -> Vec<Request> {
    let now = thurea_core::now();
    read_list::<Request>(dir, "asks.json")
        .into_iter()
        .filter(|r| !policy.family.decided(r) && now.saturating_sub(r.at) < 7 * 86400)
        .collect()
}

/// Everything the Family / child screens show, as JSON.
pub fn family_json() -> String {
    let s = lock();
    let me = my_id(&s.dir);
    let fam = &s.policy.family;
    let child = fam.child_of(&me);
    let parent = am_parent(&s.dir, &s.policy);
    // Drop answered requests from the inbox.
    let inbox: Vec<Request> = read_list::<Request>(&s.dir, "inbox.json").into_iter().filter(|r| !fam.decided(r)).collect();
    write_list(&s.dir, "inbox.json", &inbox);
    let children: serde_json::Map<String, Value> = fam
        .children
        .iter()
        .map(|(name, r)| {
            let cats: serde_json::Map<String, Value> = r.categories.iter().map(|(c, a)| (c.clone(), json!(*a == family::Access::Allowed))).collect();
            (name.clone(), json!({ "categories": cats, "allowed_apps": r.allowed_apps, "allowed_sites": r.allowed_sites, "screen": r.screen, "grants": r.grants.iter().filter(|g| g.until > thurea_core::now()).collect::<Vec<_>>(),
                                    "hold_new_apps": r.hold_new_apps, "block_debugging": r.block_debugging }))
        })
        .collect();
    json!({
        "joined": !me.is_empty(),
        "device": me,
        "has_family": !fam.parents.is_empty(),
        "parent": parent,
        "parents": fam.parents.iter().map(|p| p.name.clone()).collect::<Vec<_>>(),
        "role": if child.is_some() { "child" } else { "adult" },
        "child": child.as_ref().map(|(n, _)| n.clone()),
        "devices": fam.devices,
        "children": children,
        "inbox": inbox.iter().map(|r| {
            let mut v = serde_json::to_value(r).unwrap();
            if r.kind == ItemKind::Parent { v["code"] = json!(family::match_code(&r.item)); }
            v
        }).collect::<Vec<_>>(),
        "asks": open_asks(&s.dir, &s.policy),
        "join_code": open_asks(&s.dir, &s.policy).iter().find(|r| r.kind == ItemKind::Parent).map(|r| family::match_code(&r.item)),
        "relay": s.policy.relay,
        "usage": std::fs::read_to_string(s.dir.join("usage.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).unwrap_or(json!({})),
        "my_usage": s.usage,
    })
    .to_string()
}

/// What this phone must enforce now (see `thurea_core::family::android_plan`).
/// `clock_json`: {"day": "YYYY-MM-DD", "minute": local minute of day, "used": {app: minutes},
/// "labels": {app: name}} — today's use as the app counted it. Empty: no screen time.
///
/// `role` is "unknown" before `init` has read the policy: never to be taken for an adult's.
/// `hold`: the family's rules couldn't be read, so nothing that is closed may be opened.
pub fn android_plan(apps_json: &str, known_json: &str, clock_json: &str) -> String {
    let mut s = lock();
    if s.dir.as_os_str().is_empty() {
        return json!({ "role": "unknown" }).to_string();
    }
    let me = my_id(&s.dir);
    let apps: Vec<String> = serde_json::from_str(apps_json).unwrap_or_default();
    let known: Vec<String> = serde_json::from_str(known_json).unwrap_or_default();
    let c: Value = serde_json::from_str(clock_json).unwrap_or_default();
    let now = thurea_core::now();
    let used: Used = serde_json::from_value(c["used"].clone()).unwrap_or_default();
    let clock = c["day"].as_str().map(|d| Clock { now, day: d.to_string(), minute: c["minute"].as_u64().unwrap_or(0).min(1439) as u16 });
    let bonus = clock.as_ref().map_or(0, |k| code_bonus(&s.dir, &k.day));
    let plan = family::android_plan_at(&s.policy, &me, &apps, &known, now, &used, clock.as_ref(), bonus);
    mark_child(&s, &me, plan.child.as_deref());
    // Today's use, for the parents (sent with the heartbeats).
    if let (Some(child), Some(k), Some(sum)) = (&plan.child, &clock, &plan.screen) {
        let mut top: Vec<(String, String, u32)> = used
            .iter()
            .filter(|(_, m)| **m > 0)
            .map(|(a, m)| (a.clone(), c["labels"][a].as_str().unwrap_or(a).to_string(), *m))
            .collect();
        top.sort_by(|a, b| b.2.cmp(&a.2));
        top.truncate(6);
        s.usage = Some(UsageReport { device: me.clone(), child: child.clone(), day: k.day.clone(), used: sum.used, allowed: sum.allowed, top, at: now });
    }
    // The words the child's screens show: today's screen time, and why each closed app is closed.
    let mut out = serde_json::to_value(&plan).unwrap();
    out["hold"] = json!(s.hold);
    out["screen_line"] = json!(plan.screen.as_ref().map(screen_time::line).unwrap_or_default());
    if let Some(list) = out["suspend"].as_array_mut() {
        for (entry, (_, verdict)) in list.iter_mut().zip(&plan.suspend) {
            entry[1]["reason"] = json!(screen_time::reason(verdict));
        }
    }
    out.to_string()
}

// ── Offline codes ──

#[derive(serde::Serialize, serde::Deserialize, Default)]
struct Codes {
    day: String,
    minutes: u32,
    used: Vec<String>,
    tries: Vec<u64>,
}

fn code_bonus(dir: &std::path::Path, day: &str) -> u32 {
    let c: Codes = std::fs::read_to_string(dir.join("codes.json")).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default();
    if c.day == day { c.minutes } else { 0 }
}

/// A child types a parent's offline code. Five wrong tries an hour at most.
pub fn use_code(code: &str, day: &str) -> String {
    let s = lock();
    let Some(f) = mesh_file(&s.dir) else { return "! This phone isn't in a household".into() };
    let Some((child, _)) = s.policy.family.child_of(&f.id) else { return "! This isn't a child's device".into() };
    let Some(key) = crypto::parse_key(&f.key) else { return "! Household key damaged".into() };
    let path = s.dir.join("codes.json");
    let mut c: Codes = std::fs::read_to_string(&path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
    let now = thurea_core::now();
    c.tries.retain(|t| now.saturating_sub(*t) < 3600);
    if c.tries.len() >= 5 {
        return "! Too many wrong codes — try again in an hour".into();
    }
    if c.day != day {
        c = Codes { day: day.into(), tries: c.tries, ..Default::default() };
    }
    let digits: String = code.chars().filter(char::is_ascii_digit).collect();
    let msg = match screen::check_code(&key, &child, day, code) {
        Some(_) if c.used.contains(&digits) => "! That code was already used".to_string(),
        Some(m) => {
            c.minutes += m;
            c.used.push(digits);
            format!("✓ {m} more minutes today")
        }
        None => {
            c.tries.push(now);
            "! That code isn't right (codes work on the day they're made)".to_string()
        }
    };
    let _ = write_atomic(&path, serde_json::to_string(&c).unwrap().as_bytes());
    msg
}

/// On a parent's phone: a code giving `minutes` extra to `child` today.
pub fn family_code(child: &str, minutes: u32, day: &str) -> String {
    let s = lock();
    if !am_parent(&s.dir, &s.policy) {
        return "! Only a parent's phone makes codes".into();
    }
    if !screen::CODE_MINUTES.contains(&minutes) {
        return "! Codes are for 15, 30, 60 or 120 minutes".into();
    }
    match mesh_file(&s.dir).and_then(|f| crypto::parse_key(&f.key)) {
        Some(k) => screen::offline_code(&k, child, day, minutes),
        None => "! This phone isn't in a household".into(),
    }
}

/// A parent's screen-time change for a child. `what`: daily (minutes, 0 = off), limit (key,
/// minutes, 0 = off), bedtime ("HH:MM-HH:MM" or "off"), pause (minutes, 0 = resume), lock,
/// extra (minutes today; `b` = day), always (package, "on"/"off").
pub fn family_screen(child: &str, what: &str, a: &str, b: &str) -> String {
    let now = thurea_core::now();
    // Check first (a bad entry shouldn't produce a signed no-op).
    if let Err(e) = screen::ScreenTime::default().change(what, a, b, now) {
        return format!("! {e}");
    }
    let (child, what, a, b) = (child.to_string(), what.to_string(), a.to_string(), b.to_string());
    parent_change(move |p| {
        let _ = p.family.children.entry(child).or_default().screen.change(&what, &a, &b, now);
    })
}

/// A child asks for an app ("app") or a site ("site"). Sent with every heartbeat until answered.
pub fn ask(kind: &str, item: &str, label: &str) -> String {
    let s = lock();
    let me = my_id(&s.dir);
    let Some((child, _)) = s.policy.family.child_of(&me) else { return "! This isn't a child's device".into() };
    let kind = if kind == "site" { ItemKind::Site } else { ItemKind::App };
    let item = if kind == ItemKind::Site {
        match thurea_core::matcher::normalize_host(item) {
            Some(h) => h,
            None => return "! That isn't a website address".into(),
        }
    } else {
        item.trim().to_string()
    };
    let mut asks = open_asks(&s.dir, &s.policy);
    if asks.iter().any(|r| r.item == item) {
        return "✓ Already asked — waiting for a parent".into();
    }
    asks.push(Request::new(&me, &child, kind, &item, if label.trim().is_empty() { &item } else { label.trim() }, thurea_core::now()));
    write_list(&s.dir, "asks.json", &asks);
    drop(s);
    restart_mesh(); // send now, not at the next heartbeat
    "✓ Asked — a parent will see it".into()
}

/// Asks the family's parents to make this phone a parent's too. Returns a message with the
/// match code the approving parent will see.
pub fn family_join(name: &str) -> String {
    let s = lock();
    let me = my_id(&s.dir);
    if me.is_empty() {
        return "! Join the household first".into();
    }
    if s.policy.family.parents.is_empty() {
        return "! There's no family yet — start one".into();
    }
    if am_parent(&s.dir, &s.policy) {
        return "✓ This phone is already a parent's".into();
    }
    let Some(secret) = own_parent_key(&s.dir) else { return "! Couldn't save this phone's parent key: is its storage full?".into() };
    let key = crypto::parent_public(&secret).unwrap();
    let code = family::match_code(&key);
    let mut asks = open_asks(&s.dir, &s.policy);
    if !asks.iter().any(|r| r.kind == ItemKind::Parent) {
        let name = if name.trim().is_empty() { "Parent" } else { name.trim() };
        asks.push(Request::new(&me, "", ItemKind::Parent, &key, name, thurea_core::now()));
        write_list(&s.dir, "asks.json", &asks);
    }
    drop(s);
    restart_mesh();
    format!("✓ Asked — on a parent's device, approve the request showing {code}")
}

/// Sets (or clears, with "") the household's relay. Parents only.
pub fn family_relay(addr: &str) -> String {
    let a = addr.trim().to_string();
    if !a.is_empty() && !a.contains(':') && a.parse::<std::net::IpAddr>().is_err() && !a.contains('.') {
        return "! That doesn't look like an address (host or host:port)".into();
    }
    parent_change(|p| p.relay = if a.is_empty() { None } else { Some(a) })
}

/// A parent's change: signs with this phone's parent key, saves, and lets the app re-apply.
fn parent_change(edit: impl FnOnce(&mut Policy)) -> String {
    let mut s = lock();
    let Some(secret) = parent_secret(&s.dir) else { return "! This phone isn't a parent's".into() };
    let mut p = s.policy.clone();
    if let Err(e) = p.parent_edit(&secret, edit) {
        return format!("! {e}");
    }
    if let Err(e) = p.save(&s.dir.join("policy.json")) {
        return format!("! Couldn't save: {e}");
    }
    let old = std::mem::replace(&mut s.policy, p);
    s.announce = true;
    s.events.push(json!({ "policy_updated": true }));
    let (dir, new) = (s.dir.clone(), s.policy.clone());
    drop(s);
    buddy_policy(&old, &new, &dir);
    "✓ Done — your family's devices follow within seconds".into()
}

/// A change this phone's owner may make: a parent signs it once there's a family; a phone
/// with no family is its adult's own (Thurea is the device owner: opening it is the admin step).
fn owner_change(edit: impl FnOnce(&mut Policy)) -> String {
    if !lock().policy.family.parents.is_empty() {
        return parent_change(edit);
    }
    let mut s = lock();
    let mut p = s.policy.clone();
    edit(&mut p);
    p.version = (p.version + 1).max(thurea_core::now());
    if let Err(e) = p.validate() {
        return format!("! {e}");
    }
    if let Err(e) = p.save(&s.dir.join("policy.json")) {
        return format!("! Couldn't save: {e}");
    }
    let old = std::mem::replace(&mut s.policy, p);
    s.announce = true;
    s.events.push(json!({ "policy_updated": true }));
    let (dir, new) = (s.dir.clone(), s.policy.clone());
    drop(s);
    buddy_policy(&old, &new, &dir);
    "✓ Done".into()
}

// ── Buddies (opt-in) ──

pub fn buddy_view() -> String {
    let p = lock().policy.clone();
    buddy::view(&p)
}

/// Adds a buddy; returns the invite (JSON) or "! why".
pub fn buddy_add(name: &str, me: &str) -> String {
    let (dir, policy) = {
        let s = lock();
        (s.dir.clone(), s.policy.clone())
    };
    let Some(key) = mesh_file(&dir).and_then(|f| crypto::parse_key(&f.key)) else {
        return "! Set up this phone's household first (Thurea on a computer → Phones)".into();
    };
    let b = match buddy::new_buddy(&policy, name, me) {
        Ok(b) => b,
        Err(e) => return format!("! {e}"),
    };
    let bb = b.clone();
    let r = owner_change(move |p| p.buddies.push(bb));
    if r.starts_with('!') {
        return r;
    }
    let p = lock().policy.clone();
    buddy::invite_json(&b, &p, &key)
}

pub fn buddy_invite(id: &str) -> String {
    let (dir, p) = {
        let s = lock();
        (s.dir.clone(), s.policy.clone())
    };
    let Some(key) = mesh_file(&dir).and_then(|f| crypto::parse_key(&f.key)) else { return "! No household".into() };
    match p.buddies.iter().find(|b| b.id == id) {
        Some(b) => buddy::invite_json(b, &p, &key),
        None => "! Not found".into(),
    }
}

pub fn buddy_remove(id: &str) -> String {
    let id = id.to_string();
    owner_change(move |p| p.buddies.retain(|b| b.id != id))
}

/// Starts a family with this phone as a parent's (needs the household mesh).
pub fn family_create(name: &str) -> String {
    let mut s = lock();
    if mesh_file(&s.dir).is_none() {
        return "! Join the household first (pair this phone with a computer)".into();
    }
    if !s.policy.family.parents.is_empty() {
        return "! There's already a family: a parent must add you".into();
    }
    let Some(secret) = own_parent_key(&s.dir) else { return "! Couldn't save this phone's parent key: is its storage full?".into() };
    let mut p = s.policy.clone();
    let name = if name.trim().is_empty() { "Parent" } else { name.trim() };
    if let Err(e) = p.add_parent(name, &secret, None) {
        return format!("! {e}");
    }
    if let Err(e) = p.save(&s.dir.join("policy.json")) {
        return format!("! Couldn't save: {e}");
    }
    s.policy = p;
    s.announce = true;
    s.events.push(json!({ "policy_updated": true }));
    format!("✓ Family started — {name} is a parent")
}

pub fn family_set_role(device: &str, name: &str, role: &str, child: &str) -> String {
    let role = if role == "child" { Role::Child } else { Role::Adult };
    let child = Some(child.trim()).filter(|c| !c.is_empty());
    parent_change(|p| p.family.set_role(device, name, role, child))
}

/// Answers a request: approve for `minutes` (0 = for good) or decline.
pub fn family_answer(id: &str, approve: bool, minutes: i64) -> String {
    let dir = lock().dir.clone();
    let Some(r) = read_list::<Request>(&dir, "inbox.json").into_iter().find(|r| r.id == id) else { return "! That request is gone".into() };
    let now = thurea_core::now();
    let msg = parent_change(|p| p.family.answer(&r, approve, (minutes > 0).then_some(minutes as u64), now));
    if msg.starts_with('✓') {
        let left: Vec<Request> = read_list::<Request>(&dir, "inbox.json").into_iter().filter(|x| x.id != id).collect();
        write_list(&dir, "inbox.json", &left);
    }
    msg
}

pub fn family_category(child: &str, category: &str, allowed: bool) -> String {
    let a = if allowed { family::Access::Allowed } else { family::Access::Blocked };
    parent_change(|p| {
        p.family.children.entry(child.into()).or_default().categories.insert(category.into(), a);
    })
}

/// A child's switch: "hold_new_apps" or "block_debugging".
pub fn family_flag(child: &str, flag: &str, on: bool) -> String {
    if !matches!(flag, "hold_new_apps" | "block_debugging") {
        return "! Unknown setting".into();
    }
    parent_change(|p| {
        let r = p.family.children.entry(child.into()).or_default();
        if flag == "hold_new_apps" {
            r.hold_new_apps = on;
        } else {
            r.block_debugging = on;
        }
    })
}

/// A user account on a household computer: a child's (`child`) or an adult's ("").
pub fn family_account(device: &str, name: &str, user: &str, child: &str) -> String {
    let (device, name, user) = (device.to_string(), name.to_string(), user.to_string());
    let child = Some(child.trim().to_string()).filter(|c| !c.is_empty());
    parent_change(move |p| p.family.set_account(&device, &name, &user, child.as_deref()))
}

pub fn family_revoke(child: &str, item: &str) -> String {
    parent_change(|p| {
        if let Some(r) = p.family.children.get_mut(child) {
            r.revoke(item);
        }
    })
}

// ── JNI ──

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn out(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn jbool(b: bool) -> jboolean {
    if b { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_init<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, dir: JString<'l>) -> jstring {
    let d = jstr(&mut env, &dir);
    let r = init(PathBuf::from(d));
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_policyJson<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    let r = policy_json();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_isBlocked<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, site: JString<'l>) -> jboolean {
    let s = jstr(&mut env, &site);
    jbool(is_blocked(&s))
}

/// Text typed into an app (X, Grok, Reddit, any search or chat box): "porn", "topic" or "".
/// `services`: an adult's phone (escort and massage searches pass); `finished`: read the last word too.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_adultText<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, text: JString<'l>, services: jboolean, finished: jboolean) -> jstring {
    let t = jstr(&mut env, &text);
    let kind = thurea_core::words::classify_typing(&t, services != 0, finished != 0);
    out(&mut env, kind.as_str().to_string())
}

/// A medical or educational search. The words still classify as porn.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_adultEducation<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, text: JString<'l>) -> jboolean {
    let t = jstr(&mut env, &text);
    jbool(thurea_core::words::education(&t))
}

/// The text may still become a medical search.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_adultEducationPending<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, text: JString<'l>) -> jboolean {
    let t = jstr(&mut env, &text);
    jbool(thurea_core::words::education_pending(&t))
}

/// Is this installed app an adult one (thurea_core::apps)? `labels`: a JSON list of its names.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_adultApp<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, package: JString<'l>, labels: JString<'l>, services: jboolean) -> jboolean {
    let (p, l) = (jstr(&mut env, &package), jstr(&mut env, &labels));
    let labels: Vec<String> = serde_json::from_str(&l).unwrap_or_default();
    jbool(thurea_core::apps::is_adult(&p, &labels, services != 0))
}

/// The same for X and Reddit, where more counts. `sent`: the search is made, not still being typed.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_adultFeedText<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, text: JString<'l>, services: jboolean, finished: jboolean, sent: jboolean) -> jstring {
    let t = jstr(&mut env, &text);
    let kind = thurea_core::words::classify_feed(&t, services != 0, finished != 0, sent != 0);
    out(&mut env, kind.as_str().to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_vpnFree<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jboolean {
    jbool(vpn_free())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_vpnVerdict<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, dns: JObjectArray<'l>) -> jstring {
    let n = env.get_array_length(&dns).unwrap_or(0);
    let mut v = Vec::new();
    for i in 0..n {
        if let Ok(o) = env.get_object_array_element(&dns, i) {
            let s = JString::from(o);
            v.push(jstr(&mut env, &s));
        }
    }
    let r = vpn_verdict(&v);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_setStatus<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, lines: JString<'l>) -> jstring {
    let l = jstr(&mut env, &lines);
    let r = set_status(&l);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_meshJoin<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, key: JString<'l>, name: JString<'l>) -> jboolean {
    let (k, n) = (jstr(&mut env, &key), jstr(&mut env, &name));
    jbool(mesh_join(&k, &n))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_meshAddPeers<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, list: JString<'l>) -> jboolean {
    let l = jstr(&mut env, &list);
    jbool(mesh_add_peers(&l))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_meshStart<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jboolean {
    jbool(mesh_start())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_pollEvents<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    let r = poll_events();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_household<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    let r = household();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyJson<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    let r = family_json();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_androidPlan<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, apps: JString<'l>, known: JString<'l>, clock: JString<'l>) -> jstring {
    let (a, k, c) = (jstr(&mut env, &apps), jstr(&mut env, &known), jstr(&mut env, &clock));
    let r = android_plan(&a, &k, &c);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_ask<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, kind: JString<'l>, item: JString<'l>, label: JString<'l>) -> jstring {
    let (k, i, l) = (jstr(&mut env, &kind), jstr(&mut env, &item), jstr(&mut env, &label));
    let r = ask(&k, &i, &l);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyCreate<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, name: JString<'l>) -> jstring {
    let n = jstr(&mut env, &name);
    let r = family_create(&n);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familySetRole<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, device: JString<'l>, name: JString<'l>, role: JString<'l>, child: JString<'l>) -> jstring {
    let (d, n, ro, c) = (jstr(&mut env, &device), jstr(&mut env, &name), jstr(&mut env, &role), jstr(&mut env, &child));
    let r = family_set_role(&d, &n, &ro, &c);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyAnswer<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, id: JString<'l>, approve: jboolean, minutes: jni::sys::jint) -> jstring {
    let i = jstr(&mut env, &id);
    let r = family_answer(&i, approve != 0, minutes as i64);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyCategory<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, child: JString<'l>, category: JString<'l>, allowed: jboolean) -> jstring {
    let (c, cat) = (jstr(&mut env, &child), jstr(&mut env, &category));
    let r = family_category(&c, &cat, allowed != 0);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyFlag<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, child: JString<'l>, flag: JString<'l>, on: jboolean) -> jstring {
    let (c, f) = (jstr(&mut env, &child), jstr(&mut env, &flag));
    let r = family_flag(&c, &f, on != 0);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyJoin<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, name: JString<'l>) -> jstring {
    let n = jstr(&mut env, &name);
    let r = family_join(&n);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyRelay<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, addr: JString<'l>) -> jstring {
    let a = jstr(&mut env, &addr);
    let r = family_relay(&a);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_useCode<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, code: JString<'l>, day: JString<'l>) -> jstring {
    let (c, d) = (jstr(&mut env, &code), jstr(&mut env, &day));
    let r = use_code(&c, &d);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyCode<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, child: JString<'l>, minutes: jni::sys::jint, day: JString<'l>) -> jstring {
    let (c, d) = (jstr(&mut env, &child), jstr(&mut env, &day));
    let r = family_code(&c, minutes.max(0) as u32, &d);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyScreen<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, child: JString<'l>, what: JString<'l>, a: JString<'l>, b: JString<'l>) -> jstring {
    let (c, w, x, y) = (jstr(&mut env, &child), jstr(&mut env, &what), jstr(&mut env, &a), jstr(&mut env, &b));
    let r = family_screen(&c, &w, &x, &y);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_meshDebug<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, on: jboolean, log: JString<'l>) {
    let l = jstr(&mut env, &log);
    mesh_debug(on != 0, &l)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyAccount<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, device: JString<'l>, name: JString<'l>, user: JString<'l>, child: JString<'l>) -> jstring {
    let (d, n, u, c) = (jstr(&mut env, &device), jstr(&mut env, &name), jstr(&mut env, &user), jstr(&mut env, &child));
    let r = family_account(&d, &n, &u, &c);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyRevoke<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, child: JString<'l>, item: JString<'l>) -> jstring {
    let (c, i) = (jstr(&mut env, &child), jstr(&mut env, &item));
    let r = family_revoke(&c, &i);
    out(&mut env, r)
}

/// Today's verse by this phone's local date (`utc_offset_secs`), the same as on Windows and Linux:
/// `{"ref","text","translation","notice"}`.
pub fn verse_today(utc_offset_secs: i64) -> String {
    let v = thurea_core::verses::today(utc_offset_secs);
    let (translation, notice) = thurea_core::verses::translation();
    json!({"ref": v.reference, "text": v.text, "translation": translation, "notice": notice}).to_string()
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyView<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    out(&mut env, buddy_view())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyAdd<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, name: JString<'l>, me: JString<'l>) -> jstring {
    let (n, m) = (jstr(&mut env, &name), jstr(&mut env, &me));
    out(&mut env, buddy_add(&n, &m))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyInvite<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, id: JString<'l>) -> jstring {
    let id = jstr(&mut env, &id);
    out(&mut env, buddy_invite(&id))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyRemove<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, id: JString<'l>) -> jstring {
    let id = jstr(&mut env, &id);
    out(&mut env, buddy_remove(&id))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyPeek<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, code: JString<'l>) -> jstring {
    let c = jstr(&mut env, &code);
    out(&mut env, buddy::peek(&c))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyAccept<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, code: JString<'l>) -> jstring {
    let c = jstr(&mut env, &code);
    out(&mut env, buddy::accept(&c))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyLeave<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, id: JString<'l>) -> jstring {
    let id = jstr(&mut env, &id);
    out(&mut env, buddy::leave(&id))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyMailboxOut<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    out(&mut env, buddy::mailbox_out())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyMailboxes<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    out(&mut env, buddy::mailboxes())
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_buddyMailboxIn<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, topic: JString<'l>, text: JString<'l>) -> jstring {
    let (t, x) = (jstr(&mut env, &topic), jstr(&mut env, &text));
    out(&mut env, buddy::mailbox_in(&t, &x))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_verseToday<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, utc_offset_secs: jlong) -> jstring {
    let r = verse_today(utc_offset_secs);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_updatePlan<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, manifest: JString<'l>, have: JString<'l>) -> jstring {
    let (m, h) = (jstr(&mut env, &manifest), jstr(&mut env, &have));
    let r = update::plan(&m, &h).to_string();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_apkMatches<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, path: JString<'l>, sha256: JString<'l>) -> jboolean {
    let (p, s) = (jstr(&mut env, &path), jstr(&mut env, &sha256));
    jbool(update::file_matches(&p, &s))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_latestRelease<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, body: JString<'l>, asset_prefix: JString<'l>) -> jstring {
    let (b, a) = (jstr(&mut env, &body), jstr(&mut env, &asset_prefix));
    let r = releases::latest(&b, &a).to_string();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_newerVersion<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, a: JString<'l>, b: JString<'l>) -> jboolean {
    let (x, y) = (jstr(&mut env, &a), jstr(&mut env, &b));
    jbool(releases::newer(&x, &y))
}

/// `{"host", "doh_host"}` for this phone's plan (`android_plan`'s JSON): see `chrome::dns`.
pub fn family_dns(plan_json: &str) -> String {
    let plan: Value = serde_json::from_str(plan_json).unwrap_or_default();
    chrome::dns(&lock().policy, &plan).to_string()
}

/// Chrome's managed settings for this phone's plan: see `chrome::restrictions`.
pub fn chrome_restrictions(plan_json: &str, doh_reachable: bool) -> String {
    let plan: Value = serde_json::from_str(plan_json).unwrap_or_default();
    chrome::restrictions(&lock().policy, &plan, doh_reachable).to_string()
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_familyDns<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, plan: JString<'l>) -> jstring {
    let p = jstr(&mut env, &plan);
    let r = family_dns(&p);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_chromeRestrictions<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, plan: JString<'l>, doh_reachable: jboolean) -> jstring {
    let p = jstr(&mut env, &plan);
    let r = chrome_restrictions(&p, doh_reachable != JNI_FALSE);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_screenAdd<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, stored: JString<'l>, day: JString<'l>, app: JString<'l>, ms: jlong) -> jstring {
    let (s, d, a) = (jstr(&mut env, &stored), jstr(&mut env, &day), jstr(&mut env, &app));
    let r = screen_time::add_use(&s, &d, &a, ms.max(0) as u64);
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_screenMinutes<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, stored: JString<'l>, day: JString<'l>) -> jstring {
    let (s, d) = (jstr(&mut env, &stored), jstr(&mut env, &day));
    let r = screen_time::minutes_today(&s, &d).to_string();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_duration<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, minutes: jlong) -> jstring {
    let r = screen_time::duration(minutes.max(0) as u64);
    out(&mut env, r)
}

// ── Patching YouTube and YouTube Music on the phone (morphe.rs) ──

/// "" if the patches bundle at `path` carries Morphe's signature, else why not.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_morpheSigned<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, path: JString<'l>) -> jstring {
    let p = jstr(&mut env, &path);
    let r = morphe::verify_patches(&p).err().unwrap_or_default();
    out(&mut env, r)
}

/// `kind`: "patches" or "manager" (Morphe's API answers), or "microg" (GitHub's latest-release
/// answer; `abis` the phone's ABIs as JSON). `{"tag","url"}` or `{}`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_morpheRelease<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, kind: JString<'l>, body: JString<'l>, abis: JString<'l>) -> jstring {
    let (k, b, a) = (jstr(&mut env, &kind), jstr(&mut env, &body), jstr(&mut env, &abis));
    let r = match k.as_str() {
        "patches" => morphe::patches_release(&b),
        "manager" => morphe::manager_release(&b),
        "microg" => morphe::microg_release(&b, &a),
        _ => json!({}),
    };
    out(&mut env, r.to_string())
}

/// Is an APK (its certificates' SHA-256s, JSON) genuine `who`: "manager" (Morphe Manager),
/// "youtube" or "music" (Google's)?
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_morpheGenuine<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, who: JString<'l>, certs: JString<'l>) -> jboolean {
    let (w, c) = (jstr(&mut env, &who), jstr(&mut env, &certs));
    jbool(if w == "manager" { morphe::genuine_manager(&c) } else { morphe::genuine_app(&w, &c) })
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_morphePlan<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, app: JString<'l>, have: JString<'l>, tag: JString<'l>, targets: JString<'l>) -> jstring {
    let (a, h, t, g) = (jstr(&mut env, &app), jstr(&mut env, &have), jstr(&mut env, &tag), jstr(&mut env, &targets));
    let r = morphe::plan(&a, &h, &t, &g).to_string();
    out(&mut env, r)
}

// ── Keeping the patched apps up to date (upkeep.rs) ──

/// The patches and Manager versions to try, in order: see `upkeep::attempts`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchAttempts<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, by: JString<'l>, patches: JString<'l>, manager: JString<'l>, good_patches: JString<'l>, good_manager: JString<'l>, skip: JString<'l>, ours: jboolean) -> jstring {
    let (b, p, m) = (jstr(&mut env, &by), jstr(&mut env, &patches), jstr(&mut env, &manager));
    let (gp, gm, s) = (jstr(&mut env, &good_patches), jstr(&mut env, &good_manager), jstr(&mut env, &skip));
    let r = upkeep::attempts(&b, &p, &m, &gp, &gm, &s, ours != JNI_FALSE).to_string();
    out(&mut env, r)
}

/// See `upkeep::due`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchDue<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, newest: JString<'l>, have: JString<'l>, skip: JString<'l>, failures: jni::sys::jint, broken: jboolean, hours: jlong) -> jboolean {
    let (n, h, s) = (jstr(&mut env, &newest), jstr(&mut env, &have), jstr(&mut env, &skip));
    jbool(upkeep::due(&n, &h, &s, failures, broken != JNI_FALSE, hours))
}

/// "wifi", "battery" or "": see `upkeep::hold`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchHold<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, metered: jboolean, battery: jni::sys::jint, charging: jboolean) -> jstring {
    out(&mut env, upkeep::hold(metered != JNI_FALSE, battery, charging != JNI_FALSE).to_string())
}

/// What an app's card says about its updates: see `upkeep::card`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchCard<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, state: JString<'l>) -> jstring {
    let s = jstr(&mut env, &state);
    out(&mut env, upkeep::card(&s).to_string())
}

/// "back", "official" or "tell": see `upkeep::crashed`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchCrashed<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, days: jlong, has_previous: jboolean, has_official: jboolean) -> jstring {
    out(&mut env, upkeep::crashed(days, has_previous != JNI_FALSE, has_official != JNI_FALSE).to_string())
}

/// See `upkeep::download`.
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patcherDownload<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, what: JString<'l>, version: JString<'l>) -> jstring {
    let (w, v) = (jstr(&mut env, &what), jstr(&mut env, &version));
    let r = upkeep::download(&w, &v);
    out(&mut env, r)
}

/// APKMirror steps for `app`: "release" (a = version) or "variant" (a = page, b = version,
/// c = the phone as JSON: `{"abis", "sdk", "dpi"}`, or just its ABIs). The download pages after that are as for Twitch (`apkmirror`).
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_morpheApkmirror<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, step: JString<'l>, app: JString<'l>, a: JString<'l>, b: JString<'l>, c: JString<'l>) -> jstring {
    let (s, p, x, y, z) = (jstr(&mut env, &step), jstr(&mut env, &app), jstr(&mut env, &a), jstr(&mut env, &b), jstr(&mut env, &c));
    let r = match s.as_str() {
        "release" => morphe::apkmirror_release(&p, &x),
        "variant" => morphe::apkmirror_variant(&p, &x, &y, &z),
        _ => String::new(),
    };
    out(&mut env, r)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_flow() {
        let dir = std::env::temp_dir().join(format!("thurea-android-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let p = init(dir.clone());
        assert!(Policy::from_json(&p).is_ok());
        assert!(is_blocked("m.pornhub.com"));
        // No family yet (a single adult's phone): any VPN may run, whatever its DNS.
        assert!(vpn_free());
        assert_eq!(vpn_verdict(&[]), "free");
        assert_eq!(vpn_verdict(&["8.8.8.8".into()]), "free");
        assert_eq!(set_status("✓ Family DNS locked on\n✓ Chrome locked\n"), "\"ok\"");
        assert_eq!(set_status("✓ Family DNS locked on\n? VPN DNS not reported yet\n"), "\"unknown\"");
        assert_eq!(set_status("Thurea is not the device owner yet — nothing is enforced."), "\"degraded\"");
        assert_eq!(set_status("✓ Family DNS locked on\n📌 YouTube pinned at 21.30\n"), "\"ok\"");
        assert_eq!(set_status("📌 Twitch — ! needs repair\n"), "\"degraded\"");
        assert!(!mesh_join("nope", "Phone"));
        assert!(!mesh_start());
        assert!(mesh_join(&crypto::hex(&crypto::new_key()), "Test phone"));
        assert!(household().contains("\"joined\":true"));
        assert!(mesh_add_peers("100.64.0.7, laptop:47823"));
        assert!(std::fs::read_to_string(dir.join("mesh.json")).unwrap().contains("100.64.0.7"));
        assert_eq!(poll_events(), "[]");

        // Family: this phone starts one, then (as the test's stand-in) is made a child's device.
        let me = mesh_file(&dir).unwrap().id;
        let f: Value = serde_json::from_str(&family_json()).unwrap();
        assert_eq!(f["has_family"], false);
        assert!(ask("app", "com.snapchat.android", "Snapchat").starts_with('!'), "adults don't ask");
        assert!(family_create("Mum").starts_with('✓'));
        assert!(family_create("Mum").starts_with('!'));
        assert!(poll_events().contains("policy_updated"));
        // A parent's phone in a family: still any VPN.
        assert!(vpn_free());
        assert_eq!(vpn_verdict(&["8.8.8.8".into()]), "free");
        assert!(family_set_role(&me, "Test phone", "child", "Sam").starts_with('✓'));
        // A child's phone: VPNs must use family DNS.
        assert!(!vpn_free());
        assert_eq!(vpn_verdict(&[]), "unknown");
        assert_eq!(vpn_verdict(&["1.1.1.3".into()]), "ok");
        assert_eq!(vpn_verdict(&["8.8.8.8".into()]), "bad:8.8.8.8");
        let f: Value = serde_json::from_str(&family_json()).unwrap();
        assert_eq!(f["parent"], true);
        assert_eq!(f["role"], "child");
        assert_eq!(f["child"], "Sam");
        let plan: Value = serde_json::from_str(&android_plan(r#"["com.snapchat.android","com.whatsapp"]"#, "[]", "")).unwrap();
        assert_eq!(plan["role"], "child");
        assert_eq!(plan["suspend"][0][0], "com.snapchat.android");
        assert_eq!(plan["dns_host"], thurea_core::family::CHILD_DNS_HOST);
        let d: Value = serde_json::from_str(&family_dns(&plan.to_string())).unwrap();
        assert_eq!(d["doh_host"], "doh.cleanbrowsing.org");
        let chrome: Value = serde_json::from_str(&chrome_restrictions(&plan.to_string(), true)).unwrap();
        assert_eq!(chrome["DnsOverHttpsMode"], "secure");
        assert!(chrome["URLBlocklist"].as_array().unwrap().iter().any(|s| s == "pornhub.com"));

        // The child asks; the request goes out with heartbeats; a parent's inbox gets it.
        assert!(ask("app", "com.snapchat.android", "Snapchat").starts_with('✓'));
        assert!(ask("app", "com.snapchat.android", "Snapchat").contains("Already"));
        assert!(ask("site", "not a site", "").starts_with('!'));
        let mut host = AndroidHost(shared().clone());
        let out = host.outgoing();
        assert_eq!(out.len(), 1);
        let Body::Request(r) = &out[0] else { panic!() };
        host.on_event(&Event::Request { request: r.clone() });
        let f: Value = serde_json::from_str(&family_json()).unwrap();
        assert_eq!(f["inbox"].as_array().unwrap().len(), 1);
        // Approved for 30 minutes: no longer suspended, no longer asked, inbox empty.
        assert!(family_answer(&r.id, true, 30).starts_with('✓'));
        let plan: Value = serde_json::from_str(&android_plan(r#"["com.snapchat.android"]"#, "[]", "")).unwrap();
        assert!(plan["suspend"].as_array().unwrap().is_empty());
        assert!(plan["recheck_at"].as_u64().is_some());
        assert!(host.outgoing().is_empty());
        let f: Value = serde_json::from_str(&family_json()).unwrap();
        assert!(f["inbox"].as_array().unwrap().is_empty());
        // Messaging switched off for Sam.
        assert!(family_category("Sam", "messaging", false).starts_with('✓'));
        let plan: Value = serde_json::from_str(&android_plan(r#"["com.whatsapp"]"#, "[]", "")).unwrap();
        assert_eq!(plan["suspend"][0][0], "com.whatsapp");
        assert_eq!(plan["block_debugging"], true);
        assert!(family_flag("Sam", "block_debugging", false).starts_with('✓'));
        assert!(family_flag("Sam", "nope", false).starts_with('!'));
        let plan: Value = serde_json::from_str(&android_plan("[]", "[]", "")).unwrap();
        assert_eq!(plan["block_debugging"], false);
        // Screen time: a daily hour; 61 minutes used closes WhatsApp; a parent's code reopens it.
        assert!(family_category("Sam", "messaging", true).starts_with('✓'));
        assert!(family_screen("Sam", "daily", "60", "").starts_with('✓'));
        assert!(family_screen("Sam", "bedtime", "nonsense", "").starts_with('!'));
        let clock = r#"{"day":"2026-11-25","minute":600,"used":{"com.whatsapp":61},"labels":{"com.whatsapp":"WhatsApp"}}"#;
        let plan: Value = serde_json::from_str(&android_plan(r#"["com.whatsapp"]"#, r#"["com.whatsapp"]"#, clock)).unwrap();
        assert_eq!(plan["suspend"][0][1]["why"], "daily_limit");
        assert_eq!(plan["suspend"][0][1]["reason"], "Time's up for today");
        assert_eq!(plan["screen_line"], "Time's up for today (1 h 01 min)");
        assert_eq!(plan["screen"]["left"], 0);
        let code = family_code("Sam", 30, "2026-11-25");
        assert_eq!(code.len(), 7);
        assert!(use_code(&code, "2026-11-25").contains("30 more"));
        assert!(use_code(&code, "2026-11-25").contains("already used"));
        for _ in 0..5 { use_code("000000", "2026-11-25"); }
        assert!(use_code(&code, "2026-11-25").contains("Too many"));
        let plan: Value = serde_json::from_str(&android_plan(r#"["com.whatsapp"]"#, r#"["com.whatsapp"]"#, clock)).unwrap();
        assert!(plan["suspend"].as_array().unwrap().is_empty());
        // Usage goes to the parents with the heartbeat.
        let out = host.outgoing();
        assert!(out.iter().any(|b| matches!(b, Body::Usage(u) if u.used == 61 && u.top[0].1 == "WhatsApp")));
        assert!(family_screen("Sam", "lock", "", "").starts_with('✓'));
        let plan: Value = serde_json::from_str(&android_plan("[]", "[]", clock)).unwrap();
        assert_eq!(plan["lock_seq"], 1);
        assert!(family_screen("Sam", "daily", "0", "").starts_with('✓'));
        // Relay set by the parent travels with the policy.
        assert!(family_relay("relay.example.org:47830").starts_with('✓'));
        let f: Value = serde_json::from_str(&family_json()).unwrap();
        assert_eq!(f["relay"], "relay.example.org:47830");
        assert!(family_relay("").starts_with('✓'));
        assert!(family_join("Dad").contains("already"));
        // The saved policy is parent-signed and a fresh device accepts it.
        let saved = Policy::load(&dir.join("policy.json")).unwrap();
        assert!(Policy::default().accepts(&saved).is_ok());

        // A child's phone stays a child's, whatever happens to its files.
        let role = || {
            let p: Value = serde_json::from_str(&android_plan(r#"["com.instagram.android"]"#, "[]", "")).unwrap();
            (p["role"].as_str().unwrap().to_string(), p["hold"].as_bool().unwrap(), p["suspend"].as_array().unwrap().len())
        };
        let child = |hold| ("child".to_string(), hold, 1);
        assert_eq!(role(), child(false));
        for damaged in [&["mesh.json"][..], &["policy.json"], &["mesh.json", "policy.json"]] {
            for f in damaged { std::fs::write(dir.join(f), "{\"half").unwrap(); }
            init(dir.clone());
            assert_eq!(role(), child(false), "{damaged:?}: the copies are used");
            assert!(mesh_file(&dir).is_some_and(|f| f.id == me));
        }
        // Even with the copies gone: the strictest rules, and nothing already closed is opened.
        let gone = || for f in ["mesh.json", "mesh.bak", "policy.json", "policy.bak"] { let _ = std::fs::remove_file(dir.join(f)); };
        gone();
        init(dir.clone());
        assert_eq!(role(), child(true));
        assert!(!vpn_free());
        assert!(family_create("Sam").starts_with('!'), "a child can't start a family of its own to get out");
        init(dir.clone());
        assert_eq!(role(), child(true), "and after a restart");
        // Paired again: the same device to the family. Only its own parents' rules are taken.
        assert!(mesh_join(&crypto::hex(&crypto::new_key()), "Test phone"));
        assert_eq!(mesh_file(&dir).unwrap().id, me);
        let mut stranger = Policy::default();
        stranger.add_parent("Mallory", &crypto::new_parent_key().0, None).unwrap();
        assert!(lock().policy.accepts(&stranger).is_err());
        assert!(lock().policy.accepts(&saved).is_ok());
        host.adopt_policy(saved.clone());
        assert_eq!(role(), child(false));
        // A parent makes it an adult's: it is one, also when the rules are lost afterwards.
        assert!(family_set_role(&me, "Test phone", "adult", "").starts_with('✓'));
        assert_eq!(role().0, "adult");
        gone();
        init(dir.clone());
        assert_eq!(role().0, "adult");
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn verse() {
        let v: Value = serde_json::from_str(&verse_today(0)).unwrap();
        let day = (thurea_core::now() as i64).div_euclid(86_400);
        assert_eq!(v["ref"], thurea_core::verses::for_day(day).reference);
        assert_eq!(v["translation"], "NIV");
        assert!(!v["notice"].as_str().unwrap().is_empty());
        // A phone a day ahead of UTC gets tomorrow's verse.
        let ahead: Value = serde_json::from_str(&verse_today(86_400)).unwrap();
        assert_eq!(ahead["ref"], thurea_core::verses::for_day(day + 1).reference);
    }
}

// ── Patching on the phone (twitch.rs) ──

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_patchesRelease<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, body: JString<'l>) -> jstring {
    let b = jstr(&mut env, &body);
    let r = twitch::patches_release(&b).to_string();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_managerRelease<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, body: JString<'l>) -> jstring {
    let b = jstr(&mut env, &body);
    let r = twitch::manager_release(&b).to_string();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_revancedSigned<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, file: JString<'l>, sig: JString<'l>, keys: JString<'l>) -> jstring {
    let (f, s, k) = (jstr(&mut env, &file), jstr(&mut env, &sig), jstr(&mut env, &keys));
    let r = twitch::verify_revanced(&f, &s, &k).err().unwrap_or_default();
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_genuineTwitch<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, certs: JString<'l>) -> jboolean {
    let c = jstr(&mut env, &certs);
    jbool(twitch::genuine_twitch(&c))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_genuineManager<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, certs: JString<'l>) -> jboolean {
    let c = jstr(&mut env, &certs);
    jbool(twitch::genuine_manager(&c))
}

#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_twitchPlan<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, have: JString<'l>, tag: JString<'l>, compatible: JString<'l>) -> jstring {
    let (h, t, c) = (jstr(&mut env, &have), jstr(&mut env, &tag), jstr(&mut env, &compatible));
    let r = twitch::plan(&h, &t, &c).to_string();
    out(&mut env, r)
}

/// APKMirror steps (twitch.rs): `step` is "release" (a = version), "variant" (a = page, b = version),
/// "key" (a = page, b = variant address) or "file" (a = page). Returns the next address, or "".
#[no_mangle]
pub extern "system" fn Java_com_thurea_guard_Native_apkmirror<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, step: JString<'l>, a: JString<'l>, b: JString<'l>) -> jstring {
    let (s, x, y) = (jstr(&mut env, &step), jstr(&mut env, &a), jstr(&mut env, &b));
    let r = match s.as_str() {
        "release" => twitch::apkmirror_release(&x),
        "variant" => twitch::apkmirror_variant(&x, &y),
        "key" => twitch::apkmirror_key_page(&x, &y),
        "file" => twitch::apkmirror_file(&x),
        _ => String::new(),
    };
    out(&mut env, r)
}

