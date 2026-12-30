//! The family policy. One document, enforced by every device in its own way, and kept in
//! step across the household by the mesh (the highest `version` wins).

use crate::crypto;
use crate::family::Family;
use crate::matcher::{normalize_host, DomainSet};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::Path;

const DEFAULT_BLOCKLIST: &str = include_str!("../../../policy/blocklist.txt");
const ADULT_SERVICES: &str = include_str!("../../../policy/adult-services.txt");
const IDENTITY_VERIFICATION: &str = include_str!("../../../policy/identity-verification.txt");
const WEB_PROXIES: &str = include_str!("../../../policy/web-proxies.txt");

fn list(text: &str) -> Vec<String> {
    text.lines().map(str::trim).filter(|l| !l.is_empty() && !l.starts_with('#')).map(String::from).collect()
}

/// The built-in blocklist: porn sites only, without what a family added.
pub fn default_blocklist() -> Vec<String> {
    list(DEFAULT_BLOCKLIST)
}

/// Escort, massage and paid hook-up advert sites (policy/adult-services.txt). On a phone they
/// join Chrome's URLBlocklist; in the browser extension see pornblock-bg.js. Matched by name only: Thurea never
/// visits them.
pub fn adult_services() -> Vec<String> {
    list(ADULT_SERVICES)
}

/// Identity and age verification pages (policy/identity-verification.txt): never blocked, on any
/// device or account. They go on Chrome's URLAllowlist and Firefox's WebsiteFilter exceptions,
/// and [`Policy::domains`] lets them through. In the browser extension see pornblock-bg.js.
pub fn identity_verification() -> Vec<String> {
    list(IDENTITY_VERIFICATION)
}

