//! The browser extension's view of Thurea, asked through `thurea family-host` (the extension's
//! native messaging helper): the same protection status, verse of the day and settings as the
//! tray apps, and the tray apps' actions (set up a phone, family, re-apply). Actions go to this
//! computer's own tray, so there is one phone setup and one family center everywhere:
//! the Omarchy bar plugin, thurea-tray's page (opened in a tab of the browser that asked),
//! or the Windows tray.
//!
//! Requests (JSON): {"type":"home"} · {"type":"prefs","key":"verses"|"animation","on":bool} ·
//! {"type":"prefs","key":"theme"|"accent","value":…} ·
//! {"type":"open","what":"main"|"phone"|"reset"|"family"|"reapply"|"downloads"}.
use serde_json::{json, Value};
use std::path::PathBuf;
use std::process::{Command, Stdio};

pub fn reply(msg: &Value) -> Value {
    match msg["type"].as_str() {
        Some("home") => home(),
        Some("prefs") => {
            let key = msg["key"].as_str().unwrap_or("");
            // Theme and accent: the extension's Appearance setting is the tray's and the window's.
            if crate::prefs::is_choice(key) {
                return match crate::prefs::choose(key, msg["value"].as_str().unwrap_or("")) {
                    Ok(()) => json!({ "ok": true }),
                    Err(e) => json!({ "ok": false, "error": e }),
                };
            }
            if !matches!(key, "verses" | "animation") {
                return json!({ "ok": false, "error": "unknown setting" });
            }
            match crate::prefs::set(key, msg["on"].as_bool().unwrap_or(true)) {
                Ok(()) => json!({ "ok": true }),
                Err(e) => json!({ "ok": false, "error": e }),
            }
        }
        Some("open") => open(msg["what"].as_str().unwrap_or("main")),
        _ => json!({ "ok": false, "error": "unknown request" }),
    }
}

fn home() -> Value {
    let v = thurea_core::verses::today(crate::prefs::utc_offset());
    let (abbr, notice) = thurea_core::verses::translation();
    json!({
        "status": crate::platform::desktop_status(),
        "verse": { "ref": v.reference, "text": v.text, "translation": abbr, "notice": notice },
        "prefs": Value::Object(crate::prefs::load()),
        "tray": tray_kind(),
    })
}

/// Omarchy 4 and later, where omarchy-shell draws the bar and Omurea (Thurea's shell plugin) is
/// the tray. Omarchy 3 (Waybar) also sets OMARCHY_PATH but has no shell: thurea-tray serves it.
pub(crate) fn on_omarchy() -> bool {
    if cfg!(windows) {
        return false;
    }
    let shell = |base: PathBuf| base.join("shell/shell.qml").is_file();
    std::env::var_os("OMARCHY_PATH").is_some_and(|p| shell(PathBuf::from(p)))
        || shell(PathBuf::from("/usr/share/omarchy"))
        || std::env::var_os("HOME").is_some_and(|h| shell(PathBuf::from(h).join(".local/share/omarchy")))
}

fn tray_kind() -> &'static str {
    if cfg!(windows) {
        "windows"
    } else if on_omarchy() {
        "omarchy"
    } else {
        "tray"
    }
}

fn ok() -> Value {
    json!({ "ok": true })
}

fn fail(e: impl Into<String>) -> Value {
    json!({ "ok": false, "error": e.into() })
}

fn me() -> PathBuf {
    std::env::current_exe().unwrap_or_else(|_| PathBuf::from("thurea"))
}

/// Starts a program that outlives this helper (the browser ends the helper once it has replied).
pub(crate) fn spawn(program: impl AsRef<std::ffi::OsStr>, args: &[&str]) -> std::io::Result<()> {
    let mut c = Command::new(program);
    c.args(args).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        c.process_group(0);
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const DETACHED: u32 = 0x0000_0008; // DETACHED_PROCESS
        const NEW_GROUP: u32 = 0x0000_0200; // CREATE_NEW_PROCESS_GROUP
        const BREAKAWAY: u32 = 0x0100_0000; // CREATE_BREAKAWAY_FROM_JOB
        // Out of the browser's job if it allows that; else inside it.
        if c.creation_flags(DETACHED | NEW_GROUP | BREAKAWAY).spawn().is_ok() {
            return Ok(());
        }
        c.creation_flags(DETACHED | NEW_GROUP);
    }
    c.spawn().map(|_| ())
}

fn open(what: &str) -> Value {
    match what {
        "family" => match spawn(me(), &["control-center"]) {
            Ok(()) => ok(),
            Err(e) => fail(format!("Couldn't open the family center: {e}")),
        },
        "reapply" => reapply(),
        "downloads" => match spawn(me(), &["control-center", "--page", "downloads"]) {
            Ok(()) => ok(),
            Err(e) => fail(format!("Couldn't open Thurea's downloads: {e}")),
        },
        _ => open_tray(what),
    }
}

#[cfg(windows)]
fn open_tray(what: &str) -> Value {
    let tray = me().with_file_name("ThureaTray.exe");
    // A running tray takes the request and this copy exits at once.
    let args: &[&str] = if matches!(what, "phone" | "reset") { &["--keep-phone"] } else { &[] };
    match spawn(&tray, args) {
        Ok(()) => ok(),
        Err(e) => fail(format!("Couldn't open Thurea: {e}")),
    }
}

/// Linux: everything is in the one Thurea window (`thurea control-center`), on Omarchy too.
#[cfg(not(windows))]
fn open_tray(what: &str) -> Value {
    let page = match what {
        "phone" => "phone",
        "reset" => "newphone",
        _ => "",
    };
    let args: Vec<&str> = if page.is_empty() { vec!["control-center"] } else { vec!["control-center", "--page", page] };
    match spawn(me(), &args) {
        Ok(()) => ok(),
        Err(e) => fail(format!("Couldn't open Thurea: {e}")),
    }
}

fn reapply() -> Value {
    #[cfg(windows)]
    let r = spawn(
        "powershell.exe",
        &["-NoProfile", "-WindowStyle", "Hidden", "-Command", "Start-Process schtasks.exe -ArgumentList '/run','/tn','\\Thurea\\Thurea' -Verb RunAs -WindowStyle Hidden"],
    );
    #[cfg(not(windows))]
    let r = spawn("pkexec", &["systemctl", "start", "thurea.service"]);
    match r {
        Ok(()) => json!({ "ok": true, "message": "Re-applying: confirm as administrator if asked. Thurea also re-applies by itself every 5 minutes." }),
        Err(e) => fail(format!("Couldn't re-apply: {e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn refuses_unknown_requests_and_settings() {
        assert_eq!(reply(&json!({ "type": "nope" }))["ok"], false);
        assert_eq!(reply(&json!({ "type": "prefs", "key": "anything", "on": true }))["ok"], false);
        assert_eq!(reply(&json!({ "type": "prefs", "key": "theme", "value": "neon" }))["ok"], false);
    }

    #[test]
    fn home_has_what_the_trays_show() {
        let h = reply(&json!({ "type": "home" }));
        assert!(h["verse"]["text"].as_str().is_some_and(|t| !t.is_empty()));
        assert!(h["prefs"].is_object());
        assert!(["windows", "omarchy", "tray"].contains(&h["tray"].as_str().unwrap()));
    }
}
