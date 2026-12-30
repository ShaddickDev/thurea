//! `thurea run`: re-applies the policy every minute and keeps this computer in the
//! household mesh. Writes `state.json` so `thurea status` works without admin rights.

use crate::config::{self, Config};
use crate::platform;
use serde::Serialize;
use thurea_core::family::Request;
use thurea_core::mesh::{Body, Event, Mesh};
use thurea_core::net::{self, Host, NodeConfig};
use thurea_core::policy::write_atomic;
use thurea_core::{Policy, Report, State};
use std::sync::atomic::AtomicBool;
use std::time::{Duration, Instant, SystemTime};

const REAPPLY_EVERY: Duration = Duration::from_secs(60);

#[derive(Serialize, Clone)]
struct PeerState {
    id: String,
    accounts: Vec<String>,
    name: String,
    platform: String,
    state: State,
    last_seen: u64,
    policy_version: u64,
    /// The Thurea version it runs (empty from devices older than 1.1.5).
    #[serde(skip_serializing_if = "String::is_empty")]
    app_version: String,
    problems: Vec<String>,
}

#[derive(Serialize)]
struct StateFile<'a> {
    updated: u64,
    id: &'a str,
    name: &'a str,
    platform: &'a str,
    policy_version: u64,
    app_version: &'a str,
    report: &'a Report,
    household: String,
    peers: Vec<PeerState>,
    recent: &'a [(u64, String)],
}

struct Desktop {
    cfg: Config,
    policy: Policy,
    policy_mtime: Option<SystemTime>,
    report: Report,
    applied_at: Option<Instant>,
    recent: Vec<(u64, String)>,
    peers: Vec<PeerState>,
    household: String,
    /// Only the household mesh: the package's own scripts enforce (Linux / Windows packages).
    mesh_only: bool,
    /// This computer asking to become a parent's (from `thurea family join`).
    asks: Vec<Request>,
    /// Children's accounts on this computer: when last looked at, reports for the parents,
    /// problems (an administrator account can't be held).
    accounts_at: Option<Instant>,
    usage_out: Vec<thurea_core::screen::UsageReport>,
    account_problems: Vec<String>,
    /// The buddy side (opt-in): alerts to the adults' buddies, and people this computer looks out for.
    buddies: Option<crate::buddies::Buddies>,
}

/// The largest file taken from the submit folder.
const SUBMISSION_MAX: u64 = 4 << 20;

/// Reads a file from the submit folder. Anyone on this computer can put things there, so only a
/// plain file is read: a pipe would block the service forever, and a link to a device or a huge
/// file would fill its memory.
fn read_submission(path: &std::path::Path) -> Option<String> {
    use std::io::Read;
    if !std::fs::symlink_metadata(path).ok()?.is_file() {
        return None;
    }
    let mut open = std::fs::OpenOptions::new();
    open.read(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        open.custom_flags(0o4000); // O_NONBLOCK: swapped for a pipe since the look above
    }
    let f = open.open(path).ok()?;
    let m = f.metadata().ok()?;
    if !m.is_file() || m.len() > SUBMISSION_MAX {
        return None;
    }
    let mut text = String::new();
    f.take(SUBMISSION_MAX).read_to_string(&mut text).ok()?;
    Some(text)
}

impl Desktop {
    /// Takes what was dropped in the submit folder: a newer parent-signed policy, or a
    /// "make this computer a parent's" request. Returns true if the policy changed.
    fn take_submissions(&mut self) -> bool {
        let Ok(dir) = std::fs::read_dir(config::submit_dir()) else { return false };
        let mut changed = false;
        for f in dir.flatten() {
            let path = f.path();
            let name = f.file_name().to_string_lossy().into_owned();
            if name.starts_with('.') {
                // Still being written (`write_submission` renames it when it's whole), or left
                // behind by something that stopped halfway.
                let old = f.metadata().and_then(|m| m.modified()).ok().and_then(|t| t.elapsed().ok()).is_some_and(|a| a > Duration::from_secs(600));
                if old {
                    let _ = std::fs::remove_file(&path);
                }
                continue;
            }
            let text = read_submission(&path);
            let _ = std::fs::remove_file(&path);
            let Some(text) = text else {
                eprintln!("thurea: ignored {name}: not a plain file of a sensible size");
                continue;
            };
            if name.ends_with(".policy.json") {
                if let Ok(p) = Policy::from_json(&text) {
                    if thurea_core::mesh::newer(&p, &self.policy) && self.policy.accepts(&p).is_ok() {
                        self.adopt_policy(p);
                        changed = true;
                    } else {
                        eprintln!("thurea: ignored {name}: not newer, or not signed by a parent");
                    }
                }
            } else if name.ends_with(".lockout.json") || name.ends_with(".watch.json") || name.ends_with(".unwatch.json") {
                let v: serde_json::Value = serde_json::from_str(&text).unwrap_or_default();
                if let Some(b) = &self.buddies {
                    if name.ends_with(".lockout.json") {
                        let minutes = v["minutes"].as_u64().unwrap_or(5) as u32;
                        b.lockout(&self.cfg, &self.policy, v["user"].as_str().unwrap_or(""), minutes);
                    } else if name.ends_with(".unwatch.json") {
                        b.unwatch(v["id"].as_str().unwrap_or(""));
                    } else if let Err(e) = b.watch(v["code"].as_str().unwrap_or("")) {
                        eprintln!("thurea: buddy invite: {e}");
                    }
                }
            } else if name.ends_with(".ask.json") {
                if let Ok(r) = serde_json::from_str::<Request>(&text) {
                    if r.device == self.cfg.id && !self.asks.iter().any(|a| a.item == r.item && a.child == r.child) {
                        // A parent who uses this same computer sees it here too.
                        crate::family::received(&r, &self.policy);
                        self.asks.push(r);
                        let _ = write_atomic(&config::state_dir().join("asks.json"), serde_json::to_string(&self.asks).unwrap().as_bytes());
                    }
                }
            }
        }
        changed
    }

