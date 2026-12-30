//! Windows. Thurea.ps1 (windows/thurea) enforces the rules; this module asks it to and reads its
//! report, and provides what the household mesh and children's accounts need from Windows.

use super::run;
use thurea_core::{Check, Policy, Report};
use std::path::{Path, PathBuf};

pub const PLATFORM: &str = "windows";

fn system_root() -> PathBuf {
    std::env::var_os("SystemRoot").map(PathBuf::from).unwrap_or_else(|| r"C:\Windows".into())
}
fn install_dir() -> PathBuf {
    std::env::var_os("ProgramFiles").map(PathBuf::from).unwrap_or_else(|| r"C:\Program Files".into()).join("Thurea")
}

pub fn is_admin() -> bool {
    run("net", &["session"]).is_ok()
}

/// Only SYSTEM and Administrators may read the household key.
pub fn lock_down_private_dir(dir: &Path) -> Result<(), String> {
    let d = dir.to_string_lossy();
    run("icacls", &[&d, "/inheritance:r", "/grant:r", "*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F"]).map(|_| ())
}
pub fn lock_down_private_file(_f: &Path) -> Result<(), String> {
    Ok(()) // inherits the locked-down directory's ACL
}

fn powershell(script: &str) -> Result<String, String> {
    run("powershell.exe", &["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script])
}

// ── Enforcement: Thurea.ps1 is the only enforcer on Windows ──
//
// Thurea for Windows is enforced by Thurea.ps1 (its "\Thurea\Thurea" task, every 5 minutes and at
// startup). It never changes DNS. thurea.exe used to have its own enforcement here too, with a
// different idea of the rules (the full hosts file, which stalls Windows' DNS Client for minutes;
// no DNS fallback; its own startup task), and the two would undo each other. Now thurea.exe only
// asks Thurea.ps1 and reads what it reports, so there is exactly one set of rules on the PC.

/// Thurea.ps1 as installed, or (before installing) the one shipped next to thurea.exe.
fn enforcer() -> Option<PathBuf> {
    let installed = install_dir().join("Thurea.ps1");
    if installed.is_file() {
        return Some(installed);
    }
    let me = std::env::current_exe().ok()?;
    let beside = me.parent()?.join("Thurea.ps1");
    beside.is_file().then_some(beside)
}

fn run_enforcer(arg: &str) -> Result<String, String> {
    let ps1 = enforcer().ok_or("Thurea.ps1 isn't installed: run Thurea\\Install Thurea.cmd from thurea-windows.zip")?;
    let ps = system_root().join(r"System32\WindowsPowerShell\v1.0\powershell.exe");
    run(&ps.to_string_lossy(), &["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", &ps1.to_string_lossy(), arg])
}

/// Readable names for Thurea.ps1's checks (status.json).
fn check_label(id: &str) -> &str {
    match id {
        "hosts" => "hosts file block list",
        "browsers" => "browser policies",
        "firefox" => "Firefox policies",
        "managed" => "browsers accept the Thurea extension",
        "extensionServer" => "extension update server",
        "extensionInstalled" => "Thurea extension installed in every browser",
        "edgeRemoved" => "Edge removed",
        "tasks" => "Thurea's tasks",
        "uninstallBlock" => "uninstall block",
        other => other,
    }
}

/// The report from Thurea.ps1's last run (status.json), one check per item.
pub fn check(_p: &Policy) -> Report {
    let v = super::desktop_status();
    let mut r = Report::default();
    match v["checks"].as_object() {
        Some(m) if v["state"] != "stale" && v["state"] != "unknown" => {
            for (id, ok) in m {
                let label = check_label(id);
                r.push(if ok.as_bool() == Some(true) { Check::ok(id, label.to_string()) } else { Check::degraded(id, format!("Not in place: {label}")) });
            }
        }
        _ => r.push(Check::unknown("service", v["line"].as_str().unwrap_or("Thurea isn't reporting").to_string())),
    }
    r
}

/// Asks Thurea.ps1 to put every rule back now, then reports.
pub fn apply(p: &Policy) -> Report {
    let mut r = Report::default();
    if let Err(e) = run_enforcer("-Apply") {
        r.push(Check::degraded("service", format!("Thurea.ps1 -Apply failed: {e}")));
    }
    let mut checked = check(p);
    checked.checks.splice(0..0, r.checks);
    checked
}

/// Installs Thurea for Windows (Thurea.ps1 -Install: files, tasks, rules).
pub fn install() -> Result<String, String> {
    run_enforcer("-Install").map(|out| format!("{}\nThurea for Windows is installed", out.trim_end()))
}

/// Thurea for Windows is meant to stay (its tasks put each other back), so thurea.exe doesn't
/// take it apart: half-removed rules would be restored within 5 minutes anyway.
pub fn uninstall() -> Result<String, String> {
    Err("Thurea for Windows can't be removed with thurea.exe. See docs/windows.md, \"Removing Thurea\".".into())
}

/// A message box on every signed-in session (msg.exe; not present on Windows Home).
pub fn notify(text: &str, _urgent: bool) {
    eprintln!("thurea: {text}");
    let _ = std::process::Command::new("msg").args(["*", "/TIME:120", &format!("Thurea: {text}")]).status();
}

/// Checks GitHub for a newer signed Thurea now (the "Thurea Update" task; as Administrator).
pub fn update_now() -> Result<String, String> {
    powershell("Start-ScheduledTask -TaskPath '\\Thurea\\' -TaskName 'Thurea Update' -ErrorAction Stop")
        .map(|_| "Checking for updates…".into())
        .map_err(|e| format!("couldn't start the update check: {e}"))
}

/// The submit folder: every user may add files (the service checks parents' signatures).
pub fn open_submit_dir(dir: &Path) -> Result<(), String> {
    std::fs::create_dir_all(dir).map_err(|e| format!("{}: {e}", dir.display()))?;
    let _ = std::process::Command::new("icacls").arg(dir).args(["/grant", "*S-1-5-32-545:(OI)(CI)(W,RD)"]).output();
    Ok(())
}

/// After joining a household: start the mesh task, if Thurea is installed.
pub fn start_mesh_service() -> String {
    match powershell("Start-ScheduledTask -TaskPath '\\Thurea\\' -TaskName 'Thurea Mesh' -ErrorAction Stop") {
        Ok(_) => "Thurea's household service is running.".into(),
        Err(_) => "Next: thurea install (runs Thurea at startup)".into(),
    }
}

// ── Children's accounts (Thurea family) ──

pub fn accounts() -> Vec<String> {
    powershell("Get-LocalUser | Where-Object Enabled | ForEach-Object { $_.Name }")
        .unwrap_or_default()
        .lines()
        .map(|l| l.trim().to_ascii_lowercase())
        .filter(|l| !l.is_empty() && !matches!(l.as_str(), "administrator" | "guest" | "defaultaccount" | "wdagutilityaccount"))
        .collect()
}

pub fn sessions() -> Vec<thurea_core::desktop::Session> {
    // `query user` exits 1 when nobody is logged in.
    let out = std::process::Command::new("query").arg("user").output().map(|o| String::from_utf8_lossy(&o.stdout).into_owned()).unwrap_or_default();
    let found = thurea_core::desktop::parse_query_user(&out);
    if found.is_empty() {
        wts::sessions() // no query.exe here (Windows Home), or nobody is signed in
    } else {
        found
    }
}

/// Sign-in sessions straight from Windows, for editions without query.exe and tsdiscon.exe.
mod wts {
    use std::ffi::c_void;
    use thurea_core::desktop::Session;

    #[repr(C)]
    struct SessionInfo {
        id: u32,
        station: *mut u16,
        state: i32,
    }
    const ACTIVE: i32 = 0; // WTSActive
    const USER_NAME: i32 = 5; // WTSUserName

    #[link(name = "wtsapi32")]
    extern "system" {
        fn WTSEnumerateSessionsW(server: *mut c_void, reserved: u32, version: u32, list: *mut *mut SessionInfo, count: *mut u32) -> i32;
        fn WTSQuerySessionInformationW(server: *mut c_void, id: u32, what: i32, buffer: *mut *mut u16, bytes: *mut u32) -> i32;
        fn WTSFreeMemory(p: *mut c_void);
        fn WTSDisconnectSession(server: *mut c_void, id: u32, wait: i32) -> i32;
    }

    fn user(id: u32) -> Option<String> {
        let (mut buffer, mut bytes) = (std::ptr::null_mut(), 0u32);
        // SAFETY: Windows allocates `buffer` (`bytes` long, UTF-16) only when it returns non-zero.
        unsafe {
            if WTSQuerySessionInformationW(std::ptr::null_mut(), id, USER_NAME, &mut buffer, &mut bytes) == 0 || buffer.is_null() {
                return None;
            }
            let text = String::from_utf16_lossy(std::slice::from_raw_parts(buffer, bytes as usize / 2));
            WTSFreeMemory(buffer.cast());
            Some(text.trim_end_matches('\0').to_string()).filter(|u| !u.is_empty())
        }
    }

    pub fn sessions() -> Vec<Session> {
        let (mut list, mut count) = (std::ptr::null_mut(), 0u32);
        // SAFETY: on success Windows allocates `count` entries at `list`, freed below.
        unsafe {
            if WTSEnumerateSessionsW(std::ptr::null_mut(), 0, 1, &mut list, &mut count) == 0 || list.is_null() {
                return Vec::new();
            }
            let all: Vec<(u32, i32)> = std::slice::from_raw_parts(list, count as usize).iter().map(|s| (s.id, s.state)).collect();
            WTSFreeMemory(list.cast());
            all.into_iter().filter_map(|(id, state)| Some(Session { id: id.to_string(), user: user(id)?.to_ascii_lowercase(), active: state == ACTIVE })).collect()
        }
    }

    pub fn disconnect(id: u32) {
        // SAFETY: plain values; a null server means this computer.
        unsafe { WTSDisconnectSession(std::ptr::null_mut(), id, 0) };
    }
}

pub fn running(user: &str) -> Vec<(String, String)> {
    run("tasklist", &["/FI", &format!("USERNAME eq {user}"), "/FO", "CSV", "/NH"])
        .unwrap_or_default()
        .lines()
        .filter_map(|l| {
            let f: Vec<&str> = l.split("\",\"").collect();
            Some((f.get(1)?.to_string(), f.first()?.trim_start_matches('"').to_string()))
        })
        .collect()
}

pub fn close(user: &str, program: &str) {
    let _ = run("taskkill", &["/F", "/FI", &format!("USERNAME eq {user}"), "/IM", program]);
}

/// Disconnecting a session shows the lock screen (the user signs in again to continue).
pub fn lock_session(id: &str) {
    if run("tsdiscon", &[id]).is_err() {
        if let Ok(id) = id.parse() {
            wts::disconnect(id);
        }
    }
}

pub fn is_admin_account(user: &str) -> bool {
    match run("net", &["localgroup", "Administrators"]) {
        Ok(out) => out.lines().any(|l| l.trim().eq_ignore_ascii_case(user)),
        // The group has another name on a Windows in another language: look it up by its number.
        Err(_) => powershell("Get-LocalGroupMember -SID S-1-5-32-544 | ForEach-Object { $_.Name }")
            .unwrap_or_default()
            .lines()
            .any(|l| l.trim().rsplit('\\').next().is_some_and(|n| n.eq_ignore_ascii_case(user))),
    }
}

/// Windows' SYSTEMTIME: always the ordinary calendar, whatever the account's region uses.
#[repr(C)]
#[derive(Default)]
struct SystemTime {
    year: u16,
    month: u16,
    day_of_week: u16,
    day: u16,
    hour: u16,
    minute: u16,
    second: u16,
    ms: u16,
}

#[link(name = "kernel32")]
extern "system" {
    fn GetLocalTime(t: *mut SystemTime);
    fn GetSystemTime(t: *mut SystemTime);
}

/// The time here, and the same moment in UTC.
fn times() -> (SystemTime, SystemTime) {
    let (mut local, mut utc) = (SystemTime::default(), SystemTime::default());
    // SAFETY: both only fill in the struct they're given.
    unsafe {
        GetLocalTime(&mut local);
        GetSystemTime(&mut utc);
    }
    (local, utc)
}

pub fn local_clock() -> Option<(String, u16)> {
    let (t, _) = times();
    Some((format!("{:04}-{:02}-{:02}", t.year, t.month, t.day), t.hour * 60 + t.minute))
}

/// Seconds east of UTC right now.
pub fn utc_offset() -> i64 {
    let (l, u) = times();
    let days = match (l.year, l.month, l.day).cmp(&(u.year, u.month, u.day)) {
        std::cmp::Ordering::Greater => 1,
        std::cmp::Ordering::Equal => 0,
        std::cmp::Ordering::Less => -1,
    };
    let minutes = |t: &SystemTime| i64::from(t.hour) * 60 + i64::from(t.minute);
    // Zones are whole quarters of an hour: rounding hides a minute that passed in between.
    let m = days * 1440 + minutes(&l) - minutes(&u);
    (m + 7).div_euclid(15) * 15 * 60
}

/// The account this runs as, from Windows (never from the environment).
pub fn current_user() -> Option<String> {
    #[link(name = "advapi32")]
    extern "system" {
        fn GetUserNameW(buffer: *mut u16, size: *mut u32) -> i32;
    }
    let mut buffer = [0u16; 257];
    let mut size = buffer.len() as u32;
    // SAFETY: Windows writes at most `size` characters and sets it to the length with the final 0.
    let ok = unsafe { GetUserNameW(buffer.as_mut_ptr(), &mut size) } != 0;
    let name = String::from_utf16_lossy(&buffer[..(size as usize).saturating_sub(1).min(buffer.len())]);
    (ok && !name.is_empty()).then_some(name)
}
