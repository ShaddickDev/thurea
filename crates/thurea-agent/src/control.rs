//! `thurea control-center`: the Thurea window, one app for everything Thurea does on a computer:
//! protection status, the verse of the day, the household and family (requests, children, screen
//! time, devices), phone setup, video downloads and settings. A page in an app window served from
//! this computer only (127.0.0.1, a random port, a one-time token). The same window opens from the
//! app launcher, the Omarchy bar and menu, the Linux tray, the Windows tray and the browser
//! extension's Thurea tab. It runs as the user — no admin — and family changes go through
//! [`crate::family`] (signed with the parent's own key); the few steps that need admin (starting
//! or joining a household, starting a family) ask for it once, in a window.
//!
//! `thurea control-center` is a launcher: it shows the window that is already open, or starts
//! the page's server in the background (`thurea control-center --serve`) and opens a window on
//! it, then returns. So every launcher (a Quickshell `Process`, the Windows tray, a terminal) gets
//! control back at once, and asking again always brings the window back.
//!
//! Guarded against other websites: every request needs the token, the Host must be this
//! address, and changes need a custom header (a page elsewhere can't send it without a CORS
//! preflight, which is never answered).

use crate::family;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

const PAGE: &str = include_str!("control.html");
/// Nunito (SIL Open Font License, extension/ui/nunito-OFL.txt): the same file as the extension's.
const FONT: &[u8] = include_bytes!("../../../extension/ui/nunito.woff2");
/// Closes itself after this long without the page asking for anything (the open page asks
/// every few seconds, so this is "30 minutes after the window was closed").
const IDLE: Duration = Duration::from_secs(30 * 60);
/// What `/api/ping` answers, so a launcher knows the port is still ours, and this version's: a
/// control center started before Thurea updated itself isn't reused (it closes when idle).
const PING: &str = concat!("thurea-control-center ", env!("CARGO_PKG_VERSION"), "\n");

fn session_file() -> PathBuf {
    #[cfg(windows)]
    {
        let base = std::env::var_os("LOCALAPPDATA").map(PathBuf::from).unwrap_or_else(std::env::temp_dir);
        let dir = base.join("Thurea");
        let _ = std::fs::create_dir_all(&dir);
        dir.join("control-center.json")
    }
    #[cfg(not(windows))]
    {
        // XDG_RUNTIME_DIR is per user; without it (su, some minimal desktops) the shared temp
        // folder, with the user's name so two people on one computer don't collide.
        match std::env::var_os("XDG_RUNTIME_DIR").map(PathBuf::from).filter(|d| d.is_dir()) {
            Some(d) => d.join("thurea-control-center.json"),
            None => {
                let user = std::env::var("USER").or_else(|_| std::env::var("LOGNAME")).unwrap_or_else(|_| "user".into());
                let user: String = user.chars().filter(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.')).collect();
                std::env::temp_dir().join(format!("thurea-control-center-{user}.json"))
            }
        }
    }
}

fn write_session(port: u16, token: &str) {
    let path = session_file();
    let body = json!({ "port": port, "token": token, "pid": std::process::id() }).to_string();
    let _ = std::fs::remove_file(&path);
    let mut o = std::fs::OpenOptions::new();
    o.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        o.mode(0o600); // the token is the key to the page: this user only, from the start
    }
    if let Ok(mut f) = o.open(&path) {
        let _ = f.write_all(body.as_bytes());
    }
}

/// The URL of a control center that is already running for this user, if it answers.
fn running() -> Option<String> {
    let v: Value = serde_json::from_str(&std::fs::read_to_string(session_file()).ok()?).ok()?;
    let (port, token) = (v["port"].as_u64()? as u16, v["token"].as_str()?.to_string());
    let mut c = TcpStream::connect_timeout(&([127, 0, 0, 1], port).into(), Duration::from_millis(500)).ok()?;
    let _ = c.set_read_timeout(Some(Duration::from_secs(2)));
    let _ = c.set_write_timeout(Some(Duration::from_secs(2)));
    write!(c, "GET /api/ping?t={token} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nConnection: close\r\n\r\n").ok()?;
    let mut out = String::new();
    let _ = c.read_to_string(&mut out);
    out.contains(PING).then(|| format!("http://127.0.0.1:{port}/?t={token}"))
}

