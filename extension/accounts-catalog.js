// Thurea's account manager: the sites it knows how to sign you into with your YubiKey.
// Thurea keeps only the email address for each account. There are no passwords to keep: each
// account has the YubiKey as a passkey (the key holds up to 100), Thurea fills in the email,
// picks the site's "passkey / security key" option, and you touch or tap the key.
//
// Loaded by the popup, the service worker and the tests. The Android app has the same list in
// android/src/com/thurea/guard/Accounts.java (extension/tests/accounts.test.js checks they match).
(() => {
  const SERVICES = [
    {
      id: "google", name: "Google",
      signIn: "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmyaccount.google.com%2F&Email={email}",
      addKey: "https://myaccount.google.com/signinoptions/passkeys",
      hosts: ["accounts.google.com"],
    },
    {
      id: "microsoft", name: "Microsoft",
      signIn: "https://login.live.com/login.srf?username={email}",
      addKey: "https://account.live.com/proofs/manage/additional",
      hosts: ["login.live.com", "login.microsoftonline.com"],
    },
    {
      id: "github", name: "GitHub",
      signIn: "https://github.com/login?login={email}",
      addKey: "https://github.com/settings/security",
      hosts: ["github.com"],
    },
  ];

  const byId = id => SERVICES.find(s => s.id === id) || null;

  /** Only https pages; returns the normalised URL or "" if it isn't one. */
  function httpsUrl(u) {
    try {
      const x = new URL(String(u || "").trim());
      return x.protocol === "https:" && x.hostname ? x.href : "";
    } catch { return ""; }
  }

  const EMAIL = /^[^\s@]+@[^\s@]+\.[a-z]{2,}$/i;

  /** The page that starts signing `acct` in ({service, email, url} — url for "other" sites). */
  function signInUrl(acct) {
    const s = byId(acct.service);
    if (s) return s.signIn.replace("{email}", encodeURIComponent(acct.email));
    return httpsUrl(acct.url);
  }

  /** The hosts where Thurea may fill in this account's email: the site's own sign-in pages only. */
  function hostsFor(acct) {
    const s = byId(acct.service);
    if (s) return s.hosts.slice();
    const u = httpsUrl(acct.url);
    return u ? [new URL(u).hostname] : [];
  }

  function label(acct) {
    const s = byId(acct.service);
    if (s) return s.name;
    const u = httpsUrl(acct.url);
    return u ? new URL(u).hostname.replace(/^www\./, "") : "Other";
  }

  /** A clean account record, or null if it isn't one Thurea can sign in. */
  function clean(a) {
    if (!a || typeof a !== "object") return null;
    const email = String(a.email || "").trim().toLowerCase();
    if (!EMAIL.test(email)) return null;
    if (byId(a.service)) return { service: a.service, email };
    const url = httpsUrl(a.url);
    return url ? { service: "other", email, url } : null;
  }

  globalThis.thureaAccounts = { SERVICES, byId, signInUrl, hostsFor, label, clean, httpsUrl };
})();
