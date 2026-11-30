//! `thurea-tray`: Thurea's tray icon on Linux desktops other than Omarchy (KDE, GNOME with the
//! AppIndicator extension, Xfce, Sway with a tray, Omarchy 3's Waybar...). On Omarchy 4 Omurea, the
//! Thurea shell plugin, does this job, so the tray exits at once there.
//!
//! The icon only shows whether this computer is protected. Everything else is in the one Thurea
//! window (`thurea control-center`): clicking the icon opens it, and so does the app launcher's
//! Thurea entry. Before 1.2 the tray had its own page next to the family window; now there is one.
//!
//!   thurea-tray            run the tray (started at login by /etc/xdg/autostart)
//!   thurea-tray --force    run it on Omarchy too
//!   thurea-tray --open     run it and open the Thurea window

mod icon;

use std::process::{Command, Stdio};
use std::time::Duration;

fn thurea(args: &[&str]) -> Option<String> {
    let o = Command::new("thurea").args(args).stderr(Stdio::null()).output().ok()?;
    o.status.success().then(|| String::from_utf8_lossy(&o.stdout).trim().to_string())
}

fn thurea_json(args: &[&str]) -> serde_json::Value {
    thurea(args).and_then(|s| serde_json::from_str(&s).ok()).unwrap_or(serde_json::json!({}))
}

/// Omarchy 4 and later: omarchy-shell draws the bar, and Omurea (Thurea's shell plugin) is the
/// tray there. Omarchy 3 sets OMARCHY_PATH too, but its bar is Waybar, whose tray shows this one.
fn on_omarchy() -> bool {
    use std::path::PathBuf;
    let shell = |base: PathBuf| base.join("shell/shell.qml").is_file();
    std::env::var_os("OMARCHY_PATH").is_some_and(|p| shell(PathBuf::from(p)))
        || shell(PathBuf::from("/usr/share/omarchy"))
        || std::env::var_os("HOME").is_some_and(|h| shell(PathBuf::from(h).join(".local/share/omarchy")))
}

/// The Thurea window, on a page ("" home, "phone", "family", "downloads", "settings").
fn open_thurea(page: &str) {
    let mut c = Command::new("thurea");
    c.arg("control-center");
    if !page.is_empty() {
        c.args(["--page", page]);
    }
    let _ = c.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).spawn();
}

// ── The tray icon ──

#[cfg(target_os = "linux")]
mod tray {
    use super::*;
    use ksni::blocking::TrayMethods;

    #[derive(Default)]
    pub struct ThureaTray {
        pub state: String,
        pub line: String,
        pub waiting: usize,
    }

    impl ThureaTray {
        pub fn refresh(&mut self) {
            let s = thurea_json(&["desktop-status"]);
            self.state = s["state"].as_str().unwrap_or("unknown").to_string();
            self.line = s["line"].as_str().unwrap_or("Thurea isn't reporting").to_string();
            let f = thurea_json(&["family", "--json"]);
            self.waiting = if f["parent"] == true { f["inbox"].as_array().map_or(0, |a| a.len()) } else { 0 };
        }
    }

    impl ksni::Tray for ThureaTray {
        fn id(&self) -> String {
            "thurea".into()
        }
        fn title(&self) -> String {
            "Thurea".into()
        }
        fn icon_pixmap(&self) -> Vec<ksni::Icon> {
            let warn = self.state != "ok";
            [22, 32, 48, 64].iter().map(|&n| ksni::Icon { width: n as i32, height: n as i32, data: icon::pixmap(n, warn) }).collect()
        }
        fn tool_tip(&self) -> ksni::ToolTip {
            let mut d = self.line.clone();
            if self.waiting > 0 {
                d.push_str(&format!("\n{} family request{} waiting", self.waiting, if self.waiting == 1 { "" } else { "s" }));
            }
            ksni::ToolTip { title: "Thurea".into(), description: d, ..Default::default() }
        }
        fn activate(&mut self, _x: i32, _y: i32) {
            open_thurea(if self.waiting > 0 { "family" } else { "" });
        }
        fn menu(&self) -> Vec<ksni::MenuItem<Self>> {
            use ksni::menu::*;
            let mut m: Vec<ksni::MenuItem<Self>> = vec![
                StandardItem { label: self.line.clone(), enabled: false, ..Default::default() }.into(),
                MenuItem::Separator,
                StandardItem { label: "Open Thurea".into(), activate: Box::new(|_: &mut Self| open_thurea("")), ..Default::default() }.into(),
            ];
            if self.waiting > 0 {
                let label = format!("{} family request{} waiting…", self.waiting, if self.waiting == 1 { "" } else { "s" });
                m.push(StandardItem { label, activate: Box::new(|_: &mut Self| open_thurea("family")), ..Default::default() }.into());
            }
            m
        }
    }

    pub fn run() -> Result<(), String> {
        let mut t = ThureaTray::default();
        t.refresh();
        let handle = t.spawn().map_err(|e| format!("no system tray available: {e}"))?;
        loop {
            std::thread::sleep(Duration::from_secs(30));
            if handle.update(|t: &mut ThureaTray| t.refresh()).is_none() {
                return Ok(());
            }
            restart_if_updated();
        }
    }

    /// Thurea updates itself (thurea-update), which replaces this program's file but not this
    /// running copy. Once the installed version differs from this one, start the new copy in this
    /// one's place.
    fn restart_if_updated() {
        let Ok(installed) = std::fs::read_to_string(INSTALLED_VERSION) else { return };
        if installed.trim().is_empty() || installed.trim() == env!("CARGO_PKG_VERSION") || !std::path::Path::new(INSTALLED_EXE).exists() {
            return;
        }
        // Restarted for this version already and still not it (a mismatched build): don't loop.
        if std::env::var("THUREA_TRAY_RESTARTED").is_ok_and(|v| v == installed.trim()) {
            return;
        }
        use std::os::unix::process::CommandExt;
        let args: Vec<String> = std::env::args().skip(1).filter(|a| a != "--open").collect();
        let e = Command::new(INSTALLED_EXE).args(&args).env("THUREA_TRAY_RESTARTED", installed.trim()).exec();
        eprintln!("thurea-tray: couldn't restart after the update: {e}");
    }

    const INSTALLED_VERSION: &str = "/usr/share/thurea/VERSION";
    const INSTALLED_EXE: &str = "/usr/bin/thurea-tray";
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.iter().any(|a| a == "--open") {
        open_thurea("");
    }
    if on_omarchy() && !args.iter().any(|a| a == "--force") {
        return; // the Thurea bar plugin is Thurea's tray on Omarchy
    }
    #[cfg(target_os = "linux")]
    if let Err(e) = tray::run() {
        eprintln!("thurea-tray: {e}");
        std::process::exit(1);
    }
}
