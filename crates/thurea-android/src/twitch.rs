//! Patching Twitch on the phone: which ReVanced patches release to use, whether its signature is
//! ReVanced's own, which Twitch version to patch, and whether a Twitch APK is signed by Twitch.
//!
//! Java does the downloads, runs the patcher and installs the result; every decision about what
//! to trust is made here, so it is the same code the tests run.
//!
//! Trust:
//! - The patches come from ReVanced's own API (`api.revanced.app/v5/patches`: GitHub has blocked
//!   their repository) with a detached OpenPGP signature. It must be made by ReVanced's key,
//!   whose primary key is pinned by fingerprint in [`REVANCED_PRIMARY`]. ReVanced adds signing
//!   subkeys over time, so Java also fetches the current key (`/v5/patches/keys`): it counts only
//!   if its primary key is the pinned one, and only subkeys that primary key has bound are used.
//!   A copy of the key is built in ([`REVANCED_KEY`]) for when that fetch fails.
//! - The Twitch APK can come from anywhere (it's fetched from APKMirror): it is used only if its
//!   signing certificate is Twitch's own, pinned in [`TWITCH_CERTS`]. APK signatures cover the
//!   whole file, so a mirror can't change a byte of it without that check failing.

use pgp::composed::{Deserializable, DetachedSignature, SignedPublicKey};
use pgp::types::KeyDetails;
use serde_json::{json, Value};
use std::cmp::Ordering;

/// Twitch's package. ReVanced's Twitch keeps it (no rename), so the patched app replaces the
/// official one.
pub const PACKAGE: &str = "tv.twitch.android.app";

/// ReVanced's API: where the latest patches release, its signature and ReVanced's key are read.
pub const API: &str = "https://api.revanced.app/v5/";

/// Fingerprint of ReVanced's primary key ("ReVanced <contact@revanced.app>", ed25519, 2023).
/// Read from api.revanced.app and confirmed against keyserver.ubuntu.com.
pub const REVANCED_PRIMARY: &str = "A7835DFCACA14BDA3CD6EDD3633C6920FBE6A2FF";

/// ReVanced's public key as api.revanced.app served it when this Thurea was built.
pub const REVANCED_KEY: &str = include_str!("../keys/revanced-patches.asc");

/// SHA-256 of Twitch's APK signing certificate (self-signed, O=Twitch, valid 2015-2040; the
/// same on every release checked, 24.8.0 to 31.0.1).
pub const TWITCH_CERTS: &[&str] = &["1338f9b049893cc70b78432a177582f90bd4bc6296ea4ed35bcc7df59687ac53"];

/// A plain version number ("25.3.0"): it goes into download addresses and file names.
fn plain(v: &str) -> bool {
    !v.is_empty() && v.len() <= 32 && v.chars().all(|c| c.is_ascii_digit() || c == '.') && !v.starts_with('.') && !v.contains("..")
}

/// `{"tag", "rvp", "asc"}` from ReVanced's `/v5/patches` answer: the version without its "v",
/// and where the patches and their signature download from (only from ReVanced's API).
/// `{}` for anything else.
pub fn patches_release(body: &str) -> Value {
    let Ok(r) = serde_json::from_str::<Value>(body) else { return json!({}) };
    let Some(tag) = r["version"].as_str() else { return json!({}) };
    let tag = tag.strip_prefix('v').unwrap_or(tag);
    let (Some(rvp), Some(asc)) = (r["download_url"].as_str(), r["signature_download_url"].as_str()) else { return json!({}) };
    let ours = |u: &str| u.starts_with(API) && !u[API.len()..].contains(['"', '\\', '?', '#', '@']) && !u.contains("..");
    if !plain(tag) || !ours(rvp) || !ours(asc) {
        return json!({});
    }
    json!({"tag": tag, "rvp": rvp, "asc": asc})
}