pub fn run(args: &[String]) -> Result<String, String> {
    if args.iter().any(|a| a == "--serve") {
        return serve();
    }
    let url = match running() {
        Some(u) => u,
        None => start()?,
    };
    // --page downloads | family | phone | newphone | keepphone | settings: open on that page.
    let url = match args.iter().position(|a| a == "--page").and_then(|i| args.get(i + 1)) {
        Some(p) if !p.is_empty() && p.chars().all(|c| c.is_ascii_lowercase()) => format!("{url}#/{}", if p == "family" { "overview" } else { p }),
        _ => url,
    };
    let shown = args.iter().any(|a| a == "--no-browser") || std::env::var_os("THUREA_NO_BROWSER").is_some() || !open(&url);
    if shown {
        Ok(format!("Thurea is open at:\n  {url}\n(open it in a browser on this computer; it closes 30 minutes after the page is closed)"))
    } else {
        Ok(String::new())
    }
}

/// Starts the server in the background and waits until it answers.
fn start() -> Result<String, String> {
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    crate::browser::spawn(&exe, &["control-center", "--serve"]).map_err(|e| format!("couldn't start the control center: {e}"))?;
    let t = Instant::now();
    while t.elapsed() < Duration::from_secs(10) {
        std::thread::sleep(Duration::from_millis(100));
        if let Some(u) = running() {
            return Ok(u);
        }
    }
    Err("the control center didn't start (try `thurea control-center --serve` in a terminal to see why)".into())
}

/// The server itself: runs until nobody has used the page for [`IDLE`].
fn serve() -> Result<String, String> {
    let listener = TcpListener::bind("127.0.0.1:0").map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let token = thurea_core::crypto::hex(&thurea_core::crypto::new_key()[..16]);
    write_session(port, &token);
    eprintln!("Thurea control center: http://127.0.0.1:{port}/?t={token}");
    listener.set_nonblocking(true).map_err(|e| e.to_string())?;
    let last = Arc::new(Mutex::new(Instant::now()));
    // One change at a time: each reads the policy, signs a newer one and hands it over.
    let changes = Arc::new(Mutex::new(()));
    let token = Arc::new(token);
    let phones = crate::phones::Phones::default();
    while last.lock().map(|l| l.elapsed() < IDLE).unwrap_or(false) {
        match listener.accept() {
            Ok((c, _)) => {
                let (last, changes, token, phones) = (last.clone(), changes.clone(), token.clone(), phones.clone());
                // A thread each: browsers open spare connections that send nothing, and one of
                // those must never hold up the page (or a slow admin prompt hold up the rest).
                std::thread::spawn(move || {
                    let _ = c.set_nonblocking(false);
                    let _ = c.set_read_timeout(Some(Duration::from_secs(15)));
                    if handle(c, port, &token, &changes, &phones) {
                        if let Ok(mut l) = last.lock() {
                            *l = Instant::now();
                        }
                    }
                });
            }
            Err(_) => std::thread::sleep(Duration::from_millis(40)),
        }
    }
    phones.stop();
    // Only remove the session file if it is still ours.
    let sf = session_file();
    if std::fs::read_to_string(&sf).ok().and_then(|s| serde_json::from_str::<Value>(&s).ok()).is_some_and(|v| v["pid"] == std::process::id()) {
        let _ = std::fs::remove_file(sf);
    }
    Ok(String::new())
}

// ── Opening a window ──

fn quiet(c: &mut Command) -> &mut Command {
    c.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        c.process_group(0); // the browser outlives whoever asked for the window
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        c.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    }
    c
}

/// Started and still running, or handed the URL to a running copy of itself: true.
fn launched(c: &mut Command) -> bool {
    let Ok(mut child) = quiet(c).spawn() else { return false };
    let t = Instant::now();
    while t.elapsed() < Duration::from_millis(1500) {
        match child.try_wait() {
            Ok(Some(status)) => return status.success(),
            Ok(None) => std::thread::sleep(Duration::from_millis(50)),
            Err(_) => return false,
        }
    }
    true
}

