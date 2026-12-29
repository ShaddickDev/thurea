//! Patching YouTube and YouTube Music on the phone with Morphe's patches: whether a patches
//! bundle is signed by Morphe, whether Morphe Manager's APK (where the patcher comes from) and the
//! YouTube APKs are genuine, which app versions to patch, and the way through APKMirror.
//!
//! Java does the downloads, runs the patcher and installs the results; every decision about what
//! to trust is made here, so it is the same code the tests run.
//!
//! Trust:
//! - The patches (`patches-<v>.mpp`, from Morphe's GitHub releases) carry an Ed25519 signature
//!   in the zip's comment (`MorpheSig1 <key> <signature>`), over "MorpheSig1" and the SHA-256 of
//!   the archive with that comment taken off. The key must be Morphe's, pinned in [`MORPHE_KEY`];
//!   the key written in the comment is only compared with it.
//! - Morphe Manager's APK (Morphe's GitHub releases): Morphe doesn't publish the key of its
//!   `.asc` files, so the APK is trusted by its signing certificate, pinned in [`MANAGER_CERTS`]
//!   (the same certificate as MicroG-RE's). Thurea loads the patcher's classes from it and never
//!   installs it.
//! - YouTube and YouTube Music can come from anywhere (they're fetched from APKMirror): they're
//!   used only if signed by Google's certificates, pinned in [`App::certs`].

use base64::Engine;
use ed25519_dalek::{Signature, VerifyingKey};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::cmp::Ordering;
use std::io::{Read, Seek, SeekFrom};

/// Morphe's patches signing key (Ed25519, base64), as Morphe Manager pins it.
pub const MORPHE_KEY: &str = "g8Ys9leTu2yeixojeR35HrNkK6eOSLpA6nNIizRutqI=";

/// What the signature in a patches bundle's comment starts with, and what its message starts with.
const MAGIC: &str = "MorpheSig1";

/// Where Morphe's patches and Manager download from (their GitHub releases).
pub const PATCHES_DOWNLOADS: &str = "https://github.com/MorpheApp/morphe-patches/releases/download/";
pub const MANAGER_DOWNLOADS: &str = "https://github.com/MorpheApp/morphe-manager/releases/download/";

/// SHA-256 of Morphe Manager's signing certificate (also MicroG-RE's: Morphe signs both).
pub const MANAGER_CERTS: &[&str] = &["0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7"];

/// An app Thurea patches with Morphe.
pub struct App {
    /// Thurea's name for it (Pins: "youtube", "music").
    pub name: &'static str,
    /// The official package, which is what the patches name.
    pub package: &'static str,
    /// The patched app's package (Morphe renames it, so it sits next to the official one).
    pub patched: &'static str,
    /// SHA-256s of Google's signing certificates for it (as Morphe's patches pin them).
    pub certs: &'static [&'static str],
    /// Its pages on APKMirror, and the prefix of a release's name there.
    pub pages: &'static str,
    pub slug: &'static str,
}

pub const APPS: &[App] = &[
    App {
        name: "youtube",
        package: "com.google.android.youtube",
        patched: "app.morphe.android.youtube",
        certs: &[
            "3d7a1223019aa39d9ea0e3436ab7c0896bfb4fb679f4de5fe7c23f326c8f994a",
            "5aad2bee6db95d17e05a08d7d1e64c10a1511879154483916b6ae6c7fd9cb0c6",
        ],
        pages: "/apk/google-inc/youtube/",
        slug: "youtube",
    },
    App {
        name: "music",
        package: "com.google.android.apps.youtube.music",
        patched: "app.morphe.android.apps.youtube.music",
        certs: &[
            "6a2f65ec694a6a632acdcb5080912a565f903d4b8d83f0eb8e44fbdf2660d8e1",
            "a2a1ad7ba7f41dfca4514e2afeb90691719af6d0fdbed4b09bbf0ed897701ceb",
        ],
        pages: "/apk/google-inc/youtube-music/",
        slug: "youtube-music",
    },
];

pub fn app(name: &str) -> Option<&'static App> {
    APPS.iter().find(|a| a.name == name)
}

/// A plain version number ("21.30.216"): it goes into download addresses and file names.
fn plain(v: &str) -> bool {
    !v.is_empty() && v.len() <= 32 && v.chars().all(|c| c.is_ascii_digit() || c == '.') && !v.starts_with('.') && !v.contains("..")
}

// ── The patches bundle's signature ──

/// Is the patches bundle at `path` signed with Morphe's key? `Err` says why not.
pub fn verify_patches(path: &str) -> Result<(), String> {
    verify_with(path, MORPHE_KEY)
}