/// ReVanced's key from a `/v5/patches/keys` answer (`{"patches_public_key": "<armored>"}`), if its
/// primary key is the pinned one and it is otherwise valid; else the built-in copy.
pub fn current_key(keys_body: &str) -> SignedPublicKey {
    let fetched = serde_json::from_str::<Value>(keys_body)
        .ok()
        .and_then(|v| v["patches_public_key"].as_str().map(str::to_string))
        .and_then(|k| pinned_key(&k, REVANCED_PRIMARY).ok());
    fetched.unwrap_or_else(|| pinned_key(REVANCED_KEY, REVANCED_PRIMARY).expect("built-in ReVanced key"))
}

/// `key` (armored) if its primary key has fingerprint `primary` and its bindings are valid.
pub fn pinned_key(key: &str, primary: &str) -> Result<SignedPublicKey, String> {
    let (key, _) = SignedPublicKey::from_string(key).map_err(|e| format!("the key can't be read: {e}"))?;
    if !format!("{:X}", key.primary_key.fingerprint()).eq_ignore_ascii_case(primary) {
        return Err("the key isn't the pinned key".into());
    }
    key.verify_bindings().map_err(|e| format!("the key isn't valid: {e}"))?;
    Ok(key)
}

/// Is `sig` (a detached signature, binary or armored) a valid signature over `data` by `key` or
/// one of the subkeys it has bound? Err says why not.
pub fn verify_with(key: &SignedPublicKey, data: &[u8], sig: &[u8]) -> Result<(), String> {
    let (sig, _) = DetachedSignature::from_reader_single(sig).map_err(|_| "the signature file isn't an OpenPGP signature".to_string())?;
    if sig.verify(&key.primary_key, data).is_ok() {
        return Ok(());
    }
    for sub in &key.public_subkeys {
        if sub.verify_bindings(&key.primary_key).is_ok() && sig.verify(&sub.key, data).is_ok() {
            return Ok(());
        }
    }
    Err("the signature isn't ReVanced's".into())
}

/// Are the patches at `rvp` signed by ReVanced? `sig`: the downloaded signature file;
/// `keys_body`: the `/v5/patches/keys` answer ("" if it couldn't be fetched).
pub fn verify_patches(rvp: &str, sig: &str, keys_body: &str) -> Result<(), String> {
    let data = std::fs::read(rvp).map_err(|e| format!("can't read the patches: {e}"))?;
    let sig = std::fs::read(sig).map_err(|e| format!("can't read the signature: {e}"))?;
    verify_with(&current_key(keys_body), &data, &sig)
}

/// Where ReVanced Manager's releases download from. Thurea never installs Manager: it runs the
/// patcher that Manager carries (the patcher has no release of its own any more).
pub const MANAGER_DOWNLOADS: &str = "https://github.com/ReVanced/revanced-manager/releases/download/";

/// SHA-256 of ReVanced Manager's APK signing certificate (O=ReVanced, CN=ReVanced Manager,
/// self-signed, valid 2022-2050), as read from Manager 2.6.0.
pub const MANAGER_CERTS: &[&str] = &["b6362c6ea7888efd15c0800f480786ad0f5b133b4f84e12d46afba5f9eac1223"];

/// `{"tag", "apk", "asc"}` from ReVanced's `/v5/manager` answer: only Manager's own GitHub
/// release file (`revanced-manager-<tag>.apk`) and its ReVanced signature (`.apk.asc`). `{}` else.
pub fn manager_release(body: &str) -> Value {
    let Ok(r) = serde_json::from_str::<Value>(body) else { return json!({}) };
    let Some(tag) = r["version"].as_str() else { return json!({}) };
    let tag = tag.strip_prefix('v').unwrap_or(tag);
    if !plain(tag) {
        return json!({});
    }
    let apk = format!("{MANAGER_DOWNLOADS}v{tag}/revanced-manager-{tag}.apk");
    if r["download_url"].as_str() != Some(apk.as_str()) {
        return json!({});
    }
    json!({"tag": tag, "apk": apk, "asc": format!("{apk}.asc")})
}

