//! Keeping the apps patched on the phone up to date by themselves: when to patch, which patches
//! and patcher to try, and what to do about a build that keeps crashing. The same for YouTube and
//! YouTube Music (Morphe) and Twitch (ReVanced); Java (Builds.java) carries it out.

use serde_json::{json, Value};

/// The versions this Thurea was made for: used while nothing has worked on the phone yet, so a
/// new phone can still patch when a brand-new patcher can't be driven. `release/patcher-check.py`
/// (daily, on GitHub) checks the newest ones and says when these are out of date.
pub const MORPHE_PATCHES: &str = "2.8.0";
pub const MORPHE_MANAGER: &str = "2.13.0";
/// ReVanced only serves its newest patches, so there are no older ones to name.
pub const REVANCED_MANAGER: &str = "2.6.0";

/// A plain version number ("21.30.216"): it goes into download addresses and file names.
pub fn plain(v: &str) -> bool {
    !v.is_empty() && v.len() <= 32 && v.chars().all(|c| c.is_ascii_digit() || c == '.') && !v.starts_with('.') && !v.contains("..")
}

/// Where a version of a patcher's files downloads from, on its project's own GitHub releases:
/// "morphe-patches", "morphe-manager" or "revanced-manager". "" for anything else. (Every file is
/// still checked against its pinned key or certificate before use.)
pub fn download(what: &str, version: &str) -> String {
    if !plain(version) {
        return String::new();
    }
    match what {
        "morphe-patches" => format!("{}v{version}/patches-{version}.mpp", crate::morphe::PATCHES_DOWNLOADS),
        "morphe-manager" => format!("{}v{version}/morphe-manager-{version}.apk", crate::morphe::MANAGER_DOWNLOADS),
        "revanced-manager" => format!("{}v{version}/revanced-manager-{version}.apk", crate::twitch::MANAGER_DOWNLOADS),
        _ => String::new(),
    }
}

/// The patches and Manager (patcher) versions to try, in order: `[{"patches","manager"}]`.
///
/// `by`: "morphe" or "revanced". `patches`, `manager`: the newest ("" if they couldn't be read).
/// `good_*`: the last pair that made a working build here ("" if none: then the versions this
/// Thurea was made for). `skip`: a patches release that made a build that didn't work. `ours`: this
/// phone has a patched app from Thurea already; then older patches have nothing to add, and the
/// app simply stays as it is.
pub fn attempts(by: &str, patches: &str, manager: &str, good_patches: &str, good_manager: &str, skip: &str, ours: bool) -> Value {
    let (made_patches, made_manager) = if by == "revanced" { ("", REVANCED_MANAGER) } else { (MORPHE_PATCHES, MORPHE_MANAGER) };
    let good_manager = if good_manager.is_empty() { made_manager } else { good_manager };
    let good_patches = if good_patches.is_empty() { made_patches } else { good_patches };
    let mut out: Vec<(&str, &str)> = Vec::new();
    let mut add = |p, m| {
        if plain(p) && plain(m) && p != skip && !out.contains(&(p, m)) {
            out.push((p, m));
        }
    };
    add(patches, manager);
    add(patches, good_manager);
    if !ours {
        add(good_patches, good_manager);
    }
    out.iter().map(|(p, m)| json!({"patches": p, "manager": m})).collect()
}

/// Patch now with patches `newest`? `have`: the patches of the build in use ("" if there's none
/// from Thurea). `skip`: a release left out. After `failures` tries of this same release, the last
/// one `hours` ago, it waits longer each time: a download that failed is tried again after 1, 3, 6
/// and 12 hours, then daily; patching that failed (`broken`), which won't mend by itself and costs
/// a big download and several minutes, daily. A newer release starts afresh.
pub fn due(newest: &str, have: &str, skip: &str, failures: i32, broken: bool, hours: i64) -> bool {
    if !plain(newest) || newest == have || newest == skip {
        return false;
    }
    hours >= wait(failures, broken)
}

/// Hours between tries after `failures` of them.
fn wait(failures: i32, broken: bool) -> i64 {
    match failures {
        i32::MIN..=0 => 0,
        _ if broken => 24,
        1 => 1,
        2 => 3,
        3 => 6,
        4 => 12,
        _ => 24,
    }
}

