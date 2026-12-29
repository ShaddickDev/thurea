//! Chrome's managed settings and the family DNS this phone uses, from the family policy and
//! this phone's plan (`android_plan`). Java checks what the network can reach and hands the
//! settings to Android (`DevicePolicyManager.setApplicationRestrictions`).

use serde_json::{json, Value};
use thurea_core::policy::doh_template;
use thurea_core::Policy;

/// Where Google Translate shows its copy of a site.
const TRANSLATED_COPIES: &str = "translate.goog";

fn is_child(plan: &Value) -> bool {
    plan["role"] == "child"
}

/// Cloudflare's malware-only resolver (1.1.1.2), the counterpart of its family one (1.1.1.3).
pub const ADULT_DNS_HOST: &str = "security.cloudflare-dns.com";

/// The family DNS host: a child's from its plan (CleanBrowsing's Family filter, which also
/// forces YouTube Restricted Mode in every app), otherwise the household policy's. An adult's
/// phone swaps Cloudflare's family resolver for its malware-only one: the family resolver
/// answers every onlyfans.com name with 0.0.0.0, so ID checks such as id2.onlyfans.com
/// (policy/identity-verification.txt) were refused. Porn stays blocked on adults' phones by
/// Chrome's URLBlocklist and Google's safe-sites filter.
pub fn dns_host(policy: &Policy, plan: &Value) -> String {
    match plan["dns_host"].as_str() {
        Some(h) if is_child(plan) && !h.is_empty() => h.to_string(),
        _ if !is_child(plan) && policy.family_dns.host == "family.cloudflare-dns.com" => ADULT_DNS_HOST.to_string(),
        _ => policy.family_dns.host.clone(),
    }
}

/// `{"host", "doh_host"}`: where Private DNS (port 853) and Chrome's DNS over HTTPS (443) go.
pub fn dns(policy: &Policy, plan: &Value) -> Value {
    let host = dns_host(policy, plan);
    let doh = doh_template(&host);
    let doh_host = doh.trim_start_matches("https://").split('/').next().unwrap_or_default().to_string();
    json!({"host": host, "doh_host": doh_host})
}

/// Chrome's managed settings. `doh_reachable`: the family DoH server answers on this network,
/// so Chrome can use "secure" (it never falls back); otherwise "automatic", or Chrome couldn't
/// open any page at all.
pub fn restrictions(policy: &Policy, plan: &Value, doh_reachable: bool) -> Value {
    let child = is_child(plan);
    let mut blocklist = policy.blocklist.clone();
    blocklist.extend(plan["blocked_sites"].as_array().into_iter().flatten().filter_map(Value::as_str).map(String::from));
    // Escort, massage and hook-up advert sites: always blocked, on every phone.
    blocklist.extend(thurea_core::policy::adult_services());
    // Web proxies, and Google's translated copies of whole sites (www-example-com.translate.goog):
    // both show a blocked site under another address, and on a phone no extension can look inside.
    // Chrome's own "Translate" works in the page itself and isn't affected.
    blocklist.extend(thurea_core::policy::web_proxies());
    blocklist.push(TRANSLATED_COPIES.into());
    json!({
        "DnsOverHttpsMode": if doh_reachable { "secure" } else { "automatic" },
        "DnsOverHttpsTemplates": doh_template(&dns_host(policy, plan)),
        "SafeSitesFilterBehavior": 1,
        "ForceGoogleSafeSearch": true,
        "ForceYouTubeRestrict": if child { plan["youtube_restrict"].as_u64().unwrap_or(2) } else { 1 },
        "IncognitoModeAvailability": 1,
        "URLBlocklist": blocklist,
        // Identity and age verification pages (often opened from a QR code): never blocked, on
        // any phone. Chrome lets these through whatever URLBlocklist says (onlyfans.com stays
        // blocked; id2.onlyfans.com, its ID check, doesn't).
        "URLAllowlist": thurea_core::policy::identity_verification(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn adult() {
        let p = Policy::default();
        let plan = json!({"role": "adult", "dns_host": "ignored.example"});
        let d = dns(&p, &plan);
        assert_eq!(d["host"], ADULT_DNS_HOST, "an adult's phone uses the malware-only resolver");
        assert_eq!(d["doh_host"], ADULT_DNS_HOST);
        let r = restrictions(&p, &plan, false);
        assert_eq!(r["DnsOverHttpsMode"], "automatic");
        assert_eq!(r["DnsOverHttpsTemplates"], "https://security.cloudflare-dns.com/dns-query");
        // A household that picked another DNS keeps it.
        let mut other = p.clone();
        other.family_dns.host = "family-filter-dns.cleanbrowsing.org".into();
        assert_eq!(dns_host(&other, &plan), "family-filter-dns.cleanbrowsing.org");
        assert_eq!(r["ForceYouTubeRestrict"], 1);
        assert_eq!(r["ForceGoogleSafeSearch"], true);
        assert_eq!(r["IncognitoModeAvailability"], 1);
        let services = thurea_core::policy::adult_services();
        let wrapped = thurea_core::policy::web_proxies().len() + 1;
        assert_eq!(r["URLBlocklist"].as_array().unwrap().len(), p.blocklist.len() + services.len() + wrapped);
        assert!(["croxyproxy.com", TRANSLATED_COPIES].iter().all(|d| r["URLBlocklist"].as_array().unwrap().iter().any(|x| x == d)), "no way round through another site");
        assert!(r["URLBlocklist"].as_array().unwrap().iter().any(|d| d == "vivastreet.co.uk"), "adult-service sites are always blocked");
        assert_eq!(restrictions(&p, &json!({}), true)["DnsOverHttpsMode"], "secure");
        let allow = r["URLAllowlist"].as_array().unwrap();
        assert!(allow.iter().any(|d| d == "id2.onlyfans.com"), "ID checks are never blocked");
        assert!(!allow.iter().any(|d| d == "onlyfans.com"));
    }

    #[test]
    fn child() {
        let p = Policy::default();
        let plan = json!({
            "role": "child",
            "dns_host": thurea_core::family::CHILD_DNS_HOST,
            "youtube_restrict": 2,
            "blocked_sites": ["discord.com", "reddit.com"],
        });
        let d = dns(&p, &plan);
        assert_eq!(d["host"], thurea_core::family::CHILD_DNS_HOST);
        assert_eq!(d["doh_host"], "doh.cleanbrowsing.org");
        let r = restrictions(&p, &plan, true);
        assert_eq!(r["DnsOverHttpsTemplates"], "https://doh.cleanbrowsing.org/doh/family-filter/");
        assert_eq!(r["ForceYouTubeRestrict"], 2);
        let list: Vec<&str> = r["URLBlocklist"].as_array().unwrap().iter().filter_map(Value::as_str).collect();
        let services = thurea_core::policy::adult_services();
        assert_eq!(list.len(), p.blocklist.len() + 2 + services.len() + thurea_core::policy::web_proxies().len() + 1);
        assert!(list[p.blocklist.len()..].starts_with(&["discord.com", "reddit.com"]));
        assert!(services.iter().all(|d| list.contains(&d.as_str())), "a child's phone blocks adult-service sites");
        assert_eq!(r["URLAllowlist"], json!(thurea_core::policy::identity_verification()), "ID checks work on a child's phone too");
        // A child's plan with no DNS of its own falls back to the household's.
        assert_eq!(dns_host(&p, &json!({"role": "child", "dns_host": ""})), p.family_dns.host);
        assert_eq!(restrictions(&p, &json!({"role": "child"}), true)["ForceYouTubeRestrict"], 2);
    }
}