/// A window of its own if a Chromium-family browser is there (an app window, no tabs or
/// address bar), else the default browser. False if nothing could show it.
fn open(url: &str) -> bool {
    let app = format!("--app={url}");
    #[cfg(windows)]
    {
        // Edge is on every Windows 10 / 11; the others if someone removed it.
        let mut bases = Vec::new();
        for v in ["ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"] {
            if let Some(b) = std::env::var_os(v) {
                bases.push(PathBuf::from(b));
            }
        }
        for rel in [r"Microsoft\Edge\Application\msedge.exe", r"Google\Chrome\Application\chrome.exe", r"BraveSoftware\Brave-Browser\Application\brave.exe"] {
            for b in &bases {
                let exe = b.join(rel);
                if exe.is_file() && launched(Command::new(&exe).arg(&app)) {
                    return true;
                }
            }
        }
        launched(Command::new("rundll32.exe").args(["url.dll,FileProtocolHandler", url]))
            || launched(Command::new("explorer.exe").arg(url))
    }
    #[cfg(target_os = "macos")]
    {
        for b in ["Google Chrome", "Microsoft Edge", "Brave Browser", "Chromium"] {
            if launched(Command::new("open").args(["-na", b, "--args", &app])) {
                return true;
            }
        }
        launched(Command::new("open").arg(url))
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let display = std::env::var_os("WAYLAND_DISPLAY").is_some() || std::env::var_os("DISPLAY").is_some();
        if display {
            // Names differ by distro: Arch / Omarchy `chromium`, `brave`; Debian, Ubuntu and
            // Fedora `chromium` or `chromium-browser`, `brave-browser`, `google-chrome-stable`.
            for b in [
                "chromium", "chromium-browser", "google-chrome-stable", "google-chrome", "brave", "brave-browser",
                "microsoft-edge-stable", "microsoft-edge", "vivaldi-stable", "vivaldi",
            ] {
                if in_path(b) && launched(Command::new(b).arg(&app)) {
                    return true;
                }
            }
        }
        for (b, args) in [("xdg-open", vec![url]), ("gio", vec!["open", url]), ("sensible-browser", vec![url]), ("x-www-browser", vec![url]), ("firefox", vec![url])] {
            if in_path(b) && launched(Command::new(b).args(args)) {
                return true;
            }
        }
        false
    }
}

#[cfg(all(unix, not(target_os = "macos")))]
fn in_path(program: &str) -> bool {
    std::env::var_os("PATH").is_some_and(|p| std::env::split_paths(&p).any(|d| d.join(program).is_file()))
}

// ── The page and its API ──

fn respond(mut c: TcpStream, code: &str, ctype: &str, body: &[u8]) {
    let _ = write!(
        c,
        "HTTP/1.1 {code}\r\nContent-Type: {ctype}\r\nContent-Length: {}\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\n\
         X-Content-Type-Options: nosniff\r\n\
         Content-Security-Policy: default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'\r\n\
         Referrer-Policy: no-referrer\r\nConnection: close\r\n\r\n",
        body.len()
    );
    let _ = c.write_all(body);
}

