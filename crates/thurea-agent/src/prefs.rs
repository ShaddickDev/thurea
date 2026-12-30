//! The tray apps' per-user settings, shared by the Omarchy plugin, the Linux tray and the
//! Windows tray: `~/.config/thurea/prefs.json` (Linux), `%APPDATA%\Thurea\prefs.json` (Windows).
//!
//!   verses     show the verse of the day (default on)
//!   animation  draw the Thurea logo when the app opens (default on)
//!   theme      auto ("System" in every app, the default: the system's, or the Omarchy theme), light, dark, black, or expressive
//!              (Material You Expressive: tonal colours from `accent`, rounder and bolder)
//!   accent     the colour Material You Expressive grows its palette from

use std::path::PathBuf;

pub const KEYS: &[(&str, bool)] = &[("verses", true), ("animation", true)];
/// Settings with a few named values; the first is the default.
pub const CHOICES: &[(&str, &[&str])] = &[
    ("theme", &["auto", "light", "dark", "black", "expressive"]),
    ("accent", &["blue", "green", "purple", "rose", "amber"]),
];

pub fn path() -> PathBuf {
    #[cfg(windows)]
    let base = std::env::var_os("APPDATA").map(PathBuf::from).unwrap_or_else(|| ".".into()).join("Thurea");
    #[cfg(not(windows))]
    let base = std::env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))
        .unwrap_or_else(|| ".".into())
        .join("thurea");
    base.join("prefs.json")
}

pub fn load() -> serde_json::Map<String, serde_json::Value> {
    let mut m: serde_json::Map<String, serde_json::Value> = std::fs::read_to_string(path())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    for (k, d) in KEYS {
        if !m.get(*k).is_some_and(|v| v.is_boolean()) {
            m.insert((*k).into(), (*d).into());
        }
    }
    for (k, values) in CHOICES {
        if !m.get(*k).and_then(|v| v.as_str()).is_some_and(|v| values.contains(&v)) {
            m.insert((*k).into(), values[0].into());
        }
    }
    m
}

pub fn get(key: &str) -> bool {
    load().get(key).and_then(|v| v.as_bool()).unwrap_or(true)
}

pub fn set(key: &str, on: bool) -> Result<(), String> {
    if !KEYS.iter().any(|(k, _)| *k == key) {
        return Err(format!("unknown setting {key:?} (settings: {})", KEYS.iter().map(|k| k.0).collect::<Vec<_>>().join(", ")));
    }
    save(key, on.into())
}

/// Sets a setting with named values (theme, accent).
pub fn choose(key: &str, value: &str) -> Result<(), String> {
    let Some((_, values)) = CHOICES.iter().find(|(k, _)| *k == key) else {
        return Err(format!("unknown setting {key:?}"));
    };
    if !values.contains(&value) {
        return Err(format!("{key} is one of {}", values.join(", ")));
    }
    save(key, value.into())
}

pub fn is_choice(key: &str) -> bool {
    CHOICES.iter().any(|(k, _)| *k == key)
}

fn save(key: &str, v: serde_json::Value) -> Result<(), String> {
    let mut m = load();
    m.insert(key.into(), v);
    let p = path();
    std::fs::create_dir_all(p.parent().unwrap()).map_err(|e| e.to_string())?;
    let tmp = p.with_extension("tmp");
    std::fs::write(&tmp, serde_json::to_string_pretty(&m).unwrap()).map_err(|e| e.to_string())?;
    std::fs::rename(tmp, p).map_err(|e| e.to_string())
}

/// Seconds east of UTC for today's date ("verse of the day" changes at local midnight).
pub fn utc_offset() -> i64 {
    #[cfg(windows)]
    return crate::platform::utc_offset();
    #[cfg(not(windows))]
    {
        let out = std::process::Command::new("date").arg("+%z").output();
        let s = out.map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string()).unwrap_or_default();
        if s.len() == 5 {
            let sign = if s.starts_with('-') { -1 } else { 1 };
            if let (Ok(h), Ok(m)) = (s[1..3].parse::<i64>(), s[3..5].parse::<i64>()) {
                return sign * (h * 3600 + m * 60);
            }
        }
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn choices_are_checked_before_anything_is_saved() {
        assert!(is_choice("theme") && is_choice("accent") && !is_choice("verses"));
        assert!(choose("theme", "neon").unwrap_err().contains("auto, light, dark, black, expressive"));
        assert!(choose("colour", "blue").is_err());
        // Defaults: the first value of each choice.
        assert_eq!(CHOICES.iter().find(|c| c.0 == "theme").unwrap().1[0], "auto");
    }
}