/// As [`verify_patches`], with the key `key` (base64 Ed25519 public key).
pub fn verify_with(path: &str, key: &str) -> Result<(), String> {
    let (comment, digest) = signed_digest(path)?;
    check(key, &comment, &digest)
}

/// A patches bundle's zip comment, and the SHA-256 of the archive as it was signed: up to its
/// comment, with the comment's length (the last 2 bytes of the zip's last record) set to 0.
fn signed_digest(path: &str) -> Result<(String, [u8; 32]), String> {
    let mut f = std::fs::File::open(path).map_err(|e| format!("can't open the patches: {e}"))?;
    let len = f.metadata().map_err(|e| e.to_string())?.len();
    // The end of a zip: its last record (22 bytes) and comment (at most 64 KiB).
    let tail_len = len.min(22 + 0xffff);
    f.seek(SeekFrom::Start(len - tail_len)).map_err(|e| e.to_string())?;
    let mut tail = vec![0; tail_len as usize];
    f.read_exact(&mut tail).map_err(|e| e.to_string())?;
    let eocd = (0..tail.len().saturating_sub(21))
        .rev()
        .find(|&i| tail[i..i + 4] == [0x50, 0x4b, 0x05, 0x06] && i + 22 + u16::from_le_bytes([tail[i + 20], tail[i + 21]]) as usize == tail.len())
        .ok_or("the patches aren't a zip")?;
    let comment = String::from_utf8_lossy(&tail[eocd + 22..]).into_owned();
    let mut h = Sha256::new();
    f.seek(SeekFrom::Start(0)).map_err(|e| e.to_string())?;
    std::io::copy(&mut (&mut f).take(len - tail_len + eocd as u64 + 20), &mut h).map_err(|e| e.to_string())?;
    h.update([0, 0]);
    Ok((comment, h.finalize().into()))
}

/// Does `comment` (`MorpheSig1 <key> <signature>`) hold a signature by `key` over "MorpheSig1"
/// and `digest`?
fn check(key: &str, comment: &str, digest: &[u8; 32]) -> Result<(), String> {
    let b64 = base64::engine::general_purpose::STANDARD;
    let key: [u8; 32] = b64.decode(key).ok().and_then(|k| k.try_into().ok()).ok_or("the pinned key can't be read")?;
    let key = VerifyingKey::from_bytes(&key).map_err(|_| "the pinned key isn't an Ed25519 key")?;
    let mut parts = comment.split_ascii_whitespace();
    let (Some(MAGIC), Some(signer), Some(sig), None) = (parts.next(), parts.next(), parts.next(), parts.next()) else {
        return Err("the patches carry no Morphe signature".into());
    };
    if b64.decode(signer).ok().as_deref() != Some(key.as_bytes().as_slice()) {
        return Err("the patches are signed with another key than Morphe's".into());
    }
    let sig: [u8; 64] = b64.decode(sig).ok().and_then(|s| s.try_into().ok()).ok_or("the patches' signature can't be read")?;
    let mut msg = MAGIC.as_bytes().to_vec();
    msg.extend_from_slice(digest);
    key.verify_strict(&msg, &Signature::from_bytes(&sig)).map_err(|_| "the patches' signature isn't Morphe's — not used".to_string())
}

// ── Releases ──

/// Morphe's API: where Morphe Manager reads the latest patches and Manager releases.
pub const API: &str = "https://api.morphe.software/v2/";

/// `{"tag", "url"}` from Morphe's `/v2/patches` answer: only a `patches-<tag>.mpp` from Morphe's
/// patches releases. (Its signature is inside the file; the `public_key` in the answer isn't
/// used: the key is pinned.) `{}` for anything else.
pub fn patches_release(body: &str) -> Value {
    release(body, PATCHES_DOWNLOADS, "patches-", ".mpp")
}

/// `{"tag", "url"}` from Morphe's `/v2/manager` answer: only `morphe-manager-<tag>.apk` from
/// Manager's own releases. `{}` for anything else.
pub fn manager_release(body: &str) -> Value {
    release(body, MANAGER_DOWNLOADS, "morphe-manager-", ".apk")
}

fn release(body: &str, downloads: &str, name: &str, ext: &str) -> Value {
    let Ok(r) = serde_json::from_str::<Value>(body) else { return json!({}) };
    let Some(version) = r["version"].as_str() else { return json!({}) };
    let tag = version.strip_prefix('v').unwrap_or(version);
    if !plain(tag) {
        return json!({});
    }
    let url = format!("{downloads}v{tag}/{name}{tag}{ext}");
    if r["download_url"].as_str() != Some(url.as_str()) {
        return json!({});
    }
    json!({"tag": tag, "url": url})
}

