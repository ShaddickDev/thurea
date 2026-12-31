//! Phone setup inside the Thurea window: runs `thurea setup-phone --tray` (a new or
//! factory-reset phone) or `thurea adopt-phone --tray` (update, or a phone with no accounts) and keeps
//! what they print for the page to ask about. Before 1.2 this lived in thurea-tray's own page;
//! now the one Thurea window (`thurea control-center`) does everything.
//!
//! The commands print one tab-separated line per event:
//!   m ROW            a row of the QR code's modules (0/1)
//!   ready ... [household] [WIFI]
//!   event KIND [DETAIL]
//!   error MESSAGE

use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Phone {
    child: Option<Child>,
    pending: Vec<String>,
    rows: Vec<String>,
    ready: bool,
    household: bool,
    wifi: String,
    event: Option<(String, String)>,
    error: String,
    mode: String,
    generation: u64,
}

#[derive(Clone, Default)]
pub struct Phones(Arc<Mutex<Phone>>);

impl Phones {
    pub fn stop(&self) {
        let mut p = self.0.lock().unwrap();
        if let Some(mut c) = p.child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
        p.generation += 1;
    }

    /// `keep`: update Thurea, or take charge of a phone with no accounts; otherwise the Welcome QR.
    pub fn start(&self, wifi: bool, keep: bool) {
        self.stop();
        let exe = std::env::current_exe().unwrap_or_else(|_| "thurea".into());
        let mut cmd = Command::new(exe);
        if keep {
            cmd.args(["adopt-phone", "--tray"]);
        } else {
            cmd.args(["setup-phone", "--tray"]);
            if wifi {
                cmd.arg("--wifi-current");
            }
        }
        let mut p = self.0.lock().unwrap();
        let generation = p.generation;
        *p = Phone { generation, mode: if keep { "keep" } else { "reset" }.into(), ..Default::default() };
        match cmd.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn() {
            Err(e) => p.error = format!("Couldn't start Thurea's phone setup: {e}"),
            Ok(mut child) => {
                let out = child.stdout.take().unwrap();
                let err = child.stderr.take().unwrap();
                p.child = Some(child);
                let me = self.clone();
                std::thread::spawn(move || {
                    for line in BufReader::new(out).lines().map_while(Result::ok) {
                        let mut p = me.0.lock().unwrap();
                        if p.generation != generation {
                            return;
                        }
                        take_line(&mut p, &line);
                    }
                });
                let me = self.clone();
                std::thread::spawn(move || {
                    let mut s = String::new();
                    let _ = BufReader::new(err).take(64 * 1024).read_to_string(&mut s);
                    let mut p = me.0.lock().unwrap();
                    if p.generation == generation && !p.ready && p.error.is_empty() && !s.trim().is_empty() {
                        p.error = s.trim().lines().last().unwrap_or("").trim_start_matches("Error: ").to_string();
                    }
                });
            }
        }
    }

    pub fn json(&self) -> Value {
        let p = self.0.lock().unwrap();
        json!({
            "running": p.child.is_some(), "mode": p.mode,
            "rows": p.rows, "ready": p.ready, "household": p.household, "wifi": p.wifi, "error": p.error,
            "event": p.event.as_ref().map(|(k, d)| vec![k.clone(), d.clone()]),
        })
    }
}

fn take_line(p: &mut Phone, line: &str) {
    let f: Vec<&str> = line.split('\t').collect();
    match f.as_slice() {
        // Only 0s and 1s: the page draws these into an SVG.
        ["m", row] if !row.is_empty() && row.bytes().all(|b| b == b'0' || b == b'1') => p.pending.push(row.to_string()),
        ["ready", rest @ ..] => {
            let rows = std::mem::take(&mut p.pending);
            if !rows.is_empty() && rows.len() == rows[0].len() {
                p.rows = rows;
            } else {
                p.error = "The setup code didn't come out right. Try again.".into();
            }
            p.ready = true;
            p.household = rest.get(2) == Some(&"household");
            p.wifi = rest.get(3).unwrap_or(&"").to_string();
        }
        ["event", kind, detail @ ..] => p.event = Some((kind.to_string(), detail.first().unwrap_or(&"").to_string())),
        ["error", msg @ ..] => p.error = msg.join(" "),
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_setup_lines() {
        let mut p = Phone::default();
        for l in ["m\t101", "m\t010", "m\t1x1", "m\t111", "ready\t1\t2\thousehold\tHome WiFi", "event\tjoined\tPixel"] {
            take_line(&mut p, l);
        }
        assert_eq!(p.rows, vec!["101", "010", "111"]);
        assert!(p.ready && p.household);
        assert_eq!(p.wifi, "Home WiFi");
        assert_eq!(p.event, Some(("joined".into(), "Pixel".into())));
    }

    #[test]
    fn a_crooked_code_is_an_error() {
        let mut p = Phone::default();
        for l in ["m\t101", "m\t01", "ready\t1\t2"] {
            take_line(&mut p, l);
        }
        assert!(p.rows.is_empty() && !p.error.is_empty());
    }
}