/// Serves one request; true if it was a genuine one (keeps the server alive).
fn handle(c: TcpStream, port: u16, token: &str, changes: &Mutex<()>, phones: &crate::phones::Phones) -> bool {
    let mut r = BufReader::new(match c.try_clone() { Ok(x) => x, Err(_) => return false });
    let mut line = String::new();
    if r.read_line(&mut line).is_err() {
        return false;
    }
    let mut parts = line.split_whitespace();
    let (method, target) = (parts.next().unwrap_or(""), parts.next().unwrap_or(""));
    let (mut host, mut len, mut marked) = (String::new(), 0usize, false);
    for _ in 0..100 {
        let mut h = String::new();
        if r.read_line(&mut h).is_err() || h.trim().is_empty() {
            break;
        }
        let (k, v) = h.split_once(':').unwrap_or((&h, ""));
        match k.trim().to_ascii_lowercase().as_str() {
            "host" => host = v.trim().to_string(),
            "content-length" => len = v.trim().parse().unwrap_or(0).min(64 * 1024),
            "x-thurea" => marked = v.trim() == "1",
            _ => {}
        }
    }
    let (path, query) = target.split_once('?').unwrap_or((target, ""));
    let ok_token = query.split('&').any(|kv| kv == format!("t={token}"));
    let ok_host = host == format!("127.0.0.1:{port}") || host == format!("localhost:{port}");
    if !ok_host || !ok_token {
        respond(c, "403 Forbidden", "text/plain", b"forbidden");
        return false;
    }
    match (method, path) {
        ("GET", "/") => respond(c, "200 OK", "text/html; charset=utf-8", PAGE.replace("{{TOKEN}}", token).as_bytes()),
        ("GET", "/font.woff2") => respond(c, "200 OK", "font/woff2", FONT),
        ("GET", "/api/ping") => {
            respond(c, "200 OK", "text/plain", PING.as_bytes());
            return false; // a launcher checking, not the page
        }
        ("GET", "/api/state") => {
            let mut v = family::json();
            v["now"] = json!(thurea_core::now());
            v["buddy"] = crate::buddies::state_json();
            respond(c, "200 OK", "application/json", v.to_string().as_bytes())
        }
        // The home screen: protection, the verse of the day, the app's own settings.
        ("GET", "/api/home") => respond(c, "200 OK", "application/json", home().to_string().as_bytes()),
        ("POST", "/api/prefs") if marked => {
            let v = body(&mut r, len);
            let key = s(&v, "key");
            let out = if matches!(key, "verses" | "animation") {
                crate::prefs::set(key, v["on"] != false).map(|_| "Saved.".to_string())
            } else if crate::prefs::is_choice(key) {
                crate::prefs::choose(key, s(&v, "value")).map(|_| "Saved.".to_string())
            } else {
                Err("unknown setting".into())
            };
            respond(c, "200 OK", "application/json", reply(out).to_string().as_bytes())
        }
        ("POST", "/api/reapply") if marked => respond(c, "200 OK", "application/json", reply(reapply()).to_string().as_bytes()),
        // Phone setup (Linux; the Windows tray has its own).
        ("GET", "/api/phone") => respond(c, "200 OK", "application/json", phones.json().to_string().as_bytes()),
        ("POST", "/api/phone/start") if marked => {
            let v = body(&mut r, len);
            phones.start(v["wifi"] != false, s(&v, "mode") == "keep");
            respond(c, "200 OK", "application/json", b"{\"ok\":true}")
        }
        ("POST", "/api/phone/stop") if marked => {
            phones.stop();
            respond(c, "200 OK", "application/json", b"{\"ok\":true}")
        }
        // The Omarchy theme's colours, so the page matches the desktop and follows theme switches.
        ("GET", "/api/theme") => respond(c, "200 OK", "application/json", omarchy_theme().to_string().as_bytes()),
        // Video downloads: the same list as the browser extension's (see downloads.rs).
        ("GET", "/api/downloads") => {
            let v = json!({ "jobs": crate::downloads::jobs(), "folder": crate::downloads::save_dir() });
            respond(c, "200 OK", "application/json", v.to_string().as_bytes())
        }
        ("POST", "/api/video") if marked => {
            let mut body = vec![0u8; len];
            let _ = r.read_exact(&mut body);
            let mut v: Value = serde_json::from_slice(&body).unwrap_or_default();
            if !matches!(v["type"].as_str(), Some("formats" | "download" | "cancel" | "forget" | "reveal")) {
                v = json!({ "type": "" });
            }
            v["from"] = "thurea".into();
            respond(c, "200 OK", "application/json", crate::downloads::reply(&v).to_string().as_bytes());
        }
        ("POST", "/api/do") if marked => {
            let v = body(&mut r, len);
            let out = {
                let _one = changes.lock();
                reply(act(&v))
            };
            respond(c, "200 OK", "application/json", out.to_string().as_bytes());
        }
        _ => respond(c, "404 Not Found", "text/plain", b"not found"),
    }
    true
}

/// The current Omarchy theme (Omarchy 4 keeps it in ~/.local/state, Omarchy 3 in ~/.config):
/// its name and the `key = "#rrggbb"` colours of its colors.toml, or `{}` off Omarchy. The page
/// asks every few seconds and recolours itself when `stamp` changes.
fn omarchy_theme() -> Value {
    #[cfg(not(windows))]
    {
        let home = PathBuf::from(std::env::var_os("HOME").unwrap_or_default());
        let state = std::env::var_os("XDG_STATE_HOME").filter(|v| !v.is_empty()).map(PathBuf::from).unwrap_or_else(|| home.join(".local/state"));
        let config = std::env::var_os("XDG_CONFIG_HOME").filter(|v| !v.is_empty()).map(PathBuf::from).unwrap_or_else(|| home.join(".config"));
        for current in [state.join("omarchy/current"), config.join("omarchy/current")] {
            if let Some(v) = theme_from(&current) {
                return v;
            }
        }
    }
    json!({})
}