/// Is a file signed by ReVanced (patches or Manager)? `sig`: the detached signature file;
/// `keys_body`: the `/v5/patches/keys` answer ("" if it couldn't be fetched).
pub fn verify_revanced(file: &str, sig: &str, keys_body: &str) -> Result<(), String> {
    verify_patches(file, sig, keys_body)
}

/// Is an APK signed by ReVanced Manager's key? `certs_json` as for [`genuine_twitch`].
pub fn genuine_manager(certs_json: &str) -> bool {
    let certs: Vec<String> = serde_json::from_str(certs_json).unwrap_or_default();
    cert_in(&certs, MANAGER_CERTS)
}

// ── APKMirror (where the official Twitch comes from; its signature is what's trusted) ──

/// Twitch's pages on APKMirror.
pub const APKMIRROR: &str = "https://www.apkmirror.com";
const TWITCH_PAGES: &str = "/apk/twitch-interactive-inc/twitch/";

/// The names APKMirror has given Twitch's releases over the years, newest first: 25.3.0 is
/// "twitch-live-streaming-25-3-0", 16.9.1 (the version ReVanced's patches name) "twitch-16-9-1".
const RELEASE_NAMES: &[&str] = &["twitch-live-streaming-", "twitch-", "twitch-live-game-streaming-"];

/// "25.3.0" → "25-3-0", as the version appears in APKMirror's addresses.
fn dashed(version: &str) -> String {
    version.replace('.', "-")
}

/// The pages Twitch `version` may have on APKMirror, one per line, to try in turn (the others
/// don't exist). "" if it isn't a plain version number.
pub fn apkmirror_release(version: &str) -> String {
    if !plain(version) {
        return String::new();
    }
    let v = dashed(version);
    RELEASE_NAMES.iter().map(|n| format!("{APKMIRROR}{TWITCH_PAGES}{n}{v}-release/")).collect::<Vec<_>>().join("\n")
}

/// Is `name` APKMirror's name for something of Twitch `v` (dashed): "twitch…-<v>", or
/// "twitch…-<v>-<n>" for a second upload? "…-16-9-10" isn't 16.9.1.
fn names_version(name: &str, v: &str) -> bool {
    if !name.starts_with("twitch") {
        return false;
    }
    let end = format!("-{v}");
    name.ends_with(&end)
        || name.rsplit_once('-').is_some_and(|(head, n)| head.ends_with(&end) && !n.is_empty() && n.len() <= 2 && n.chars().all(|c| c.is_ascii_digit()))
}

/// The value of every `href="…"` in `html`, `&amp;` decoded.
pub(crate) fn hrefs(html: &str) -> impl Iterator<Item = String> + '_ {
    html.split("href=\"").skip(1).filter_map(|s| s.split('"').next()).map(|h| h.replace("&amp;", "&"))
}

/// Only these characters appear in the addresses Thurea follows.
pub(crate) fn tidy(path: &str) -> bool {
    !path.is_empty() && path.chars().all(|c| c.is_ascii_alphanumeric() || "/-_.?=&".contains(c)) && !path.contains("..")
}

pub(crate) fn hex40(s: &str) -> bool {
    s.len() == 40 && s.chars().all(|c| c.is_ascii_hexdigit())
}