/// Why an update that's due should wait before it starts by itself: "wifi" (it downloads hundreds
/// of MB), "battery" (patching works the phone hard for minutes) or "" (go ahead). "Update now"
/// doesn't wait. `battery`: percent, or -1 if unknown.
pub fn hold(metered: bool, battery: i32, charging: bool) -> &'static str {
    if metered {
        "wifi"
    } else if !charging && (0..30).contains(&battery) {
        "battery"
    } else {
        ""
    }
}

/// What an app's card on the Pinned apps screen says about its updates:
/// `{"tone","title","detail","action","button","percent"}`. `tone`: "good", "busy", "wait", "warn" or
/// "idle"; `action`: what the button does ("update", "install" or "" for no button); `percent` while busy.
///
/// `s`: `label`; `ours` (Thurea patched the installed app); `version`; `running`, `step`, `percent`,
/// `done`, `total` (bytes); `queued`; `installing`; `ready` (the version that waits to be installed);
/// `newest`, `have`, `skip` (patches releases); `failures`, `broken`, `hours`, `error`; `hold`;
/// `checked` (minutes ago, -1 for never).
pub fn card(s: &str) -> Value {
    let s: Value = serde_json::from_str(s).unwrap_or_default();
    let t = |k: &str| s[k].as_str().unwrap_or("");
    let n = |k: &str| s[k].as_i64().unwrap_or(0);
    let yes = |k: &str| s[k].as_bool() == Some(true);
    let (label, ours) = (t("label"), yes("ours"));
    let say = |tone: &str, title: String, detail: String, action: &str, button: &str| {
        json!({"tone": tone, "title": title, "detail": detail, "action": action, "button": button, "percent": -1})
    };
    let doing = if ours { format!("Updating {label}") } else { format!("Making ad-free {label}") };
    if yes("installing") {
        let mut c = say("busy", doing, "Installing. This takes a few seconds.".into(), "", "");
        c["percent"] = json!(99);
        return c;
    }
    if yes("running") {
        let mut step = t("step").to_string();
        if n("total") > 0 {
            step = format!("{step} · {} of {} MB", n("done") >> 20, (n("total") >> 20).max(1));
        }
        let mut c = say("busy", doing, if step.is_empty() { "Getting started".into() } else { step }, "", "");
        c["percent"] = json!(n("percent").clamp(0, 99));
        return c;
    }
    if yes("queued") {
        return say("wait", "Next in line".into(), "Starts when the app before it is done.".into(), "", "");
    }
    if !t("ready").is_empty() {
        let detail = format!("It installs by itself when you're not using {label}.");
        return say("wait", format!("{label} {} is ready", t("ready")), detail, "install", "Install now");
    }
    let newest = t("newest");
    if !newest.is_empty() && newest == t("skip") {
        let detail = format!("The newest patches don't suit this phone, so Thurea waits for the next ones. Your {label} keeps working.");
        return if ours {
            say("good", "Staying on the version that works".into(), detail, "", "")
        } else {
            say("wait", "Waiting for newer patches".into(), format!("The last ones didn't work well here, so {label} is the official one for now."), "", "")
        };
    }
    let failures = n("failures") as i32;
    if failures > 0 {
        let left = (wait(failures, yes("broken")) - n("hours")).max(0);
        let when = match left { 0 => "soon".into(), 1 => "within an hour".into(), h if h >= 24 => "tomorrow".into(), h => format!("in about {h} hours") };
        let keeps = if ours { format!(" Your {label} keeps working.") } else { String::new() };
        let title = if ours { "Update not finished yet".to_string() } else { format!("{label} isn't ready yet") };
        return say("warn", title, format!("{}{keeps} Thurea tries again {when}.", plainly(t("error"), yes("broken"), label)), "update", "Try now");
    }
    if !t("error").is_empty() {
        // Stopped before it got to the patches (no room, or not set up): nothing is counted, so say so here.
        let title = if ours { "Update not finished yet".to_string() } else { format!("{label} isn't ready yet") };
        return say("warn", title, plainly(t("error"), false, label), "update", "Try now");
    }
    if !newest.is_empty() && newest != t("have") && (ours || !t("hold").is_empty()) {
        let title = if ours { "An update is available".to_string() } else { format!("Ad-free {label} is available") };
        let why = match t("hold") {
            "wifi" => "It starts by itself on Wi-Fi, to save your mobile data.",
            "battery" => "It starts by itself when the battery is above 30% or charging.",
            _ => "It starts by itself in the next few minutes.",
        };
        return say("wait", title, why.into(), "update", "Update now");
    }
    if ours {
        let checked = match n("checked") {
            m if m < 0 => "Thurea looks for updates every hour.".into(),
            0 | 1 => "Checked just now.".into(),
            m if m < 60 => format!("Checked {m} minutes ago."),
            m if m < 120 => "Checked an hour ago.".into(),
            m if m < 2880 => format!("Checked {} hours ago.", m / 60),
            m => format!("Checked {} days ago.", m / 1440),
        };
        return say("good", "Up to date".into(), checked, "", "");
    }
    say("idle", String::new(), String::new(), "", "")
}