#[cfg(not(windows))]
fn theme_from(current: &std::path::Path) -> Option<Value> {
    let file = current.join("theme/colors.toml");
    let text = std::fs::read_to_string(&file).ok()?;
    let colors = theme_colors(&text);
    if !colors.contains_key("background") || !colors.contains_key("foreground") {
        return None;
    }
    let stamp = std::fs::metadata(&file).and_then(|m| m.modified()).ok().and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok()).map_or(0, |d| d.as_millis() as u64);
    let name = std::fs::read_to_string(current.join("theme.name")).unwrap_or_default().trim().to_string();
    let light = current.join("theme/light.mode").exists();
    Some(json!({ "name": name, "stamp": stamp, "light": light, "colors": colors }))
}

/// `key = "#rrggbb"` lines (comments, tables and anything that isn't a hex colour ignored);
/// `mode = "dark" | "light"` kept as it is.
fn theme_colors(text: &str) -> serde_json::Map<String, Value> {
    let mut out = serde_json::Map::new();
    for line in text.lines().map(str::trim) {
        if line.starts_with('#') || line.starts_with('[') {
            continue;
        }
        let Some((k, v)) = line.split_once('=') else { continue };
        let (k, v) = (k.trim(), v.trim());
        let v = match v.strip_prefix('"') {
            Some(rest) => rest.split('"').next().unwrap_or(""),
            None => v.split_whitespace().next().unwrap_or(""),
        };
        let hex = v.len() == 7 && v.starts_with('#') && v[1..].chars().all(|c| c.is_ascii_hexdigit());
        let key = !k.is_empty() && k.chars().all(|c| c.is_ascii_alphanumeric() || c == '_');
        if key && (hex || (k == "mode" && matches!(v, "dark" | "light"))) {
            out.insert(k.to_string(), json!(v.to_ascii_lowercase()));
        }
    }
    out
}

fn body(r: &mut BufReader<TcpStream>, len: usize) -> Value {
    let mut b = vec![0u8; len];
    let _ = r.read_exact(&mut b);
    serde_json::from_slice(&b).unwrap_or_default()
}

fn reply(r: Result<String, String>) -> Value {
    match r {
        Ok(m) => json!({ "ok": true, "msg": m }),
        Err(e) => json!({ "ok": false, "msg": e }),
    }
}

/// What the home screen shows.
fn home() -> Value {
    let v = thurea_core::verses::today(crate::prefs::utc_offset());
    let (abbr, notice) = thurea_core::verses::translation();
    json!({
        "status": crate::platform::desktop_status(),
        "verse": { "ref": v.reference, "text": v.text, "translation": abbr, "notice": notice },
        "prefs": Value::Object(crate::prefs::load()),
        "household": crate::config::config_path().exists(),
        // Phone setup in this window: Linux (and macOS). Windows' tray sets up phones itself.
        "phones": cfg!(not(windows)),
        "omarchy": crate::browser::on_omarchy(),
        "version": env!("CARGO_PKG_VERSION"),
        "update": update_status(),
    })
}

/// The last update check, as the updater saved it (thurea-update on Linux, Thurea.ps1 -Update on
/// Windows): {"checked": unix time, "note": "Thurea 1.1.5 is up to date.", "latest": "1.1.5"}.
pub fn update_status() -> Value {
    std::fs::read_to_string(crate::config::state_dir().join("update.json"))
        .ok()
        .and_then(|t| serde_json::from_str::<Value>(&t).ok())
        .filter(Value::is_object)
        .unwrap_or_else(|| json!({}))
}