/// From the release page of `version`: its first download variant (a bundle of the base APK and
/// its splits; Thurea keeps the ones the phone needs). Only the variants table is read, not the
/// lists of other releases around it. "" if there is none.
pub fn apkmirror_variant(html: &str, version: &str) -> String {
    let Some(start) = html.find("variants-table") else { return String::new() };
    let table = &html[start..];
    let table = &table[..table.find("listWidget").unwrap_or(table.len())];
    let v = dashed(version);
    hrefs(table)
        .find(|h| {
            // <pages><release>-release/<variant>-android-apk-download/, both naming `version`
            let Some(rest) = h.strip_prefix(TWITCH_PAGES) else { return false };
            let Some((release, variant)) = rest.split_once("-release/") else { return false };
            let Some(variant) = variant.strip_suffix("-android-apk-download/") else { return false };
            tidy(h) && !variant.contains('/') && names_version(release, &v) && names_version(variant, &v)
        })
        .map(|h| format!("{APKMIRROR}{h}"))
        .unwrap_or_default()
}

/// From a variant page (`variant`: its address): the download button's page,
/// `<variant>download/?key=<40 hex>` (plain APKs add `&forcebaseapk=true`). "" if there is none.
pub fn apkmirror_key_page(html: &str, variant: &str) -> String {
    let Some(path) = variant.strip_prefix(APKMIRROR) else { return String::new() };
    let prefix = format!("{path}download/?key=");
    hrefs(html)
        .find(|h| h.strip_prefix(&prefix).map(|k| k.strip_suffix(FORCE_BASE).unwrap_or(k)).is_some_and(hex40))
        .map(|h| format!("{APKMIRROR}{h}"))
        .unwrap_or_default()
}

/// What APKMirror adds to the addresses of a plain APK's download.
const FORCE_BASE: &str = "&forcebaseapk=true";

/// From the download page: the file's address (`download.php?id=<n>&key=<40 hex>`, which
/// redirects to APKMirror's storage). "" if there is none.
pub fn apkmirror_file(html: &str) -> String {
    let Some(at) = html.find("id=\"download-link\"") else { return String::new() };
    let prefix = "/wp-content/themes/APKMirror/download.php?id=";
    hrefs(&html[at..])
        .next()
        .filter(|h| {
            h.strip_prefix(prefix).and_then(|r| r.split_once("&key=")).is_some_and(|(id, key)| {
                let key = key.strip_suffix(FORCE_BASE).unwrap_or(key);
                !id.is_empty() && id.chars().all(|c| c.is_ascii_digit()) && hex40(key)
            })
        })
        .map(|h| format!("{APKMIRROR}{h}"))
        .unwrap_or_default()
}

/// Is one of `certs` (SHA-256 hex of an APK's signing certificates) one of `pinned`?
pub fn cert_in(certs: &[String], pinned: &[&str]) -> bool {
    certs.iter().any(|c| pinned.iter().any(|p| c.trim().eq_ignore_ascii_case(p)))
}

/// Is an APK signed by Twitch? `certs_json`: its signing certificates' SHA-256s, a JSON array.
pub fn genuine_twitch(certs_json: &str) -> bool {
    let certs: Vec<String> = serde_json::from_str(certs_json).unwrap_or_default();
    cert_in(&certs, TWITCH_CERTS)
}

/// The newest of `versions` that is a plain version number.
pub fn newest(versions: &[String]) -> Option<String> {
    versions.iter().filter(|v| plain(v)).max_by(|a, b| crate::update::compare(a, b)).cloned()
}