/// What went wrong, in words that help: the exact error is a tap away.
fn plainly(error: &str, broken: bool, label: &str) -> String {
    let e = error.to_lowercase();
    if e.contains("storage free") || e.contains("enospc") || e.contains("no space") {
        "The phone needs more free storage (Settings → Storage).".into()
    } else if e.contains("device owner") {
        "Finish setting Thurea up on this phone first: it can't install apps yet.".into()
    } else if broken {
        "The newest patches didn't work on this phone.".into()
    } else if e.contains("apkmirror") {
        format!("The {label} version it needs couldn't be downloaded yet.")
    } else if e.contains("http") || e.contains("resolve") || e.contains("timeout") || e.contains("timed out") || e.contains("connect") || e.contains("network") || e.contains("couldn't be read") {
        "The download didn't come through.".into()
    } else if e.contains("interrupted") {
        "It was interrupted before it finished.".into()
    } else {
        "Something went wrong along the way.".into()
    }
}

/// A patched app keeps crashing, `days` after it was installed. In its first week the build is to
/// blame: "back" to the previous one, or to the "official" app if there is none (and it is still
/// on the phone). After that something else is likelier, and going back loses downloads: "tell".
pub fn crashed(days: i64, has_previous: bool, has_official: bool) -> &'static str {
    match (days, has_previous, has_official) {
        (0..=6, true, _) => "back",
        (0..=6, false, true) => "official",
        _ => "tell",
    }
}