/// Settings → Updates → Check now. On Linux any user may start the check (Thurea's polkit rule:
/// it only ever installs a release signed with Thurea's key); Windows asks for admin.
fn update_check() -> Result<String, String> {
    #[cfg(windows)]
    let r = Command::new("powershell.exe")
        .args(["-NoProfile", "-WindowStyle", "Hidden", "-Command", "Start-Process schtasks.exe -ArgumentList '/run','/tn','\"\\Thurea\\Thurea Update\"' -Verb RunAs -WindowStyle Hidden -Wait"])
        .stdin(Stdio::null())
        .status();
    #[cfg(not(windows))]
    let r = Command::new("systemctl").args(["start", "--no-block", "thurea-update.service"]).stdin(Stdio::null()).status();
    match r {
        Ok(s) if s.success() => Ok("Checking GitHub for a newer Thurea…".into()),
        _ => Err("couldn't start the update check (not authorised?). Thurea checks by itself every 15 minutes".into()),
    }
}

fn reapply() -> Result<String, String> {
    #[cfg(windows)]
    let r = Command::new("powershell.exe")
        .args(["-NoProfile", "-WindowStyle", "Hidden", "-Command", "Start-Process schtasks.exe -ArgumentList '/run','/tn','\\Thurea\\Thurea' -Verb RunAs -WindowStyle Hidden -Wait"])
        .stdin(Stdio::null())
        .status();
    #[cfg(not(windows))]
    let r = Command::new("pkexec").args(["systemctl", "start", "thurea.service"]).stdin(Stdio::null()).status();
    match r {
        Ok(s) if s.success() => Ok("Protection re-applied.".into()),
        _ => Err("couldn't re-apply (not authorised?). Thurea re-applies by itself every 5 minutes".into()),
    }
}

/// A household pairing code as `thurea join` takes it: 64 hex characters (dashes and spaces
/// allowed, as `thurea code` groups them).
fn code_ok(code: &str) -> Result<String, String> {
    let c: String = code.chars().filter(|c| !matches!(c, ' ' | '-' | '\n' | '\r' | '\t')).collect();
    if thurea_core::crypto::parse_key(&c).is_some() {
        Ok(c.to_ascii_lowercase())
    } else {
        Err("that pairing code isn't right: it's 64 letters and digits, shown in Thurea → Settings on the household's first computer".into())
    }
}

fn s<'a>(v: &'a Value, k: &str) -> &'a str {
    v[k].as_str().unwrap_or("")
}

/// A person's name as Thurea takes it: 1–40 characters, nothing a command line could misread.
fn name_ok(name: &str) -> Result<&str, String> {
    let name = name.trim();
    if name.is_empty() || name.chars().count() > 40 || name.contains(['\'', '"', '`', '$', '\\', '%', '&', '|', '<', '>', ';', '\n', '\r']) || name.starts_with('-') {
        return Err("use a name of up to 40 letters, digits and spaces".into());
    }
    Ok(name)
}

/// HOST:PORT, HOST a name or an address ([…] for IPv6).
fn relay_ok(addr: &str) -> bool {
    let Some((host, port)) = addr.rsplit_once(':') else { return false };
    let (host, v6) = match host.strip_prefix('[').and_then(|h| h.strip_suffix(']')) {
        Some(h) => (h, true),
        None => (host, false),
    };
    port.parse::<u16>().is_ok_and(|p| p > 0)
        && !host.is_empty()
        && (v6 || !host.contains(':'))
        && host.len() <= 253
        && host.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | ':'))
}