/// What to do about the patched Twitch.
///
/// `have`: what Thurea has patched and pinned now, `{"patches", "twitch"}` (empty strings, or `{}`,
/// when nothing is). `tag`: the newest verified patches release. `compatible`: the Twitch
/// versions those patches name, a JSON array (from the patcher).
///
/// `{"action":"current","note"}`, `{"action":"error","note"}`, or
/// `{"action":"patch","patches","twitch","versions","fresh"}` (`versions` as in `morphe::plan`): patch Twitch `twitch` with patches `patches`;
/// `fresh` when it would be older than the installed Twitch (Android can't install an older
/// version on top, so the old one is removed first and Twitch asks you to sign in again).
pub fn plan(have: &str, tag: &str, compatible: &str) -> Value {
    let have: Value = serde_json::from_str(have).unwrap_or_default();
    let (have_patches, have_twitch) = (have["patches"].as_str().unwrap_or(""), have["twitch"].as_str().unwrap_or(""));
    if !plain(tag) {
        return json!({"action": "error", "note": "The patches release has no plain version number."});
    }
    let versions: Vec<String> = serde_json::from_str(compatible).unwrap_or_default();
    let versions = crate::upkeep::candidates(&versions, have_twitch);
    let Some(twitch) = versions.first() else {
        return json!({"action": "error", "note": format!("ReVanced patches {tag} don't name a Twitch version to patch.")});
    };
    if have_patches == tag && have_twitch == twitch {
        return json!({"action": "current", "note": format!("Twitch {twitch} is patched with ReVanced patches {tag}.")});
    }
    let fresh = !have_twitch.is_empty() && crate::update::compare(twitch, have_twitch) == Ordering::Less;
    json!({"action": "patch", "patches": tag, "twitch": twitch, "versions": versions, "fresh": fresh})
}

#[cfg(test)]
mod tests {
    use super::*;

    // A throwaway key and signatures made with gpg for these tests only (keys/test/).
    const TEST_KEY: &str = include_str!("../keys/test/key.asc");
    const TEST_DATA: &[u8] = include_bytes!("../keys/test/data.rvp");
    const TEST_SIG: &[u8] = include_bytes!("../keys/test/data.rvp.asc");
    const TEST_SIG_BINARY: &[u8] = include_bytes!("../keys/test/data.rvp.sig");
    const OTHER_SIG: &[u8] = include_bytes!("../keys/test/other.asc");

    fn test_key() -> SignedPublicKey {
        let (k, _) = SignedPublicKey::from_string(TEST_KEY).unwrap();
        pinned_key(TEST_KEY, &format!("{:X}", k.primary_key.fingerprint())).unwrap()
    }

    #[test]
    fn signatures() {
        let key = test_key();
        assert_eq!(verify_with(&key, TEST_DATA, TEST_SIG), Ok(()));
        // ReVanced's are binary, despite the .asc name.
        assert_eq!(verify_with(&key, TEST_DATA, TEST_SIG_BINARY), Ok(()));
        // Changed data, another key's signature, or no signature at all.
        let mut changed = TEST_DATA.to_vec();
        changed[0] ^= 1;
        assert!(verify_with(&key, &changed, TEST_SIG).is_err());
        assert!(verify_with(&key, &changed, TEST_SIG_BINARY).is_err());
        assert!(verify_with(&key, TEST_DATA, OTHER_SIG).is_err());
        assert!(verify_with(&key, TEST_DATA, b"").is_err());
        assert!(verify_with(&key, TEST_DATA, b"-----BEGIN PGP SIGNATURE-----\n\nnope\n-----END PGP SIGNATURE-----\n").is_err());
        // Signed by the test key, not ReVanced's.
        assert!(verify_with(&current_key(""), TEST_DATA, TEST_SIG).is_err());
    }

    #[test]
    fn revanced_key() {
        let key = pinned_key(REVANCED_KEY, REVANCED_PRIMARY).expect("the built-in key is ReVanced's");
        // The subkey that signed patches 6.2.1 (June 2026).
        assert!(key.public_subkeys.iter().any(|s| format!("{:X}", s.key.fingerprint()) == "61C079D8CD06B2B14B4A462F1EDEE52215B296C4"));
        // A key from the API counts only with the pinned primary key; otherwise the built-in one is used.
        let other = json!({"patches_public_key": TEST_KEY}).to_string();
        assert_eq!(current_key(&other).primary_key.fingerprint(), key.primary_key.fingerprint());
        assert_eq!(current_key("not json").primary_key.fingerprint(), key.primary_key.fingerprint());
        let same = json!({"patches_public_key": REVANCED_KEY}).to_string();
        assert_eq!(current_key(&same).public_subkeys.len(), key.public_subkeys.len());
        assert!(pinned_key(TEST_KEY, REVANCED_PRIMARY).is_err());
    }

