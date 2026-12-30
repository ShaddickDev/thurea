// Sites opened inside another site. A translated, archived or proxied copy of a porn site loads
// under the translator's or archive's address, which no block list can know.
//  - Web proxies and Tor gateways (proxies, the same list as policy/web-proxies.txt) open
//    anything: always blocked, on every account.
//  - Translators, archives and reader sites stay open, but the address says which site is
//    inside: hostsIn() reads it, and wrapped-bg.js blocks the page when that site is porn.
"use strict";
globalThis.thureaWrapped ||= (() => {
  const proxies = [
    "croxyproxy.com", "croxyproxy.net", "croxyproxy.rocks", "croxy.network", "croxy.org", "proxysite.com",
    "proxyium.com", "blockaway.net", "4everproxy.com", "hidester.com", "kproxy.com", "proxfree.com", "zend2.com",
    "filterbypass.me", "genmirror.com", "megaproxy.com", "weboproxy.com", "youtubeunblocked.live",
    "onion.ws", "onion.ly", "onion.pet", "onion.to", "tor2web.org", "tor2web.io",
  ];
  const wrappers = [
    "translate.goog", "translate.google.com", "translate.google.co.uk", "translatetheweb.com", "translate.yandex.com",
    "translate.yandex.ru", "translated.turbopages.org", "web.archive.org", "archive.ph", "archive.today", "archive.is",
    "archive.li", "archive.vn", "archive.md", "archive.fo", "webcache.googleusercontent.com", "r.jina.ai", "12ft.io",
  ];
  const within = (host, list) => list.some(d => host === d || host.endsWith("." + d));

  // Every site named inside a wrapper's address ([] for any other address).
  function hostsIn(raw) {
    let u;
    try { u = new URL(raw); } catch { return []; }
    const h = u.hostname.toLowerCase();
    if (!within(h, wrappers)) return [];
    const out = new Set();
    // Google's: www.my-site.com is www-my--site-com.translate.goog.
    if (h.endsWith(".translate.goog"))
      out.add(h.slice(0, -".translate.goog".length).replace(/--/g, "\0").replace(/-/g, ".").replace(/\0/g, "-"));
    let rest = u.pathname + u.search + u.hash;
    for (let i = 0; i < 3; i++) {                     // the inner address may be encoded more than once
      for (const m of rest.matchAll(/(?<=[/=:?&@ ])((?:[a-z0-9_-]+\.)+[a-z][a-z0-9-]+)(?=[./:?&#* ]|$)/gi))
        out.add(m[1].toLowerCase());
      let next = rest;
      try { next = decodeURIComponent(rest); } catch {}
      if (next === rest) break;
      rest = next;
    }
    return [...out];
  }

  return { proxies, wrappers, hostsIn };
})();