fn act(v: &Value) -> Result<String, String> {
    match s(v, "action") {
        // The household: this computer starts one, or joins one with the first computer's code.
        "household-start" => elevated(&["init"]).map(|_| "This computer started your household. Phones you set up from here join it.".into()),
        "household-join" => {
            let code = code_ok(s(v, "code"))?;
            elevated(&["join", &code]).map(|_| "This computer joined your household. It appears on your other devices within a minute.".into())
        }
        "household-code" => elevated(&["code"]),
        "update-check" => update_check(),
        "create" => {
            let name = name_ok(s(v, "name"))?;
            elevated(&["family", "create", name]).map(|_| format!("Family started — {name} is a parent."))
        }
        "join" => family::join(name_ok(s(v, "name"))?),
        "answer" => family::answer(s(v, "id"), v["approve"] == true, v["minutes"].as_u64().filter(|m| *m > 0)),
        "category" => family::category(s(v, "child"), s(v, "category"), v["allow"] == true),
        "flag" => {
            let (child, flag, on) = (s(v, "child").to_string(), s(v, "flag").to_string(), v["on"] == true);
            if !matches!(flag.as_str(), "hold_new_apps" | "block_debugging") {
                return Err("unknown setting".into());
            }
            family::change(move |p| {
                let r = p.family.children.entry(child).or_default();
                if flag == "hold_new_apps" { r.hold_new_apps = on } else { r.block_debugging = on }
            })
        }
        "role" => {
            let dev = s(v, "device").to_string();
            let name = family::device_name(&dev);
            let child = if s(v, "role") == "child" { Some(name_ok(s(v, "child"))?.to_string()) } else { None };
            let role = if child.is_some() { thurea_core::family::Role::Child } else { thurea_core::family::Role::Adult };
            family::change(move |p| p.family.set_role(&dev, &name, role, child.as_deref()))
        }
        "revoke" => {
            let (child, item) = (s(v, "child").to_string(), s(v, "item").to_string());
            family::change(move |p| {
                if let Some(r) = p.family.children.get_mut(&child) {
                    r.revoke(&item)
                }
            })
        }
        "relay" => {
            let addr = s(v, "addr").trim();
            if !addr.is_empty() && !relay_ok(addr) {
                return Err("a relay address looks like relay.example.org:47830".into());
            }
            family::relay(addr)
        }
        "account" => {
            let child = s(v, "child").trim();
            let child = if child.is_empty() || child == "-" { "" } else { name_ok(child)? };
            family::account(s(v, "device"), s(v, "user"), child)
        }
        "screen" => family::screen(s(v, "child"), s(v, "what"), s(v, "a"), s(v, "b")),
        "code" => {
            let child = name_ok(s(v, "child"))?;
            let minutes = v["minutes"].as_u64().unwrap_or(0).to_string();
            elevated(&["family", "code", child, &minutes])
        }
        // Buddies (opt-in). Changing who your buddies are is a policy change: a parent signs it,
        // or, without a family, it asks for admin once. Showing an invite needs admin (the key).
        "buddy-add" => {
            let name = name_ok(s(v, "name"))?.to_string();
            let me = name_ok(s(v, "me"))?.to_string();
            let out = if family_signs() { crate::buddies::add(&name, Some(&me), true)? } else { elevated(&["buddy", "add", &name, "--me", &me, "--json"])? };
            let j: Value = serde_json::from_str(out.trim()).map_err(|_| out.clone())?;
            match j["added"].as_str() {
                Some(id) if j["needs_admin"] == true => elevated(&["buddy", "invite", id, "--json"]),
                _ => Ok(out),
            }
        }
        "buddy-invite" => {
            let id = id_ok(s(v, "id"))?;
            if crate::platform::is_admin() { crate::buddies::show_invite(id, true) } else { elevated(&["buddy", "invite", id, "--json"]) }
        }
        "buddy-remove" => {
            let id = id_ok(s(v, "id"))?;
            if family_signs() { crate::buddies::remove(id) } else { elevated(&["buddy", "remove", id]) }
        }
        "buddy-accept" => crate::buddies::accept(s(v, "code")),
        "buddy-leave" => crate::buddies::leave(id_ok(s(v, "id"))?),
        _ => Err("unknown action".into()),
    }
}

/// A family's changes are signed by this parent (no admin); without a family they need admin.
fn family_signs() -> bool {
    !family::current_policy().family.parents.is_empty()
}

fn id_ok(id: &str) -> Result<&str, String> {
    if id.len() == 16 && id.bytes().all(|b| b.is_ascii_hexdigit()) { Ok(id) } else { Err("unknown buddy".into()) }
}