    #[test]
    fn real_revanced_signature() {
        // ReVanced's signature on patches 6.2.1 (binary, from api.revanced.app/v5/patches.rvp.asc).
        let sig: &[u8] = include_bytes!("../keys/test/revanced-6.2.1.rvp.asc");
        let (d, _) = DetachedSignature::from_reader_single(sig).expect("a signature");
        let issuer = d.signature.issuer_fingerprint().into_iter().map(|f| format!("{f:X}")).collect::<Vec<_>>();
        assert_eq!(issuer, ["61C079D8CD06B2B14B4A462F1EDEE52215B296C4"]);
        // Not a signature over anything else.
        assert!(verify_with(&current_key(""), TEST_DATA, sig).is_err());
    }

    #[test]
    fn patches_releases() {
        let good = json!({"version": "v6.2.1", "created_at": "2026-06-02T18:30:00",
            "download_url": "https://api.revanced.app/v5/patches.rvp",
            "signature_download_url": "https://api.revanced.app/v5/patches.rvp.asc"});
        assert_eq!(
            patches_release(&good.to_string()),
            json!({"tag": "6.2.1", "rvp": "https://api.revanced.app/v5/patches.rvp", "asc": "https://api.revanced.app/v5/patches.rvp.asc"})
        );
        // Files from elsewhere, odd versions, missing parts.
        let mut bad = good.clone();
        bad["download_url"] = json!("https://example.com/v5/patches.rvp");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        let mut bad = good.clone();
        bad["signature_download_url"] = json!("https://api.revanced.app.example.com/x.asc");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        let mut bad = good.clone();
        bad["download_url"] = json!("https://api.revanced.app/v5/../x.rvp");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        let mut bad = good.clone();
        bad["version"] = json!("v6.2.1-dev.3");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        let mut bad = good.clone();
        bad.as_object_mut().unwrap().remove("signature_download_url");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        assert_eq!(patches_release("not json"), json!({}));
    }

    #[test]
    fn manager_releases() {
        let good = json!({"version": "v2.6.0", "created_at": "2026-04-26T13:06:02",
            "download_url": "https://github.com/ReVanced/revanced-manager/releases/download/v2.6.0/revanced-manager-2.6.0.apk"});
        assert_eq!(manager_release(&good.to_string()), json!({"tag": "2.6.0",
            "apk": "https://github.com/ReVanced/revanced-manager/releases/download/v2.6.0/revanced-manager-2.6.0.apk",
            "asc": "https://github.com/ReVanced/revanced-manager/releases/download/v2.6.0/revanced-manager-2.6.0.apk.asc"}));
        let mut bad = good.clone();
        bad["download_url"] = json!("https://example.com/revanced-manager-2.6.0.apk");
        assert_eq!(manager_release(&bad.to_string()), json!({}));
        let mut bad = good.clone();
        bad["version"] = json!("v2.7.0");
        assert_eq!(manager_release(&bad.to_string()), json!({}));
        assert_eq!(manager_release("{}"), json!({}));
        assert!(genuine_manager(&json!([MANAGER_CERTS[0]]).to_string()));
        assert!(!genuine_manager(&json!([TWITCH_CERTS[0]]).to_string()));
    }