    /// The report for the household: enforce (agent mode) or read the package's checks.
    fn mesh_only_report() -> Report {
        let v = platform::desktop_status();
        let mut r = Report::default();
        match v["state"].as_str() {
            Some("ok") => r.push(thurea_core::Check::ok("desktop", "This computer is protected")),
            Some("unknown") => r.push(thurea_core::Check::unknown("desktop", v["line"].as_str().unwrap_or("Not reporting"))),
            _ => {
                let failing: Vec<String> = v["checks"].as_object().map(|m| m.iter().filter(|(_, ok)| ok.as_bool() == Some(false)).map(|(k, _)| k.clone()).collect()).unwrap_or_default();
                let line = v["line"].as_str().unwrap_or("Not fully protected").to_string();
                r.push(thurea_core::Check::degraded("desktop", &if failing.is_empty() { line } else { format!("{line} ({})", failing.join(", ")) }));
            }
        }
        r
    }
    /// Picks up `thurea block`/`unblock` made while running.
    fn reload_policy_if_changed(&mut self) {
        let m = std::fs::metadata(config::policy_path()).and_then(|m| m.modified()).ok();
        if m != self.policy_mtime {
            self.policy_mtime = m;
            let old = std::mem::replace(&mut self.policy, config::load_policy());
            if let Some(b) = &self.buddies {
                b.policy_changed(&self.cfg, &old, &self.policy);
            }
            self.applied_at = None;
        }
    }

    fn write_state(&self) {
        let s = StateFile {
            updated: thurea_core::now(),
            id: &self.cfg.id,
            name: &self.cfg.name,
            platform: platform::PLATFORM,
            policy_version: self.policy.version,
            app_version: env!("CARGO_PKG_VERSION"),
            report: &self.report,
            household: self.household.clone(),
            peers: self.peers.clone(),
            recent: &self.recent,
        };
        let _ = std::fs::create_dir_all(config::state_dir());
        let _ = platform::write_if_changed(&config::state_path(), serde_json::to_string_pretty(&s).unwrap().as_bytes());
        let _ = platform::write_if_changed(&config::public_policy_path(), self.policy.to_json().as_bytes());
        // Answered requests leave the parents' inbox.
        let inbox = crate::family::inbox();
        let open: Vec<&Request> = inbox.iter().filter(|r| !self.policy.family.decided(r)).collect();
        if open.len() != inbox.len() {
            crate::family::save_inbox_refs(&open);
        }
    }
}

impl Host for Desktop {
    fn local_report(&mut self) -> Report {
        self.reload_policy_if_changed();
        if self.applied_at.map_or(true, |t| t.elapsed() >= REAPPLY_EVERY) {
            let before = self.report.overall();
            self.report = if self.mesh_only { Self::mesh_only_report() } else { platform::apply(&self.policy) };
            for (i, p) in self.account_problems.iter().enumerate() {
                self.report.push(thurea_core::Check::degraded(&format!("child-account{i}"), p));
            }
            self.applied_at = Some(Instant::now());
            if let Some(b) = &mut self.buddies {
                b.report(&self.report);
            }
            let now = self.report.overall();
            if now != State::Ok && before == State::Ok {
                let what: Vec<String> = self.report.problems().map(|c| c.detail.clone()).collect();
                platform::notify(&format!("This computer is not fully protected: {}", what.join("; ")), true);
            }
            self.write_state();
        }
        self.report.clone()
    }