/// MicroG-RE's releases (Morphe's own; the patched apps sign in through it).
pub const MICROG_DOWNLOADS: &str = "https://github.com/MorpheApp/MicroG-RE/releases/download/";

/// `{"tag", "url"}` from GitHub's latest MicroG-RE release: the APK for the phone's first ABI
/// in `abis` (a JSON array, as Android lists them) with the usual launcher icon
/// (`microg-<tag>-icon-<abi>.apk`), else the one for every ABI (`microg-<tag>.apk`).
pub fn microg_release(body: &str, abis: &str) -> Value {
    let Ok(r) = serde_json::from_str::<Value>(body) else { return json!({}) };
    let Some(tag) = r["tag_name"].as_str() else { return json!({}) };
    if !plain(tag.strip_prefix('v').unwrap_or(tag)) || r["prerelease"].as_bool() == Some(true) {
        return json!({});
    }
    let version = tag.strip_prefix('v').unwrap_or(tag);
    let urls: Vec<&str> = r["assets"].as_array().into_iter().flatten().filter_map(|a| a["browser_download_url"].as_str()).collect();
    let abis: Vec<String> = serde_json::from_str(abis).unwrap_or_default();
    let base = format!("{MICROG_DOWNLOADS}{tag}/microg-{version}");
    let wanted = abis.iter().take(1).filter(|a| a.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')).map(|a| format!("{base}-icon-{a}.apk")).chain([format!("{base}.apk")]);
    for w in wanted {
        if urls.contains(&w.as_str()) {
            return json!({"tag": version, "url": w});
        }
    }
    json!({})
}

/// Is one of `certs` (SHA-256 hex of an APK's signing certificates, a JSON array) one of `pinned`?
fn signed_by(certs_json: &str, pinned: &[&str]) -> bool {
    let certs: Vec<String> = serde_json::from_str(certs_json).unwrap_or_default();
    certs.iter().any(|c| pinned.iter().any(|p| c.trim().eq_ignore_ascii_case(p)))
}

/// Is an APK signed by Morphe Manager's key?
pub fn genuine_manager(certs_json: &str) -> bool {
    signed_by(certs_json, MANAGER_CERTS)
}

/// Is an APK `app` ("youtube", "music") signed by Google?
pub fn genuine_app(name: &str, certs_json: &str) -> bool {
    app(name).is_some_and(|a| signed_by(certs_json, a.certs))
}

// ── APKMirror (where the official apps come from; their signature is what's trusted) ──

use crate::twitch::{hrefs, tidy, APKMIRROR};

/// "21.30.216" → "youtube-21-30-216", APKMirror's name for that release.
fn slug(app: &App, version: &str) -> String {
    format!("{}-{}", app.slug, version.replace('.', "-"))
}

/// The page of `app` `version` on APKMirror ("" if it isn't one of ours or a plain version).
pub fn apkmirror_release(name: &str, version: &str) -> String {
    match app(name) {
        Some(a) if plain(version) => format!("{APKMIRROR}{}{}-release/", a.pages, slug(a, version)),
        _ => String::new(),
    }
}

/// From the release page of `app` `version`: the plain APK (not a bundle) that fits this phone.
/// `phone`: the phone's ABIs, best first, as a JSON array, or `{"abis", "sdk", "dpi"}` with its
/// Android API level and screen density too. A variant that needs a newer Android than the phone
/// has is never picked (it wouldn't install). Among the rest, for one of those ABIs (or
/// "universal"/"noarch"), the first ABI wins, then "nodpi" (all screen sizes), then a density
/// range that holds the phone's, then any other. Only the variants table is read. "" if there is none.
pub fn apkmirror_variant(name: &str, html: &str, version: &str, phone: &str) -> String {
    let Some(app) = app(name) else { return String::new() };
    let Some(start) = html.find("variants-table") else { return String::new() };
    let table = &html[start..];
    let table = &table[..table.find("listWidget").unwrap_or(table.len())];
    let phone: Value = serde_json::from_str(phone).unwrap_or_default();
    let list = if phone.is_array() { &phone } else { &phone["abis"] };
    let abis: Vec<String> = list.as_array().into_iter().flatten().filter_map(|a| a.as_str().map(String::from)).collect();
    let (sdk, dpi_now) = (phone["sdk"].as_u64().unwrap_or(0), phone["dpi"].as_u64().unwrap_or(0));
    let s = slug(app, version);
    let prefix = format!("{}{s}-release/{s}", app.pages);
    let mut best: Option<((usize, u8), String)> = None;
    for row in table.split("class=\"table-row").skip(1) {
        if !row.contains("<span class=\"apkm-badge\">APK</span>") {
            continue;    // a bundle
        }
        let Some(href) = hrefs(row).find(|h| h.starts_with(&prefix) && h.ends_with("-android-apk-download/") && tidy(h)) else { continue };
        // The row's cells after the first: architecture, minimum Android, screen DPI.
        let cells: Vec<&str> = row.split("pad dowrap\">").skip(1).filter_map(|c| c.split('<').next()).map(str::trim).collect();
        let (Some(arch), Some(dpi)) = (cells.first(), cells.get(2)) else { continue };
        let rank = match abis.iter().position(|a| a == arch) {
            Some(i) => i,
            None if *arch == "universal" || *arch == "noarch" => abis.len(),
            None => continue,
        };
        if sdk > 0 && cells.get(1).and_then(|m| min_sdk(m)).is_some_and(|need| need > sdk) {
            continue;    // needs a newer Android than this phone's
        }
        let fit = if *dpi == "nodpi" {
            0
        } else if dpi_now == 0 || dpi_range(dpi).is_some_and(|(lo, hi)| (lo..=hi).contains(&dpi_now)) {
            1
        } else {
            2
        };
        let key = (rank, fit);
        if best.as_ref().is_none_or(|(k, _)| key < *k) {
            best = Some((key, format!("{APKMIRROR}{href}")));
        }
    }
    best.map(|(_, h)| h).unwrap_or_default()
}

/// APKMirror's "Android 8.0+", "Android 12L+": the API level it needs (None if it can't be read).
fn min_sdk(cell: &str) -> Option<u64> {
    let v = cell.strip_prefix("Android ")?.strip_suffix('+')?;
    Some(match v {
        "5.0" => 21,
        "5.1" => 22,
        "6.0" => 23,
        "7.0" => 24,
        "7.1" => 25,
        "8.0" => 26,
        "8.1" => 27,
        "9.0" | "9" => 28,
        "12L" => 32,
        _ => {
            let major: u64 = v.split('.').next()?.parse().ok()?;
            match major {
                10..=12 => major + 19,
                13.. => major + 20,
                _ => return None,
            }
        }
    })
}

/// APKMirror's "120-480dpi" or "480dpi": the densities a variant is for.
fn dpi_range(cell: &str) -> Option<(u64, u64)> {
    let d = cell.strip_suffix("dpi")?;
    match d.split_once('-') {
        Some((lo, hi)) => Some((lo.parse().ok()?, hi.parse().ok()?)),
        None => d.parse().ok().map(|n| (n, n)),
    }
}

// ── When Morphe's newest doesn't work ──

/// The patches and Manager (patcher) versions to try, in order: `[{"patches","manager"}]`.
///
/// `patches`, `manager`: Morphe's newest ("" if they couldn't be read). `good_*`: the last pair
/// that made a working build here, still on the phone ("" if none). `skip`: a patches release that
/// made a build that didn't work. `ours`: this phone has a patched app from Thurea already; then
/// older patches have nothing to add, and the app simply stays as it is.
pub fn attempts(patches: &str, manager: &str, good_patches: &str, good_manager: &str, skip: &str, ours: bool) -> Value {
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

/// A patched app keeps crashing, `days` after it was installed. In its first week the build is to
/// blame: "back" to the previous one, or to the "official" app if there is none. After that
/// something else is likelier, and going back loses downloads: "tell" the owner.
pub fn crashed(days: i64, has_previous: bool) -> &'static str {
    match (days, has_previous) {
        (0..=6, true) => "back",
        (0..=6, false) => "official",
        _ => "tell",
    }
}

// ── Which version ──

/// What to do about patched `app`.
///
/// `have`: what Thurea has patched and pinned now, `{"patches", "version"}` (`{}` when nothing
/// is). `tag`: the newest verified patches release. `targets`: the versions the patches name for
/// the app, as the patcher reads them: `[{"version", "experimental"}]`.
///
/// `{"action":"current","note"}`, `{"action":"error","note"}`, or
/// `{"action":"patch","patches","version","fresh"}`: patch `version` (the newest non-experimental
/// one) with patches `patches`; `fresh` when it is older than the one installed (Android can't
/// install an older version on top, so the old one is removed first).
pub fn plan(name: &str, have: &str, tag: &str, targets: &str) -> Value {
    let Some(app) = app(name) else { return json!({"action": "error", "note": "Not an app Thurea patches with Morphe."}) };
    let label = if app.name == "music" { "YouTube Music" } else { "YouTube" };
    let have: Value = serde_json::from_str(have).unwrap_or_default();
    let (have_patches, have_version) = (have["patches"].as_str().unwrap_or(""), have["version"].as_str().unwrap_or(""));
    if !plain(tag) {
        return json!({"action": "error", "note": "The patches release has no plain version number."});
    }
    let targets: Vec<Value> = serde_json::from_str(targets).unwrap_or_default();
    let stable = targets
        .iter()
        .filter(|t| t["experimental"].as_bool() != Some(true))
        .filter_map(|t| t["version"].as_str())
        .filter(|v| plain(v))
        .max_by(|a, b| crate::update::compare(a, b));
    let Some(version) = stable else {
        return json!({"action": "error", "note": format!("Morphe's patches {tag} don't name a {label} version to patch.")});
    };
    if have_patches == tag && have_version == version {
        return json!({"action": "current", "note": format!("{label} {version} is patched with Morphe's patches {tag}.")});
    }
    let fresh = !have_version.is_empty() && crate::update::compare(version, have_version) == Ordering::Less;
    json!({"action": "patch", "patches": tag, "version": version, "fresh": fresh})
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::twitch::{apkmirror_file, apkmirror_key_page};
    use ed25519_dalek::{Signer, SigningKey};

    /// The comment of Morphe's patches-2.4.0.mpp, and the SHA-256 of that file as it was signed.
    const REAL_COMMENT: &str = "MorpheSig1 g8Ys9leTu2yeixojeR35HrNkK6eOSLpA6nNIizRutqI= kbzINWbrKauz+eitQM9i2HdBcRt7RpNgsRXbc+wY8aepORtiqJZ1bvUTNdMaE85xSAW1ZIWunre2TYfbwlF7Dg==";
    const REAL_DIGEST: &str = "643a0493ba3b1055ce51339817fbebc120976a0b74b79ebae4378090d9812a23";

    fn unhex(h: &str) -> [u8; 32] {
        let v: Vec<u8> = (0..h.len()).step_by(2).map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap()).collect();
        v.try_into().unwrap()
    }

    #[test]
    fn real_morphe_signature() {
        let digest = unhex(REAL_DIGEST);
        assert_eq!(check(MORPHE_KEY, REAL_COMMENT, &digest), Ok(()));
        let mut other = digest;
        other[0] ^= 1;
        assert!(check(MORPHE_KEY, REAL_COMMENT, &other).is_err());
        assert!(check(MORPHE_KEY, "", &digest).is_err());
        assert!(check(MORPHE_KEY, &REAL_COMMENT.replace("MorpheSig1", "MorpheSig2"), &digest).is_err());
    }

    /// A zip (just its last record) with `body` before it and `comment`.
    fn zip(body: &[u8], comment: &[u8]) -> Vec<u8> {
        let mut z = body.to_vec();
        z.extend_from_slice(&[0x50, 0x4b, 0x05, 0x06]);
        z.extend_from_slice(&[0; 16]);
        z.extend_from_slice(&(comment.len() as u16).to_le_bytes());
        z.extend_from_slice(comment);
        z
    }

    /// `body` as a zip signed the way Morphe signs its patches, by `key`.
    fn signed(body: &[u8], key: &SigningKey) -> Vec<u8> {
        let unsigned = zip(body, b"");
        let mut msg = MAGIC.as_bytes().to_vec();
        msg.extend_from_slice(&Sha256::digest(&unsigned));
        let b64 = base64::engine::general_purpose::STANDARD;
        let comment = format!("{MAGIC} {} {}", b64.encode(key.verifying_key().as_bytes()), b64.encode(key.sign(&msg).to_bytes()));
        zip(body, comment.as_bytes())
    }

    fn write(name: &str, data: &[u8]) -> String {
        let p = std::env::temp_dir().join(format!("thurea-morphe-{}-{name}", std::process::id()));
        std::fs::write(&p, data).unwrap();
        p.to_string_lossy().into_owned()
    }

    #[test]
    fn bundle_signatures() {
        let key = SigningKey::from_bytes(&[7; 32]);
        let pubkey = base64::engine::general_purpose::STANDARD.encode(key.verifying_key().as_bytes());
        let body = b"PK\x03\x04 the patches, and a fake end PK\x05\x06 inside them".repeat(500);
        let good = write("good.mpp", &signed(&body, &key));
        assert_eq!(verify_with(&good, &pubkey), Ok(()));
        // Not Morphe's key.
        assert!(verify_patches(&good).is_err());
        // A changed byte.
        let mut bad = signed(&body, &key);
        bad[10] ^= 1;
        assert!(verify_with(&write("changed.mpp", &bad), &pubkey).is_err());
        // Signed by another key that also names itself in the comment.
        let other = SigningKey::from_bytes(&[8; 32]);
        assert!(verify_with(&write("other.mpp", &signed(&body, &other)), &pubkey).is_err());
        // No signature, not a zip, no file.
        assert!(verify_with(&write("plain.mpp", &zip(&body, b"")), &pubkey).is_err());
        assert!(verify_with(&write("text.mpp", b"hello"), &pubkey).is_err());
        assert!(verify_with("/nonexistent/patches.mpp", &pubkey).is_err());
        // Bytes after the comment.
        let mut extra = signed(&body, &key);
        extra.push(0);
        assert!(verify_with(&write("extra.mpp", &extra), &pubkey).is_err());
    }

    #[test]
    fn releases() {
        let patches = json!({"created_at": "2026-11-26T08:11:50",
            "download_url": "https://github.com/MorpheApp/morphe-patches/releases/download/v2.4.0/patches-2.4.0.mpp",
            "signature_download_url": "", "version": "2.4.0", "public_key": MORPHE_KEY});
        assert_eq!(
            patches_release(&patches.to_string()),
            json!({"tag": "2.4.0", "url": "https://github.com/MorpheApp/morphe-patches/releases/download/v2.4.0/patches-2.4.0.mpp"})
        );
        let mut bad = patches.clone();
        bad["download_url"] = json!("https://example.com/patches-2.4.0.mpp");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        let mut bad = patches.clone();
        bad["version"] = json!("2.5.0-dev.3");
        assert_eq!(patches_release(&bad.to_string()), json!({}));
        assert_eq!(patches_release("nope"), json!({}));

        let manager = json!({"download_url": "https://github.com/MorpheApp/morphe-manager/releases/download/v2.8.0/morphe-manager-2.8.0.apk",
            "signature_download_url": "https://github.com/MorpheApp/morphe-manager/releases/download/v2.8.0/morphe-manager-2.8.0.apk.asc",
            "version": "2.8.0"});
        assert_eq!(
            manager_release(&manager.to_string()),
            json!({"tag": "2.8.0", "url": "https://github.com/MorpheApp/morphe-manager/releases/download/v2.8.0/morphe-manager-2.8.0.apk"})
        );
        // Patches aren't a Manager, nor the other way round.
        assert_eq!(manager_release(&patches.to_string()), json!({}));
        assert_eq!(patches_release(&manager.to_string()), json!({}));
    }

    #[test]
    fn what_to_try() {
        let pairs = |v: Value| -> Vec<String> { v.as_array().unwrap().iter().map(|t| format!("{}+{}", t["patches"].as_str().unwrap(), t["manager"].as_str().unwrap())).collect() };
        // Nothing has worked here yet: only the newest.
        assert_eq!(pairs(attempts("2.5.0", "2.11.0", "", "", "", false)), ["2.5.0+2.11.0"]);
        // A new patcher may be what broke: the newest patches with the old one, then the old pair.
        assert_eq!(pairs(attempts("2.5.0", "2.11.0", "2.4.0", "2.10.2", "", false)), ["2.5.0+2.11.0", "2.5.0+2.10.2", "2.4.0+2.10.2"]);
        // With a patched app in place, older patches aren't an update.
        assert_eq!(pairs(attempts("2.5.0", "2.11.0", "2.4.0", "2.10.2", "", true)), ["2.5.0+2.11.0", "2.5.0+2.10.2"]);
        // The same versions aren't tried twice.
        assert_eq!(pairs(attempts("2.5.0", "2.10.2", "2.5.0", "2.10.2", "", false)), ["2.5.0+2.10.2"]);
        // Patches that made a crashing build are left out.
        assert_eq!(pairs(attempts("2.5.0", "2.11.0", "2.4.0", "2.10.2", "2.5.0", false)), ["2.4.0+2.10.2"]);
        assert!(pairs(attempts("2.5.0", "2.11.0", "", "", "2.5.0", false)).is_empty());
        // Morphe can't be reached: what worked before.
        assert_eq!(pairs(attempts("", "", "2.4.0", "2.10.2", "", false)), ["2.4.0+2.10.2"]);
        assert!(pairs(attempts("", "", "2.4.0", "2.10.2", "", true)).is_empty());
    }

    #[test]
    fn crashes() {
        assert_eq!(crashed(0, true), "back");
        assert_eq!(crashed(6, true), "back");
        assert_eq!(crashed(0, false), "official");
        assert_eq!(crashed(7, true), "tell");
        assert_eq!(crashed(30, false), "tell");
        assert_eq!(crashed(-1, true), "tell");      // the clock was changed
    }

    #[test]
    fn microg_releases() {
        let d = "https://github.com/MorpheApp/MicroG-RE/releases/download/7.4.0/";
        let names = ["microg-7.4.0-icon-arm64-v8a.apk", "microg-7.4.0-icon-armeabi-v7a.apk", "microg-7.4.0-noicon-arm64-v8a.apk", "microg-7.4.0.apk"];
        let body = json!({"tag_name": "7.4.0", "prerelease": false,
            "assets": names.iter().map(|n| json!({"name": n, "browser_download_url": format!("{d}{n}")})).collect::<Vec<_>>()}).to_string();
        assert_eq!(microg_release(&body, r#"["arm64-v8a","armeabi-v7a","armeabi"]"#), json!({"tag": "7.4.0", "url": format!("{d}microg-7.4.0-icon-arm64-v8a.apk")}));
        assert_eq!(microg_release(&body, r#"["armeabi-v7a","armeabi"]"#), json!({"tag": "7.4.0", "url": format!("{d}microg-7.4.0-icon-armeabi-v7a.apk")}));
        assert_eq!(microg_release(&body, r#"["x86_64"]"#), json!({"tag": "7.4.0", "url": format!("{d}microg-7.4.0.apk")}));
        assert_eq!(microg_release(&body, "[]"), json!({"tag": "7.4.0", "url": format!("{d}microg-7.4.0.apk")}));
        let elsewhere = body.replace("github.com/MorpheApp", "github.com/someone");
        assert_eq!(microg_release(&elsewhere, "[]"), json!({}));
    }

    #[test]
    fn certs() {
        assert!(genuine_manager(r#"["0B6C9515AFB195FAC59601696BA0A7907A0B217CCF720B43148427CCF64343E7"]"#));
        assert!(!genuine_manager(r#"["1338f9b049893cc70b78432a177582f90bd4bc6296ea4ed35bcc7df59687ac53"]"#));
        assert!(genuine_app("youtube", r#"["3d7a1223019aa39d9ea0e3436ab7c0896bfb4fb679f4de5fe7c23f326c8f994a"]"#));
        assert!(genuine_app("music", r#"["a2a1ad7ba7f41dfca4514e2afeb90691719af6d0fdbed4b09bbf0ed897701ceb"]"#));
        // YouTube Music's certificate doesn't make YouTube, and nothing makes anything else.
        assert!(!genuine_app("youtube", r#"["a2a1ad7ba7f41dfca4514e2afeb90691719af6d0fdbed4b09bbf0ed897701ceb"]"#));
        assert!(!genuine_app("twitch", r#"["3d7a1223019aa39d9ea0e3436ab7c0896bfb4fb679f4de5fe7c23f326c8f994a"]"#));
        assert!(!genuine_app("youtube", "[]"));
        assert!(!genuine_app("youtube", "nope"));
    }

    #[test]
    fn apkmirror() {
        let yt = include_str!("../testdata/apkmirror-youtube.html");
        let music = include_str!("../testdata/apkmirror-music.html");
        assert_eq!(apkmirror_release("youtube", "21.30.216"), "https://www.apkmirror.com/apk/google-inc/youtube/youtube-21-30-216-release/");
        assert_eq!(apkmirror_release("music", "9.30.53"), "https://www.apkmirror.com/apk/google-inc/youtube-music/youtube-music-9-30-53-release/");
        assert_eq!(apkmirror_release("music", "9.30/../x"), "");
        assert_eq!(apkmirror_release("twitch", "1.0"), "");
        let arm64 = r#"["arm64-v8a","armeabi-v7a","armeabi"]"#;
        let arm32 = r#"["armeabi-v7a","armeabi"]"#;
        let yt_apk = "https://www.apkmirror.com/apk/google-inc/youtube/youtube-21-30-216-release/youtube-21-30-216-2-android-apk-download/";
        // YouTube has one plain APK, for every ABI and screen.
        assert_eq!(apkmirror_variant("youtube", yt, "21.30.216", arm64), yt_apk);
        assert_eq!(apkmirror_variant("youtube", yt, "21.30.216", r#"["x86_64"]"#), yt_apk);
        assert_eq!(apkmirror_variant("youtube", yt, "21.31.100", arm64), "");
        assert_eq!(apkmirror_variant("music", yt, "21.30.216", arm64), "");
        // YouTube Music has one per ABI.
        let m = "https://www.apkmirror.com/apk/google-inc/youtube-music/youtube-music-9-30-53-release/youtube-music-9-30-53";
        assert_eq!(apkmirror_variant("music", music, "9.30.53", arm64), format!("{m}-4-android-apk-download/"));
        assert_eq!(apkmirror_variant("music", music, "9.30.53", arm32), format!("{m}-5-android-apk-download/"));
        assert_eq!(apkmirror_variant("music", music, "9.30.53", r#"["x86_64"]"#), "");
        // With the phone's Android and screen: YouTube's APK needs Android 10.
        let phone = |sdk: u32, dpi: u32| format!(r#"{{"abis":["arm64-v8a","armeabi-v7a"],"sdk":{sdk},"dpi":{dpi}}}"#);
        assert_eq!(apkmirror_variant("youtube", yt, "21.30.216", &phone(29, 420)), yt_apk);
        assert_eq!(apkmirror_variant("youtube", yt, "21.30.216", &phone(28, 420)), "");
        assert_eq!(apkmirror_variant("music", music, "9.30.53", &phone(35, 560)), format!("{m}-4-android-apk-download/"));
        // Then the download pages, as for Twitch (plain APKs add &forcebaseapk=true).
        let key = apkmirror_key_page(include_str!("../testdata/apkmirror-youtube-variant.html"), yt_apk);
        assert_eq!(key, format!("{yt_apk}download/?key=46f75f4441cd4bd5ce433d0ce8ba76065547b160&forcebaseapk=true"));
        assert_eq!(
            apkmirror_file(include_str!("../testdata/apkmirror-youtube-key.html")),
            "https://www.apkmirror.com/wp-content/themes/APKMirror/download.php?id=15211465&key=4e7dfd4f398295d1b8ff33231c4c4372324bcc04&forcebaseapk=true"
        );
    }

    #[test]
    fn apkmirror_fits_the_phone() {
        let rel = "/apk/google-inc/youtube/youtube-21-30-216-release/youtube-21-30-216";
        let row = |n: u32, arch: &str, min: &str, dpi: &str| {
            format!(
                "<div class=\"table-row\"><a href=\"{rel}-{n}-android-apk-download/\">x</a><span class=\"apkm-badge\">APK</span>\
                 <div class=\"pad dowrap\">{arch}</div><div class=\"pad dowrap\">{min}</div><div class=\"pad dowrap\">{dpi}</div></div>"
            )
        };
        let html = format!(
            "<div class=\"variants-table\">{}{}{}{}</div><div class=\"listWidget\">",
            row(1, "arm64-v8a", "Android 12L+", "nodpi"),
            row(2, "arm64-v8a", "Android 10+", "480-640dpi"),
            row(3, "arm64-v8a", "Android 10+", "120-480dpi"),
            row(4, "universal", "Android 15+", "nodpi"),
        );
        let get = |sdk: u32, dpi: u32| {
            let v = apkmirror_variant("youtube", &html, "21.30.216", &format!(r#"{{"abis":["arm64-v8a"],"sdk":{sdk},"dpi":{dpi}}}"#));
            v.trim_end_matches("-android-apk-download/").rsplit('-').next().unwrap_or("").to_string()
        };
        assert_eq!(get(33, 420), "1");     // Android 13: the one for every screen
        assert_eq!(get(29, 420), "3");     // Android 10: not the 12L one; the range with 420dpi
        assert_eq!(get(29, 560), "2");
        assert_eq!(get(29, 0), "2");       // density unknown: any range, first found
        assert_eq!(get(26, 420), "");      // Android 8: nothing installs
        assert_eq!(min_sdk("Android 8.0+"), Some(26));
        assert_eq!(min_sdk("Android 12L+"), Some(32));
        assert_eq!(min_sdk("Android 12+"), Some(31));
        assert_eq!(min_sdk("Android 16+"), Some(36));
        assert_eq!(dpi_range("120-480dpi"), Some((120, 480)));
        assert_eq!(dpi_range("480dpi"), Some((480, 480)));
        assert_eq!(dpi_range("nodpi"), None);
    }

    #[test]
    fn plans() {
        let targets = json!([{"version": "21.30.216", "experimental": false}, {"version": "20.51.39", "experimental": false},
            {"version": "21.47.483", "experimental": true}]).to_string();
        assert_eq!(plan("youtube", "{}", "2.4.0", &targets), json!({"action": "patch", "patches": "2.4.0", "version": "21.30.216", "fresh": false}));
        let have = json!({"patches": "2.4.0", "version": "21.30.216"}).to_string();
        assert_eq!(plan("youtube", &have, "2.4.0", &targets)["action"], "current");
        // New patches: patch again, even for the same version.
        assert_eq!(plan("youtube", &have, "2.5.0", &targets)["action"], "patch");
        // Older than what's installed: a fresh install.
        let newer = json!({"patches": "2.3.0", "version": "21.40.1"}).to_string();
        assert_eq!(plan("youtube", &newer, "2.4.0", &targets)["fresh"], true);
        // Only experimental versions, or none, or not our app.
        let exp = json!([{"version": "21.47.483", "experimental": true}]).to_string();
        assert_eq!(plan("music", "{}", "2.4.0", &exp)["action"], "error");
        assert_eq!(plan("music", "{}", "2.4.0", "[]")["action"], "error");
        assert_eq!(plan("twitch", "{}", "2.4.0", &targets)["action"], "error");
        assert_eq!(plan("youtube", "{}", "2.4.0-dev", &targets)["action"], "error");
    }
}