    // Trimmed from APKMirror's real pages for Twitch 25.3.0 (November 2026).
    const REL: &str = r##"<link rel="canonical" href="https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/" />
<a type="button" class="accent_bg btn btn-flat downloadButton variantsButton  smooth-scroll" data-google-interstitial="false" href="#downloads">
<div class="table topmargin variants-table">
<div class="table-row headerFont">
<div class="table-cell rowheight addseparator expand pad dowrap-break-all">
<a class="accent_color" href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/twitch-live-streaming-25-3-0-android-apk-download/">
25.3.0                            </a>
<span class="apkm-badge success" data-apkm-tooltip="APK bundle with base APK and 11 splits">BUNDLE</span>
<span class="bubble p-static inlineBlock"><a href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/twitch-live-streaming-25-3-0-android-apk-download/#disqus_thread" data-disqus-identifier="10069792 http://www.apkmirror.com/?post_type=apps_post&amp;#038;p=10069792" title="View comments"></a></span>
</div></div></div>
<div class="listWidget">
<a class="fontBlack" href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-32-3-0_beta-release/">Twitch: Live Streaming 32.3.0_BETA</a>"##;
    const VARIANT: &str = r##"<a class="withoutripple accent_color" href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/">25.3.0</a>
<a rel="nofollow" class="accent_bg btn btn-flat downloadButton dqt" href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/twitch-live-streaming-25-3-0-android-apk-download/download/?key=61b959232cd731fa133ce472945d3a44ec80587a">
Download APK Bundle <br><span class="downloadButtonSubtitle">Base APK and 11 splits, 111.73 MB</span></a>
<span class="bubble "><a href="/apk/twitch-interactive-inc/twitch/twitch-live-streaming-31-0-1-release/twitch-live-streaming-31-0-1-android-apk-download/#disqus_thread"></a></span>"##;
    const DOWNLOAD: &str = r##"<script>var a = document.getElementById('download-link');</script>
<p class="notes" style="margin-left: 5px;">Your download will start immediately. If not, please click <span style="font-weight: 500;"><a id="download-link" rel="nofollow" data-google-interstitial="false" href="/wp-content/themes/APKMirror/download.php?id=10069792&amp;key=bb6d1396ddff1e3d5665e62d0616e3d6af82992b">here</a></span>.</p>"##;

    #[test]
    fn apkmirror() {
        let pages = apkmirror_release("25.3.0");
        let pages: Vec<&str> = pages.lines().collect();
        assert_eq!(pages, [
            "https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-live-streaming-25-3-0-release/",
            "https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-25-3-0-release/",
            "https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-live-game-streaming-25-3-0-release/",
        ]);
        let rel = pages[0];
        assert_eq!(apkmirror_release("25.3.0-beta"), "");
        let variant = apkmirror_variant(REL, "25.3.0");
        assert_eq!(variant, format!("{rel}twitch-live-streaming-25-3-0-android-apk-download/"));
        // Another version's page, or no variants table: nothing.
        assert_eq!(apkmirror_variant(REL, "32.3.0"), "");
        assert_eq!(apkmirror_variant(&REL.replace("variants-table", "x"), "25.3.0"), "");
        let key = apkmirror_key_page(VARIANT, &variant);
        assert_eq!(key, format!("{variant}download/?key=61b959232cd731fa133ce472945d3a44ec80587a"));
        assert_eq!(apkmirror_key_page(&VARIANT.replace("?key=61b9", "?key=zz"), &variant), "");
        assert_eq!(apkmirror_key_page(VARIANT, "https://example.com/x/"), "");
        assert_eq!(
            apkmirror_file(DOWNLOAD),
            "https://www.apkmirror.com/wp-content/themes/APKMirror/download.php?id=10069792&key=bb6d1396ddff1e3d5665e62d0616e3d6af82992b"
        );
        assert_eq!(apkmirror_file(&DOWNLOAD.replace("download.php?id=10069792", "download.php?id=x")), "");
        assert_eq!(apkmirror_file(&DOWNLOAD.replace("/wp-content", "https://evil.example/wp-content")), "");
        assert_eq!(apkmirror_file("<a href=\"/x\">"), "");
    }