    fn policy(&self) -> Policy {
        self.policy.clone()
    }

    fn adopt_policy(&mut self, p: Policy) {
        if !thurea_core::mesh::newer(&p, &self.policy) {
            return;
        }
        if let Err(e) = p.save(&config::policy_path()) {
            eprintln!("thurea: can't save the new policy: {e}");
        }
        self.policy_mtime = std::fs::metadata(config::policy_path()).and_then(|m| m.modified()).ok();
        if let Some(b) = &self.buddies {
            b.policy_changed(&self.cfg, &self.policy, &p);
        }
        self.policy = p;
        self.applied_at = None; // enforce right away
    }

    fn on_event(&mut self, e: &Event) {
        if let Event::Usage { report } = e {
            crate::family::save_usage(report);
            return;
        }
        if let Event::NewerThurea { name, version } = e {
            // Another device already has a newer release: don't wait for the next update check.
            let t = format!("{name} runs Thurea {version}: checking for an update now");
            eprintln!("thurea: {t}");
            if let Err(err) = platform::update_now() {
                eprintln!("thurea: couldn't start the update check: {err}");
            }
            self.recent.push((thurea_core::now(), t));
            return;
        }
        if let Event::Request { request } = e {
            // A child asks: only a parent's computer keeps it (and says so).
            if crate::family::received(request, &self.policy) {
                platform::notify(&format!("{} — answer with: thurea family", e.alert_text().unwrap_or_default()), false);
            }
            return;
        }
        if let Some(t) = e.alert_text() {
            if e.is_warning() || matches!(e, Event::PeerJoined { .. } | Event::AdoptPolicy { .. }) {
                platform::notify(&t, e.is_warning());
            } else {
                eprintln!("thurea: {t}");
            }
            self.recent.push((thurea_core::now(), t));
            let n = self.recent.len();
            if n > 50 {
                self.recent.drain(..n - 50);
            }
        }
    }

    fn outgoing(&mut self) -> Vec<Body> {
        let f = &self.policy.family;
        self.asks.retain(|r| !f.decided(r));
        let mut out: Vec<Body> = self.asks.iter().cloned().map(Body::Request).collect();
        out.extend(self.usage_out.drain(..).map(Body::Usage));
        out
    }

    fn tick(&mut self) -> bool {
        let changed = self.take_submissions();
        // Children's accounts: once a minute.
        if self.accounts_at.map_or(true, |t| t.elapsed() >= Duration::from_secs(60)) {
            self.accounts_at = Some(Instant::now());
            let (reports, done, problems) = crate::accounts::tick(&self.cfg.id, &self.policy, true);
            for d in done {
                eprintln!("thurea: {d}");
            }
            if problems != self.account_problems {
                self.account_problems = problems;
                self.applied_at = None;
            }
            self.usage_out = reports;
            for r in &self.usage_out {
                crate::family::save_usage(r); // a parent on this same computer sees it too
            }
        }
        changed
    }

    fn on_peers(&mut self, mesh: &Mesh) {
        self.peers = mesh
            .peers()
            .map(|p| PeerState {
                id: p.id.clone(),
                accounts: p.heartbeat.as_ref().map(|h| h.accounts.clone()).unwrap_or_default(),
                name: p.name(),
                platform: p.heartbeat.as_ref().map(|h| h.platform.clone()).unwrap_or_default(),
                state: p.state(),
                last_seen: p.last_seen,
                policy_version: p.heartbeat.as_ref().map(|h| h.policy_version).unwrap_or(0),
                app_version: p.heartbeat.as_ref().map(|h| h.app_version.clone()).unwrap_or_default(),
                problems: p.heartbeat.as_ref().map(|h| h.problems.iter().map(|c| c.detail.clone()).collect()).unwrap_or_default(),
            })
            .collect();
        self.household = net::household_line(mesh, self.report.overall());
        self.write_state();
    }
}