/// Runs `thurea ARGS…` as admin, once, asking for it the platform's way (UAC on Windows,
/// polkit on Linux). Returns what it printed.
fn elevated(args: &[&str]) -> Result<String, String> {
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let shown = || format!("sudo thurea {}", args.iter().map(|a| if a.contains(' ') { format!("\"{a}\"") } else { a.to_string() }).collect::<Vec<_>>().join(" "));
    #[cfg(windows)]
    {
        // Start-Process can't hand back what the admin copy printed: it writes it to a file.
        let out = std::env::temp_dir().join(format!("thurea-{}.json", thurea_core::crypto::hex(&thurea_core::crypto::new_key()[..8])));
        let q = |a: &str| format!("'\"{}\"'", a.replace('\'', "''"));
        let mut list: Vec<String> = args.iter().map(|a| q(a)).collect();
        list.push("'--out'".into());
        list.push(q(&out.display().to_string()));
        let script = format!(
            "try {{ $p = Start-Process -FilePath '{}' -ArgumentList {} -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ErrorAction Stop; exit $p.ExitCode }} catch {{ exit 1223 }}",
            exe.display().to_string().replace('\'', "''"),
            list.join(",")
        );
        let mut c = Command::new("powershell.exe");
        c.args(["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", &script]);
        let status = quiet(&mut c).status().map_err(|e| format!("couldn't ask for admin permission: {e}"))?;
        let result: Option<Value> = std::fs::read_to_string(&out).ok().and_then(|s| serde_json::from_str(&s).ok());
        let _ = std::fs::remove_file(&out);
        if let Some(r) = result {
            let msg = r["msg"].as_str().unwrap_or("").trim().to_string();
            return if r["ok"] == true { Ok(msg) } else { Err(msg) };
        }
        Err(if status.code() == Some(1223) {
            "admin permission wasn't given".into()
        } else {
            format!("that needs admin permission: open a terminal as administrator and run {}", shown().replace("sudo ", ""))
        })
    }
    #[cfg(not(windows))]
    {
        let pkexec = ["/usr/bin/pkexec", "/bin/pkexec", "/usr/local/bin/pkexec"].into_iter().find(|p| std::path::Path::new(p).is_file());
        let Some(pkexec) = pkexec else {
            return Err(format!("this computer can't ask for admin permission in a window (no polkit): in a terminal, run {}", shown()));
        };
        let out = Command::new(pkexec).arg(&exe).args(args).stdin(Stdio::null()).output().map_err(|e| e.to_string())?;
        let stdout = String::from_utf8_lossy(&out.stdout).trim().to_string();
        let stderr = String::from_utf8_lossy(&out.stderr).trim().to_string();
        match out.status.code() {
            Some(0) => Ok(stdout),
            // 126: the prompt was dismissed or the password was wrong. 127: no polkit agent.
            Some(126) => Err("admin permission wasn't given".into()),
            Some(127) if stderr.contains("Not authorized") || stderr.contains("authentication agent") || stderr.is_empty() => {
                Err(format!("no admin prompt is available on this desktop: in a terminal, run {}", shown()))
            }
            _ => Err(if stderr.is_empty() { format!("that didn't work: in a terminal, run {}", shown()) } else { stderr.trim_start_matches("Error: ").to_string() }),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn omarchy_theme_colours() {
        let c = theme_colors("# Tokyo Night\nmode = \"dark\"\naccent = \"#7AA2F7\" # blue\nbackground = \"#1a1b26\"\n[extra]\nfont = \"Mono\"\ncolor1 = #f7768e\nbad = \"#12\"\n");
        assert_eq!(c["accent"], "#7aa2f7");
        assert_eq!(c["background"], "#1a1b26");
        assert_eq!(c["color1"], "#f7768e");
        assert_eq!(c["mode"], "dark");
        assert!(!c.contains_key("font") && !c.contains_key("bad"));
    }

    #[test]
    fn names() {
        assert!(name_ok("Mum").is_ok());
        assert!(name_ok("Anna Lena").is_ok());
        assert!(name_ok("Zoë").is_ok());
        for bad in ["", "  ", "a\"b", "x'y", "$(id)", "a;b", "--help", "a&b", &"x".repeat(41)] {
            assert!(name_ok(bad).is_err(), "{bad:?}");
        }
    }

    #[test]
    fn relays() {
        for good in ["relay.example.org:47830", "203.0.113.5:47830", "[2001:db8::1]:47830"] {
            assert!(relay_ok(good), "{good}");
        }
        for bad in ["relay.example.org", "relay.example.org:47830relay.example.org:47830", "a b:1", ":47830", "x:0"] {
            assert!(!relay_ok(bad), "{bad}");
        }
    }
}