    // Trimmed from APKMirror's real page for Twitch 16.9.1 (November 2026), the version ReVanced's
    // patches name: the release and its downloads have older names than 25.3.0's.
    const REL_16_9_1: &str = r##"<div class="table topmargin variants-table">
<div class="table-row headerFont">
<a class="accent_color" href="/apk/twitch-interactive-inc/twitch/twitch-16-9-1-release/twitch-live-game-streaming-16-9-1-android-apk-download/">
16.9.1                            </a>
<span class="apkm-badge success">BUNDLE</span>
</div>
<div class="table-row headerFont">
<a class="accent_color" href="/apk/twitch-interactive-inc/twitch/twitch-16-9-1-release/twitch-live-game-streaming-16-9-1-2-android-apk-download/">
16.9.1                            </a>
<span class="apkm-badge">APK</span>
</div></div>
<div class="listWidget">
<a class="fontBlack" href="/apk/twitch-interactive-inc/twitch/twitch-16-9-0-release/">Twitch 16.9.0</a>"##;

    #[test]
    fn apkmirror_older_names() {
        let pages = apkmirror_release("16.9.1");
        assert!(pages.lines().any(|p| p == "https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-16-9-1-release/"));
        // The bundle, the first of the variants.
        assert_eq!(
            apkmirror_variant(REL_16_9_1, "16.9.1"),
            "https://www.apkmirror.com/apk/twitch-interactive-inc/twitch/twitch-16-9-1-release/twitch-live-game-streaming-16-9-1-android-apk-download/"
        );
        // 16.9.1 isn't 16.9.10 or 6.9.1.
        assert_eq!(apkmirror_variant(&REL_16_9_1.replace("16-9-1", "16-9-10"), "16.9.1"), "");
        assert_eq!(apkmirror_variant(REL_16_9_1, "6.9.1"), "");
        // Only Twitch's pages, one level down.
        assert_eq!(apkmirror_variant(&REL_16_9_1.replace("/twitch/twitch-16", "/evil/twitch-16"), "16.9.1"), "");
        assert_eq!(apkmirror_variant(&REL_16_9_1.replace("-release/twitch-live", "-release/x/twitch-live"), "16.9.1"), "");
        assert!(names_version("twitch-live-game-streaming-16-9-1-2", "16-9-1"));
        assert!(!names_version("twitch-live-game-streaming-16-9-1-123", "16-9-1"));
        assert!(!names_version("youtube-16-9-1", "16-9-1"));
    }

    #[test]
    fn twitch_certs() {
        let twitch = TWITCH_CERTS[0];
        assert!(genuine_twitch(&json!([twitch.to_uppercase()]).to_string()));
        assert!(genuine_twitch(&json!(["00", twitch]).to_string()));
        assert!(!genuine_twitch(&json!(["0".repeat(64)]).to_string()));
        assert!(!genuine_twitch("[]"));
        assert!(!genuine_twitch("nope"));
    }

    #[test]
    fn plans() {
        let compat = r#"["16.9.1","25.3.0"]"#;
        assert_eq!(plan("{}", "6.2.1", compat), json!({"action": "patch", "patches": "6.2.1", "twitch": "25.3.0", "versions": ["25.3.0", "16.9.1"], "fresh": false}));
        assert_eq!(plan(r#"{"patches":"6.2.1","twitch":"25.3.0"}"#, "6.2.1", compat)["action"], "current");
        // New patches, same Twitch: patch again.
        assert_eq!(plan(r#"{"patches":"6.2.0","twitch":"25.3.0"}"#, "6.2.1", compat)["twitch"], "25.3.0");
        // Patches that only support an older Twitch than the installed one.
        assert_eq!(plan(r#"{"patches":"6.2.0","twitch":"31.0.1"}"#, "6.2.1", compat)["fresh"], true);
        assert_eq!(plan("{}", "6.2.1", "[]")["action"], "error");
        assert_eq!(plan("{}", "6.2.1", "null")["action"], "error");
        assert_eq!(plan("{}", "v6", compat)["action"], "error");
        assert_eq!(newest(&["25.10.0".into(), "25.9.0".into(), "x".into()]), Some("25.10.0".into()));
    }
}