/// Web proxies and Tor gateways (policy/web-proxies.txt): they open any blocked site under their own
/// address. On Chrome's URLBlocklist on every phone; in the browser extension see wrapped.js.
pub fn web_proxies() -> Vec<String> {
    list(WEB_PROXIES)
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Policy {
    /// Raised on every change; devices adopt the highest version they see.
    pub version: u64,
    pub family_dns: FamilyDns,
    pub blocklist: Vec<String>,
    pub browser: BrowserRules,
    pub android: AndroidRules,
    /// Parents, children's devices and children's rules. Empty: no family yet.
    ///
    /// Compatibility rule for every field added after 1.0: `#[serde(default,
    /// skip_serializing_if = …unset)]`. A parent's signature covers the policy exactly as written
    /// out, so a field that newer versions write even when unused would invalidate every policy
    /// signed by an older version (see `older_signatures_keep_verifying`).
    #[serde(default, skip_serializing_if = "Family::is_unset")]
    pub family: Family,
    /// The household's self-hosted relay ("host:port"), so devices reach each other from
    /// anywhere. Set by a parent; every device learns it with the policy.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub relay: Option<String>,
    /// Buddies: people the household's adults chose to be accountable to (opt-in, none by
    /// default). See [`crate::buddy`].
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub buddies: Vec<crate::buddy::Buddy>,
    /// A parent's signature over everything above. Required once the family has a parent.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub signature: Option<Signature>,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Signature {
    /// The signing parent's public key (hex).
    pub by: String,
    /// Ed25519 signature (hex) over the policy without this field.
    pub sig: String,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct FamilyDns {
    /// DNS-over-TLS / DNS-over-HTTPS host.
    pub host: String,
    /// The filtering resolvers; any other DNS server counts as unfiltered.
    pub servers: Vec<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct BrowserRules {
    pub safe_search: bool,
    /// 0 off, 1 moderate, 2 strict (Chrome's ForceYouTubeRestrict).
    pub youtube_restrict: u8,
    pub block_private_windows: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct AndroidRules {
    /// Browsers hidden on sight (plus anything else that opens any web address).
    pub browsers: Vec<String>,
    /// Never hidden even though they open web addresses.
    pub keep: Vec<String>,
    /// The only apps allowed to install other apps (besides Thurea and the Play Store).
    pub installers: Vec<String>,
}

fn strs(v: &[&str]) -> Vec<String> {
    v.iter().map(|s| s.to_string()).collect()
}

impl Default for Policy {
    fn default() -> Self {
        Policy {
            version: 1,
            family_dns: FamilyDns {
                host: "family.cloudflare-dns.com".into(),
                servers: strs(&["1.1.1.3", "1.0.0.3", "2606:4700:4700::1113", "2606:4700:4700::1003"]),
            },
            blocklist: list(DEFAULT_BLOCKLIST),
            browser: BrowserRules { safe_search: true, youtube_restrict: 1, block_private_windows: true },
            android: AndroidRules {
                browsers: strs(&[
                    "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta", "org.mozilla.firefox",
                    "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
                    "com.brave.browser", "com.brave.browser_beta", "com.opera.browser", "com.opera.mini.native",
                    "com.opera.gx", "com.opera.browser.beta", "com.microsoft.emmx", "com.duckduckgo.mobile.android",
                    "com.vivaldi.browser", "com.kiwibrowser.browser", "org.torproject.torbrowser", "org.torproject.android",
                    "net.mullvad.mullvadbrowser", "com.yandex.browser", "com.UCMobile.intl", "com.uc.browser.en",
                    "com.mi.globalbrowser", "mark.via.gp", "com.ecosia.android", "com.chrome.beta", "com.chrome.dev",
                    "com.chrome.canary", "org.chromium.chrome", "org.bromite.bromite", "org.cromite.cromite",
                    "us.spotco.fennec_dos", "io.github.forkmaintainers.iceraven", "com.cloudmosa.puffinFree",
                    "com.aloha.browser", "com.ghostery.android.ghostery", "com.stoutner.privacybrowser.standard",
                    "com.quark.browser", "com.huawei.browser", "com.android.browser", "com.cake.browser",
                    "org.adblockplus.browser",
                ]),
                keep: strs(&[
                    "com.android.chrome", "com.google.android.googlequicksearchbox", "com.google.android.youtube",
                    "tv.twitch.android.app", "ch.protonvpn.android", "com.google.android.webview", "com.android.vending",
                    "com.google.android.gms", "com.looker.droidify", "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid",
                ]),
                installers: strs(&[
                    "com.looker.droidify", "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid", "com.epicgames.portal",
                    "app.morphe.manager", "app.revanced.manager.flutter",
                ]),
            },
            family: Family::default(),
            relay: None,
            buddies: Vec::new(),
            signature: None,
        }
    }
}

/// Replaces a file in one step (temp file, flushed to disk, then renamed): after a crash or a
/// flat battery it is the old one or the new one, never half of it.
pub fn write_atomic(path: &Path, data: &[u8]) -> std::io::Result<()> {
    use std::io::Write;
    if let Some(d) = path.parent() {
        std::fs::create_dir_all(d)?;
    }
    let mut tmp = path.as_os_str().to_owned();
    tmp.push(".tmp");
    let mut f = std::fs::File::create(&tmp)?;
    f.write_all(data)?;
    f.sync_all()?;
    drop(f);
    std::fs::rename(&tmp, path)
}

impl Policy {
    /// A single adult's setup: no family (no parents, no children) and no buddy.
    pub fn single_adult(&self) -> bool {
        self.family.parents.is_empty() && self.family.children.is_empty() && self.family.devices.is_empty() && self.buddies.is_empty()
    }

    pub fn from_json(s: &str) -> Result<Self, String> {
        let p: Policy = serde_json::from_str(s).map_err(|e| format!("policy: {e}"))?;
        p.validate()?;
        Ok(p)
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string_pretty(self).expect("policy serializes")
    }

    pub fn load(path: &Path) -> Result<Self, String> {
        let s = std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
        Self::from_json(&s)
    }

    /// Like [`Policy::load`], but a damaged or missing file falls back to the copy `save` keeps
    /// beside it, so a family's rules never quietly turn into the built-in ones.
    pub fn load_or_backup(path: &Path) -> Result<Self, String> {
        let bak = path.with_extension("bak");
        match Self::load(path) {
            Ok(p) => {
                if !bak.exists() {
                    let _ = write_atomic(&bak, p.to_json().as_bytes()); // saved by an older Thurea
                }
                Ok(p)
            }
            Err(e) => Self::load(&bak).map_err(|_| e),
        }
    }

    /// Writes atomically, so a crash never leaves half a policy, and keeps a second copy
    /// (policy.bak) for [`Policy::load_or_backup`].
    pub fn save(&self, path: &Path) -> std::io::Result<()> {
        let json = self.to_json();
        write_atomic(path, json.as_bytes())?;
        let _ = write_atomic(&path.with_extension("bak"), json.as_bytes());
        Ok(())
    }

    /// Rejects policies that would switch protection off (no resolvers, garbage rules).
    pub fn validate(&self) -> Result<(), String> {
        if self.family_dns.servers.is_empty() || self.family_dns.host.trim().is_empty() {
            return Err("policy: family DNS is missing".into());
        }
        if let Some(bad) = self.blocklist.iter().find(|r| normalize_host(r).is_none()) {
            return Err(format!("policy: blocklist entry {bad:?} is not a domain"));
        }
        if self.buddies.len() > crate::buddy::MAX_BUDDIES {
            return Err(format!("policy: at most {} buddies", crate::buddy::MAX_BUDDIES));
        }
        for (i, b) in self.buddies.iter().enumerate() {
            let id_ok = b.id.len() == 16 && b.id.bytes().all(|c| c.is_ascii_hexdigit());
            if !id_ok || crate::buddy::name_ok(&b.name).is_err() || crate::buddy::name_ok(&b.person).is_err() || self.buddies[..i].iter().any(|o| o.id == b.id) {
                return Err(format!("policy: buddy {:?} is malformed", b.name));
            }
        }
        Ok(())
    }

    /// The bytes a parent signs: the whole policy without its signature.
    pub fn signed_bytes(&self) -> Vec<u8> {
        let mut p = self.clone();
        p.signature = None;
        serde_json::to_vec(&p).expect("policy serializes")
    }

    /// Signs as a parent (secret key hex). The signer must be one of the family's parents.
    pub fn sign(&mut self, parent_secret: &str) -> Result<(), String> {
        let by = crypto::parent_public(parent_secret).ok_or("that isn't a parent key")?;
        if !self.family.is_parent(&by) {
            return Err("this parent key isn't one of the family's parents".into());
        }
        self.signature = None;
        let sig = crypto::parent_sign(parent_secret, &self.signed_bytes()).ok_or("signing failed")?;
        self.signature = Some(Signature { by, sig });
        Ok(())
    }

    /// Signed by one of `parents` (and intact)?
    fn signed_by_one_of(&self, family: &Family) -> bool {
        self.signature.as_ref().is_some_and(|s| family.is_parent(&s.by) && crypto::parent_verify(&s.by, &self.signed_bytes(), &s.sig))
    }

    /// May this device, now enforcing `self`, switch to `offered`? (Newness is checked
    /// separately.) Without a family anything valid is accepted, as before. Once there is
    /// a parent, only a policy signed by one of *this* policy's parents is — so a child's
    /// device (or anyone with the household key) can't change the rules, add a parent or
    /// dissolve the family.
    pub fn accepts(&self, offered: &Policy) -> Result<(), String> {
        offered.validate()?;
        if self.family.parents.is_empty() {
            // First family: it must at least be signed by one of its own parents.
            if !offered.family.parents.is_empty() && !offered.signed_by_one_of(&offered.family) {
                return Err("family policy without a valid parent signature".into());
            }
            return Ok(());
        }
        if offered.signed_by_one_of(&self.family) {
            Ok(())
        } else {
            Err("not signed by a parent of this family".into())
        }
    }

    /// The version for a parent's change: the time, or one more than now if that's higher. Two
    /// parents changing things at once on devices that can't reach each other: the later change
    /// wins everywhere (not a random one).
    fn next_version(current: u64) -> u64 {
        (current + 1).max(crate::now())
    }

    /// A parent's change: applies `edit`, raises the version and signs.
    pub fn parent_edit(&mut self, parent_secret: &str, edit: impl FnOnce(&mut Policy)) -> Result<(), String> {
        let mut next = self.clone();
        edit(&mut next);
        next.version = Self::next_version(self.version);
        next.sign(parent_secret)?;
        next.validate()?;
        *self = next;
        Ok(())
    }

    /// Starts a family with this parent (or adds a parent to an existing one, signed by
    /// `signer`, an existing parent).
    pub fn add_parent(&mut self, name: &str, parent_secret: &str, signer: Option<&str>) -> Result<(), String> {
        let key = crypto::parent_public(parent_secret).ok_or("that isn't a parent key")?;
        let signer = match signer {
            Some(s) => s.to_string(),
            None if self.family.parents.is_empty() => parent_secret.to_string(),
            None => return Err("the family already has parents: an existing parent must add you".into()),
        };
        let mut next = self.clone();
        if !next.family.is_parent(&key) {
            next.family.parents.push(crate::family::Parent { name: name.into(), key });
        }
        next.version = Self::next_version(self.version);
        next.sign(&signer)?;
        *self = next;
        Ok(())
    }

    /// Short fingerprint of the exact content, so devices can tell "same version, different rules".
    pub fn digest(&self) -> String {
        let canonical = serde_json::to_vec(self).expect("policy serializes");
        crypto::hex(&crypto::sha256(&canonical)[..8])
    }

    /// The block list, with identity verification pages always let through.
    pub fn domains(&self) -> DomainSet {
        DomainSet::new(&self.blocklist).except(identity_verification())
    }

    pub fn doh_template(&self) -> String {
        doh_template(&self.family_dns.host)
    }

    pub fn ipv4_servers(&self) -> Vec<&str> {
        self.family_dns.servers.iter().map(String::as_str).filter(|s| !s.contains(':')).collect()
    }

    pub fn ipv6_servers(&self) -> Vec<&str> {
        self.family_dns.servers.iter().map(String::as_str).filter(|s| s.contains(':')).collect()
    }

    /// Adds a site; returns false if it was already covered. Raises the version.
    pub fn block(&mut self, site: &str) -> Result<bool, String> {
        let host = normalize_host(site).ok_or_else(|| format!("{site:?} is not a domain"))?;
        // (An identity check site never counts as blocked, so look for the rule itself too.)
        if self.domains().is_blocked(&host) || self.blocklist.iter().any(|r| normalize_host(r).as_deref() == Some(host.as_str())) {
            return Ok(false);
        }
        self.blocklist.push(host);
        self.version += 1;
        Ok(true)
    }

    /// Removes an exact rule; returns false if there was none. Raises the version.
    pub fn unblock(&mut self, site: &str) -> bool {
        let Some(host) = normalize_host(site) else { return false };
        let before = self.blocklist.len();
        self.blocklist.retain(|r| normalize_host(r).as_deref() != Some(host.as_str()));
        let changed = self.blocklist.len() != before;
        if changed {
            self.version += 1;
        }
        changed
    }

    /// Managed policy for Chrome, Chromium, Edge and Brave (same keys everywhere,
    /// including Android's application restrictions).
    pub fn chromium_policy(&self) -> Value {
        json!({
            "DnsOverHttpsMode": "secure",
            "DnsOverHttpsTemplates": self.doh_template(),
            "SafeSitesFilterBehavior": 1,
            "ForceGoogleSafeSearch": self.browser.safe_search,
            "ForceBingSafeSearch": if self.browser.safe_search { 2 } else { 0 },
            "ForceYouTubeRestrict": self.browser.youtube_restrict,
            "IncognitoModeAvailability": if self.browser.block_private_windows { 1 } else { 0 },
            "InPrivateModeAvailability": if self.browser.block_private_windows { 1 } else { 0 },
            "TorDisabled": true,
            "RemoteDebuggingAllowed": false,
            "BrowserGuestModeEnabled": !self.browser.block_private_windows,
            "URLBlocklist": self.blocklist,
            "URLAllowlist": identity_verification(),
        })
    }

    /// Firefox enterprise policy (policies.json).
    pub fn firefox_policy(&self) -> Value {
        let block = firefox_patterns(&self.blocklist);
        json!({
            "policies": {
                "DNSOverHTTPS": { "Enabled": true, "ProviderURL": self.doh_template(), "Locked": true, "Fallback": false },
                "DisablePrivateBrowsing": self.browser.block_private_windows,
                "WebsiteFilter": { "Block": block, "Exceptions": firefox_patterns(&identity_verification()) },
                "BlockAboutConfig": true,
                "BlockAboutProfiles": true,
                "DisableSafeMode": true,
                "SearchSuggestEnabled": false,
            }
        })
    }

    /// The lines Thurea keeps in a hosts file (both IPv4 and IPv6 sinkholes).
    pub fn hosts_entries(&self) -> String {
        let mut s = String::new();
        for d in &self.blocklist {
            for name in [d.clone(), format!("www.{d}")] {
                s.push_str(&format!("0.0.0.0 {name}\n:: {name}\n"));
            }
        }
        s
    }
}

/// Firefox WebsiteFilter match patterns for these domains and their subdomains.
fn firefox_patterns(domains: &[String]) -> Vec<String> {
    domains.iter().flat_map(|d| [format!("*://{d}/*"), format!("*://*.{d}/*")]).collect()
}

/// The DNS-over-HTTPS address for a family DNS, from its DNS-over-TLS host name. CleanBrowsing
/// serves DoH on one host with a path per filter, not on its DoT host names.
pub fn doh_template(host: &str) -> String {
    match host.strip_suffix("-dns.cleanbrowsing.org") {
        Some(filter) if !filter.is_empty() => format!("https://doh.cleanbrowsing.org/doh/{filter}/"),
        _ => format!("https://{host}/dns-query"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn doh_templates() {
        assert_eq!(doh_template("family.cloudflare-dns.com"), "https://family.cloudflare-dns.com/dns-query");
        assert_eq!(doh_template("family-filter-dns.cleanbrowsing.org"), "https://doh.cleanbrowsing.org/doh/family-filter/");
        assert_eq!(doh_template(crate::family::CHILD_DNS_HOST), "https://doh.cleanbrowsing.org/doh/family-filter/");
    }

    #[test]
    fn default_policy_is_valid_and_matches_android_list() {
        let p = Policy::default();
        p.validate().unwrap();
        assert_eq!(p.blocklist.len(), 1001);
        assert!(p.domains().is_blocked("www.pornhub.com"));
        // AdultWork sells porn clips and webcam shows as well as adverts: blocked on every account.
        assert!(p.domains().is_blocked("www.adultwork.com"));
        assert_eq!(p.ipv4_servers(), ["1.1.1.3", "1.0.0.3"]);
    }

    #[test]
    fn a_damaged_policy_falls_back_to_its_copy() {
        let dir = std::env::temp_dir().join(format!("thurea-policy-bak-{}", std::process::id()));
        let path = dir.join("policy.json");
        assert!(Policy::load_or_backup(&path).is_err());
        let mut p = Policy::default();
        p.version = 7;
        p.save(&path).unwrap();
        for damage in ["", "{\"version\": 7, \"fam"] {
            std::fs::write(&path, damage).unwrap();
            assert_eq!(Policy::load_or_backup(&path).unwrap().version, 7);
        }
        std::fs::remove_file(&path).unwrap();
        assert_eq!(Policy::load_or_backup(&path).unwrap().version, 7);
        // Saved by an older Thurea (no copy yet): reading it makes one.
        p.save(&path).unwrap();
        std::fs::remove_file(path.with_extension("bak")).unwrap();
        Policy::load_or_backup(&path).unwrap();
        assert!(path.with_extension("bak").exists());
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn single_adult_means_no_family_and_no_buddy() {
        let p = Policy::default();
        assert!(p.single_adult());
        let mut b = p.clone();
        b.buddies.push(crate::buddy::Buddy { id: "0123456789abcdef".into(), name: "Sam".into(), person: "Luke".into(), added: 0 });
        assert!(!b.single_adult());
        let mut f = p.clone();
        f.family.children.insert("Amy".into(), Default::default());
        assert!(!f.single_adult());
    }

    #[test]
    fn adult_services_are_domains_and_not_on_the_core_list() {
        let list = adult_services();
        assert!(list.iter().any(|d| d == "vivastreet.co.uk"));
        for d in &list {
            assert_eq!(normalize_host(d).as_deref(), Some(d.as_str()), "{d} is not a plain domain");
        }
        // The core blocklist applies to adults too, so these must never be on it.
        let core = Policy::default().domains();
        assert!(list.iter().all(|d| !core.is_blocked(d)), "an adult-service site is on policy/blocklist.txt");
        // The extension keeps its own copy (extension/adult-services.js).
        let js = include_str!("../../../extension/adult-services.js");
        for d in &list {
            assert!(js.contains(&format!("\"{d}\"")), "{d} is missing from extension/adult-services.js");
        }
    }

    #[test]
    fn web_proxies_are_domains_and_never_an_allowed_site() {
        let list = web_proxies();
        assert!(list.iter().any(|d| d == "croxyproxy.com"));
        for d in &list {
            assert_eq!(normalize_host(d).as_deref(), Some(d.as_str()), "{d} is not a plain domain");
        }
        let set = DomainSet::new(&list);
        assert!(identity_verification().iter().chain(&adult_services()).all(|d| !set.is_blocked(d)));
    }

    #[test]
    fn identity_verification_is_never_blocked() {
        let list = identity_verification();
        assert!(list.iter().any(|d| d == "id2.onlyfans.com"));
        for d in &list {
            assert_eq!(normalize_host(d).as_deref(), Some(d.as_str()), "{d} is not a plain domain");
        }
        let p = Policy::default();
        let set = p.domains();
        assert!(list.iter().all(|d| !set.is_blocked(d)));
        assert!(!set.is_blocked("https://id2.onlyfans.com/sl/LvQuA3"));
        // Only the verification address: the site that asked for the check stays blocked.
        assert!(set.is_blocked("onlyfans.com") && set.is_blocked("www.onlyfans.com"));
        assert_eq!(p.chromium_policy()["URLAllowlist"], json!(list));
        let exceptions = &p.firefox_policy()["policies"]["WebsiteFilter"]["Exceptions"];
        assert!(exceptions.as_array().unwrap().iter().any(|e| e == "*://id2.onlyfans.com/*"));
        // A parent blocking a verification page by hand doesn't change that.
        let mut q = p.clone();
        q.block("yoti.com").unwrap();
        assert!(!q.domains().is_blocked("age.yoti.com"));
        // The extension keeps its own copy (extension/identity-verification.js).
        let js = include_str!("../../../extension/identity-verification.js");
        for d in &list {
            assert!(js.contains(&format!("\"{d}\"")), "{d} is missing from extension/identity-verification.js");
        }
    }

    #[test]
    fn json_round_trip_and_digest() {
        let p = Policy::default();
        let q = Policy::from_json(&p.to_json()).unwrap();
        assert_eq!(p, q);
        assert_eq!(p.digest(), q.digest());
        let mut r = q.clone();
        r.blocklist.pop();
        assert_ne!(p.digest(), r.digest());
    }

    #[test]
    fn block_and_unblock_bump_version() {
        let mut p = Policy::default();
        assert_eq!(p.block("https://Example.org/x"), Ok(true));
        assert_eq!(p.version, 2);
        assert_eq!(p.block("www.example.org"), Ok(false)); // already covered
        assert!(p.unblock("example.org"));
        assert_eq!(p.version, 3);
        assert!(!p.unblock("example.org"));
        assert!(p.block("not a domain").is_err());
        p.block("id2.onlyfans.com").unwrap();
        let (rules, version) = (p.blocklist.len(), p.version);
        assert_eq!(p.block("id2.onlyfans.com"), Ok(false), "the same rule isn't added twice");
        assert_eq!((p.blocklist.len(), p.version), (rules, version));
    }

    #[test]
    fn only_parents_change_a_family() {
        let base = Policy::default();
        let (mum, mum_pub) = crypto::new_parent_key();
        let (stranger, _) = crypto::new_parent_key();

        // A new family is accepted by a device without one, if signed by its own parent.
        let mut fam = base.clone();
        fam.add_parent("Mum", &mum, None).unwrap();
        assert_eq!(fam.family.parents[0].key, mum_pub);
        assert!(base.accepts(&fam).is_ok());
        let mut forged = fam.clone();
        forged.signature = None;
        assert!(base.accepts(&forged).is_err());

        // Mum's edits are accepted.
        let mut next = fam.clone();
        next.parent_edit(&mum, |p| p.family.set_role("kid", "Kid", crate::family::Role::Child, None)).unwrap();
        assert!(fam.accepts(&next).is_ok());

        // Anyone else's are not: unsigned, signed by a stranger, a stranger adding themselves.
        let mut unsigned = next.clone();
        unsigned.family.devices.clear();
        unsigned.version += 1;
        unsigned.signature = None;
        assert!(next.accepts(&unsigned).is_err());
        let mut tampered = next.clone();
        tampered.family.devices.clear();
        tampered.version += 1; // signature no longer matches
        assert!(next.accepts(&tampered).is_err());
        let mut takeover = next.clone();
        takeover.family.parents.push(crate::family::Parent { name: "X".into(), key: crypto::parent_public(&stranger).unwrap() });
        takeover.version += 1;
        takeover.sign(&stranger).unwrap();
        assert!(next.accepts(&takeover).is_err());
        assert!(takeover.add_parent("Y", &stranger, None).is_err());

        // Mum can add Dad; Dad's edits are then accepted.
        let (dad, _) = crypto::new_parent_key();
        let mut two = next.clone();
        two.add_parent("Dad", &dad, Some(&mum)).unwrap();
        assert!(next.accepts(&two).is_ok());
        let mut by_dad = two.clone();
        by_dad.parent_edit(&dad, |p| { p.block("example.org").unwrap(); }).unwrap();
        assert!(two.accepts(&by_dad).is_ok());

        // Signatures survive the JSON round trip.
        let back = Policy::from_json(&by_dad.to_json()).unwrap();
        assert!(two.accepts(&back).is_ok());
    }

    /// A policy signed by a version that didn't know about newer fields must still verify:
    /// unused new fields aren't written out, so the signed bytes come out the same.
    #[test]
    fn older_signatures_keep_verifying() {
        let (mum, _) = crypto::new_parent_key();
        let mut p = Policy::default();
        p.add_parent("Mum", &mum, None).unwrap();
        p.parent_edit(&mum, |x| x.family.set_role("kid", "Kid", crate::family::Role::Child, Some("Sam"))).unwrap();
        let json = p.to_json();
        // What a 1.0-era policy looks like: nothing about screen time, relays or parent requests.
        for k in ["\"screen\"", "\"relay\""] {
            assert!(!json.contains(k), "{k} written out while unused");
        }
        // Round trip through JSON (as it travels) and check the signature again.
        let back = Policy::from_json(&json).unwrap();
        assert!(Policy::default().accepts(&back).is_ok());
        // No family at all: nothing written.
        assert!(!Policy::default().to_json().contains("\"family\""));
    }

    #[test]
    fn rejects_policies_without_dns() {
        let mut p = Policy::default();
        p.family_dns.servers.clear();
        assert!(Policy::from_json(&p.to_json()).is_err());
    }
}