/// The app versions to look for, best first: `versions` newest first, without any that are older
/// than `have` (the installed one: going down means removing the app and its downloads), unless
/// they all are. At most 4.
pub fn candidates(versions: &[String], have: &str) -> Vec<String> {
    let mut all: Vec<&String> = versions.iter().filter(|v| plain(v)).collect();
    all.sort_by(|a, b| crate::update::compare(b, a));
    all.dedup();
    let up: Vec<String> = all.iter().filter(|v| have.is_empty() || crate::update::compare(v, have).is_ge()).take(4).map(|v| v.to_string()).collect();
    if up.is_empty() { all.into_iter().take(4).cloned().collect() } else { up }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pairs(v: Value) -> Vec<String> {
        v.as_array().unwrap().iter().map(|t| format!("{}+{}", t["patches"].as_str().unwrap(), t["manager"].as_str().unwrap())).collect()
    }

    #[test]
    fn what_to_try() {
        // A new patcher may be what broke: the newest patches with the old one, then the old pair.
        assert_eq!(pairs(attempts("morphe", "9.5.0", "9.11.0", "9.4.0", "9.10.2", "", false)), ["9.5.0+9.11.0", "9.5.0+9.10.2", "9.4.0+9.10.2"]);
        // With a patched app in place, older patches aren't an update.
        assert_eq!(pairs(attempts("morphe", "9.5.0", "9.11.0", "9.4.0", "9.10.2", "", true)), ["9.5.0+9.11.0", "9.5.0+9.10.2"]);
        // The same versions aren't tried twice.
        assert_eq!(pairs(attempts("morphe", "9.5.0", "9.10.2", "9.5.0", "9.10.2", "", false)), ["9.5.0+9.10.2"]);
        // Patches that made a crashing build are left out.
        assert_eq!(pairs(attempts("morphe", "9.5.0", "9.11.0", "9.4.0", "9.10.2", "9.5.0", false)), ["9.4.0+9.10.2"]);
        // The project's site can't be reached: what worked before.
        assert_eq!(pairs(attempts("morphe", "", "", "9.4.0", "9.10.2", "", false)), ["9.4.0+9.10.2"]);
        assert!(pairs(attempts("morphe", "", "", "9.4.0", "9.10.2", "", true)).is_empty());
        // Nothing has worked here yet: the versions this Thurea was made for.
        let made = format!("{MORPHE_PATCHES}+{MORPHE_MANAGER}");
        assert_eq!(pairs(attempts("morphe", "9.5.0", "9.11.0", "", "", "", false)), ["9.5.0+9.11.0".to_string(), format!("9.5.0+{MORPHE_MANAGER}"), made.clone()]);
        assert_eq!(pairs(attempts("morphe", MORPHE_PATCHES, MORPHE_MANAGER, "", "", "", false)), [made]);
        // ReVanced has no older patches to fall back on, only an older patcher.
        assert_eq!(pairs(attempts("revanced", "9.5.0", "9.11.0", "", "", "", false)), ["9.5.0+9.11.0".to_string(), format!("9.5.0+{REVANCED_MANAGER}")]);
        assert!(pairs(attempts("revanced", "", "", "", "", "", false)).is_empty());
    }

    #[test]
    fn when_to_patch() {
        assert!(due("2.5.0", "", "", 0, false, 0));
        assert!(due("2.5.0", "2.4.0", "", 0, false, 0));
        assert!(!due("2.5.0", "2.5.0", "", 0, false, 0));
        assert!(!due("2.5.0", "2.4.0", "2.5.0", 0, false, 0));
        assert!(!due("", "", "", 0, false, 0));
        // Downloads that fail: soon, then less often.
        for (failures, wait) in [(1, 1), (2, 3), (3, 6), (4, 12), (5, 24), (50, 24)] {
            assert!(!due("2.5.0", "2.4.0", "", failures, false, wait - 1));
            assert!(due("2.5.0", "2.4.0", "", failures, false, wait));
        }
        // Patching that fails: daily.
        assert!(!due("2.5.0", "2.4.0", "", 1, true, 23));
        assert!(due("2.5.0", "2.4.0", "", 1, true, 24));
    }

    #[test]
    fn holding() {
        assert_eq!(hold(false, 80, false), "");
        assert_eq!(hold(true, 80, true), "wifi");
        assert_eq!(hold(false, 29, false), "battery");
        assert_eq!(hold(false, 5, true), "");
        assert_eq!(hold(false, -1, false), "");
    }

    #[test]
    fn cards() {
        let c = |extra: Value| {
            let mut v = json!({"label": "YouTube", "ours": true, "version": "21.30", "newest": "2.8.0", "have": "2.8.0", "checked": 12});
            for (k, x) in extra.as_object().unwrap() { v[k] = x.clone(); }
            let r = card(&v.to_string());
            (r["tone"].as_str().unwrap().to_string(), format!("{} | {}", r["title"].as_str().unwrap(), r["detail"].as_str().unwrap()), r["action"].as_str().unwrap().to_string(), r["percent"].as_i64().unwrap())
        };
        let is = |extra: Value, tone: &str, text: &str, action: &str, percent: i64| assert_eq!(c(extra), (tone.into(), text.into(), action.into(), percent));
        is(json!({}), "good", "Up to date | Checked 12 minutes ago.", "", -1);
        is(json!({"checked": -1}), "good", "Up to date | Thurea looks for updates every hour.", "", -1);
        is(json!({"running": true, "step": "Downloading YouTube 21.50", "percent": 30, "done": 50 << 20, "total": 130 << 20}), "busy", "Updating YouTube | Downloading YouTube 21.50 · 50 of 130 MB", "", 30);
        is(json!({"running": true, "ours": false, "percent": 100}), "busy", "Making ad-free YouTube | Getting started", "", 99);
        is(json!({"installing": true}), "busy", "Updating YouTube | Installing. This takes a few seconds.", "", 99);
        is(json!({"queued": true}), "wait", "Next in line | Starts when the app before it is done.", "", -1);
        is(json!({"ready": "21.50", "newest": "2.9.0"}), "wait", "YouTube 21.50 is ready | It installs by itself when you're not using YouTube.", "install", -1);
        is(json!({"newest": "2.9.0"}), "wait", "An update is available | It starts by itself in the next few minutes.", "update", -1);
        is(json!({"newest": "2.9.0", "hold": "wifi"}), "wait", "An update is available | It starts by itself on Wi-Fi, to save your mobile data.", "update", -1);
        is(json!({"newest": "2.9.0", "skip": "2.9.0"}), "good", "Staying on the version that works | The newest patches don't suit this phone, so Thurea waits for the next ones. Your YouTube keeps working.", "", -1);
        is(json!({"newest": "2.9.0", "failures": 2, "hours": 1, "error": "https://x: HTTP 403"}), "warn", "Update not finished yet | The download didn't come through. Your YouTube keeps working. Thurea tries again in about 2 hours.", "update", -1);
        is(json!({"newest": "2.9.0", "failures": 1, "hours": 0, "broken": true}), "warn", "Update not finished yet | The newest patches didn't work on this phone. Your YouTube keeps working. Thurea tries again tomorrow.", "update", -1);
        is(json!({"ours": false, "have": "", "failures": 1, "hours": 0, "error": "this phone has 90 MB of storage free"}), "warn", "YouTube isn't ready yet | The phone needs more free storage (Settings → Storage). Thurea tries again within an hour.", "update", -1);
        is(json!({"ours": false, "have": "", "newest": "", "error": "! Couldn't patch YouTube: Thurea isn't the device owner"}), "warn", "YouTube isn't ready yet | Finish setting Thurea up on this phone first: it can't install apps yet.", "update", -1);
        is(json!({"ours": false, "have": ""}), "idle", " | ", "", -1);
        assert_eq!(card("x")["tone"], "idle");
    }

    #[test]
    fn crashes() {
        assert_eq!(crashed(0, true, true), "back");
        assert_eq!(crashed(6, true, false), "back");
        assert_eq!(crashed(0, false, true), "official");
        assert_eq!(crashed(0, false, false), "tell");
        assert_eq!(crashed(7, true, true), "tell");
        assert_eq!(crashed(-1, true, true), "tell");      // the clock was changed
    }

    #[test]
    fn app_versions() {
        let v: Vec<String> = ["20.47.62", "21.50.524", "21.49.128", "x", "21.16.256", "20.13.41", "21.50.524"].map(String::from).to_vec();
        assert_eq!(candidates(&v, ""), ["21.50.524", "21.49.128", "21.16.256", "20.47.62"]);
        assert_eq!(candidates(&v, "21.49.128"), ["21.50.524", "21.49.128"]);
        assert_eq!(candidates(&v, "22.1.0"), ["21.50.524", "21.49.128", "21.16.256", "20.47.62"]);
        assert!(candidates(&[], "").is_empty());
    }

    #[test]
    fn downloads() {
        assert_eq!(download("morphe-patches", "2.8.0"), "https://github.com/MorpheApp/morphe-patches/releases/download/v2.8.0/patches-2.8.0.mpp");
        assert_eq!(download("morphe-manager", "2.13.0"), "https://github.com/MorpheApp/morphe-manager/releases/download/v2.13.0/morphe-manager-2.13.0.apk");
        assert_eq!(download("revanced-manager", "2.6.0"), "https://github.com/ReVanced/revanced-manager/releases/download/v2.6.0/revanced-manager-2.6.0.apk");
        assert_eq!(download("morphe-patches", "../x"), "");
        assert_eq!(download("else", "1.0"), "");
    }
}
