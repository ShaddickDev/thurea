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
    let wait = match failures {
        i32::MIN..=0 => 0,
        _ if broken => 24,
        1 => 1,
        2 => 3,
        3 => 6,
        4 => 12,
        _ => 24,
    };
    hours >= wait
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