/// The service. `mesh_only`: don't enforce (the package's scripts do), just keep this computer
/// in the household and take parents' changes.
pub fn run(mesh_only: bool) -> Result<(), String> {
    let cfg = Config::load()?;
    crate::platform::open_submit_dir(&config::submit_dir())?;
    let mut node = NodeConfig::new(cfg.id.clone(), cfg.name.clone(), platform::PLATFORM, cfg.key_bytes()?);
    node.port = cfg.port;
    node.peers = cfg.peers.clone();
    node.broadcast = cfg.lan_broadcast;
    node.relay = cfg.relay.clone();
    node.accounts = platform::accounts();
    let mut host = Desktop {
        cfg,
        policy: Policy::default(),
        policy_mtime: None,
        report: Report::default(),
        applied_at: None,
        recent: Vec::new(),
        peers: Vec::new(),
        household: "1 of 1 devices".into(),
        mesh_only,
        asks: std::fs::read_to_string(config::state_dir().join("asks.json")).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default(),
        accounts_at: None,
        usage_out: Vec::new(),
        account_problems: Vec::new(),
        buddies: None,
    };
    host.reload_policy_if_changed();
    host.buddies = Some(crate::buddies::Buddies::start(&host.cfg, &host.policy));
    eprintln!("thurea: running as {} (policy v{}), mesh on UDP {}", host.cfg.name, host.policy.version, node.port);
    let stop = AtomicBool::new(false);
    // Keep trying if the port is briefly taken (e.g. an old copy still shutting down).
    loop {
        match net::run(&node, &mut host, &stop) {
            Ok(()) => return Ok(()),
            Err(e) => {
                eprintln!("thurea: mesh socket: {e}; retrying in 10 s");
                // Keep enforcing even without the mesh: children's screen time included.
                host.tick();
                host.local_report();
                std::thread::sleep(Duration::from_secs(10));
            }
        }
    }
}

/// `thurea watch`: joins the mesh as an observer — enforces nothing, needs no admin
/// rights, prints what the household's devices report. For a guardian's own computer.
struct Observer {
    policy: Policy,
}

impl Host for Observer {
    fn local_report(&mut self) -> Report {
        let mut r = Report::default();
        r.push(thurea_core::Check::unknown("observer", "Observer only (enforces nothing)"));
        r
    }
    fn policy(&self) -> Policy {
        self.policy.clone()
    }
    fn adopt_policy(&mut self, p: Policy) {
        if thurea_core::mesh::newer(&p, &self.policy) {
            println!("policy: now version {}", p.version);
            if config::policy_path().parent().is_some_and(|d| d.exists()) {
                let _ = p.save(&config::policy_path());
            }
            self.policy = p;
        }
    }
    fn on_event(&mut self, e: &Event) {
        match e.alert_text() {
            Some(t) => println!("{}{t}", if e.is_warning() { "WARNING: " } else { "" }),
            None => println!("mesh: {}", serde_json::to_string(e).unwrap_or_default()),
        }
    }
    fn on_peers(&mut self, mesh: &Mesh) {
        for p in mesh.peers() {
            let probs: Vec<String> = p.heartbeat.iter().flat_map(|h| h.problems.iter().map(|c| c.detail.clone())).collect();
            let (plat, ver, app) = p.heartbeat.as_ref().map(|h| (h.platform.as_str(), h.policy_version, h.app_version.as_str())).unwrap_or(("?", 0, ""));
            let app = if app.is_empty() { String::new() } else { format!(", Thurea {app}") };
            println!("  {} {} [{plat}, policy v{ver}{app}] {}", p.state().mark(), p.name(), probs.join("; "));
        }
    }
}

pub fn watch() -> Result<(), String> {
    let cfg = Config::load()?;
    let mut node = NodeConfig::new(cfg.id.clone(), format!("{} (observer)", cfg.name), platform::PLATFORM, cfg.key_bytes()?);
    node.port = cfg.port;
    node.peers = cfg.peers.clone();
    node.broadcast = cfg.lan_broadcast;
    node.relay = cfg.relay.clone();
    let mut host = Observer { policy: config::load_policy() };
    println!("Watching the household on UDP {} (policy v{}). Ctrl+C to stop.", node.port, host.policy.version);
    net::run(&node, &mut host, &AtomicBool::new(false)).map_err(|e| e.to_string())
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;

    #[test]
    fn only_plain_files_are_taken_from_the_submit_folder() {
        let d = std::env::temp_dir().join(format!("thurea-submit-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        std::fs::write(d.join("a.json"), "{}").unwrap();
        assert_eq!(read_submission(&d.join("a.json")).as_deref(), Some("{}"));
        std::os::unix::fs::symlink("/dev/zero", d.join("link.json")).unwrap();
        assert!(read_submission(&d.join("link.json")).is_none());
        assert!(std::process::Command::new("mkfifo").arg(d.join("pipe.json")).status().unwrap().success());
        assert!(read_submission(&d.join("pipe.json")).is_none(), "a pipe doesn't block the service");
        std::fs::File::create(d.join("big.json")).unwrap().set_len(SUBMISSION_MAX + 1).unwrap();
        assert!(read_submission(&d.join("big.json")).is_none());
        std::fs::remove_dir_all(&d).unwrap();
    }
}
