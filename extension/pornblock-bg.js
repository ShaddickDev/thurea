// ── Porn blocker (always on) ──
// Layers inside the browser (the system adds /etc/hosts + family DNS underneath):
//  1. porn-rules.json: ~64k known porn domains → block page (static ruleset).
//  2. Sites Thurea detects itself (address, adult rating label, 18+ gate, your private
//     links, sites you marked adult) → added to a learned block rule.
//  3. Porn searches on search engines, Reddit, X, Grok and the other social and AI sites → block
//     page, also "porn" inside a longer word ("pornstar"; SFW ones like "foodporn" pass), and
//     porn typed into any page's own search or prompt box (search-guard.js).
//  4. SafeSearch forced on DuckDuckGo, Bing, Yahoo, Brave Search and Google.
// On an adult's account, escort, massage and hook-up advert sites are let through and their
// searches don't count (adult-services.js, "Adult services" below). Children's accounts: as above.
// Identity and age verification pages (identity-verification.js) are never blocked, on any
// account ("Identity verification" below).
const PORN_BLOCK = true;

const PB_LEARNED_MAIN = 9800, PB_LEARNED_SUB = 9801;
const PB_SEARCH_FIRST = 9660, PB_SEARCH_LAST = 9699;
const PB_SAFE_FIRST = 9650, PB_SAFE_LAST = 9659;
const PB_SUB_TYPES = ["sub_frame", "media", "image", "xmlhttprequest", "script", "stylesheet", "font", "object", "ping", "websocket", "other"];
const PB_NEVER = /(^|\.)(google\.[a-z.]+|youtube\.com|youtu\.be|googlevideo\.com|reddit\.com|redd\.it|twitter\.com|x\.com|twimg\.com|twitch\.tv|duckduckgo\.com|bing\.com)$/i;

// Sites Thurea learned are porn: kept on this device so they stay blocked.
async function pornLearnedHosts() {
  const { pornLearned = {}, adultDomains = {}, adultSites = {} } = await chrome.storage.local.get(["pornLearned", "adultDomains", "adultSites"]);
  const mine = typeof vaultHosts === "function" ? await vaultHosts().catch(() => []) : [];
  const fromOld = Object.keys(adultDomains).filter(d => VPN_ADULT_HOST.test(d));          // only obviously-porn addresses
  const marked = Object.keys(adultSites).filter(h => adultSites[h] === true);
  return [...new Set([...Object.keys(pornLearned), ...fromOld, ...marked, ...mine].map(h => h.replace(/^www\./, "").toLowerCase()))]
    .filter(h => /^[a-z0-9.-]+\.[a-z]{2,}$/.test(h) && !PB_NEVER.test(h) && !thureaVerify.isVerify(h));
}
let pbTimer = 0;
async function syncPornLearned() {
  const hosts = await pornLearnedHosts();
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [PB_LEARNED_MAIN, PB_LEARNED_SUB],
    addRules: hosts.length ? [
      { id: PB_LEARNED_MAIN, priority: 20, action: { type: "redirect", redirect: { extensionPath: "/porn-block.html" } },
        condition: { requestDomains: hosts, resourceTypes: ["main_frame"] } },
      { id: PB_LEARNED_SUB, priority: 20, action: { type: "block" }, condition: { requestDomains: hosts, resourceTypes: PB_SUB_TYPES } }
    ] : []
  });
}
const queuePornLearned = () => { clearTimeout(pbTimer); pbTimer = setTimeout(() => syncPornLearned().catch(e => thureaError("porn learned", e)), 300); };
chrome.storage.onChanged.addListener((c, area) => {
  if (area === "local" && (c.pornLearned || c.randomVault || c.adultSites)) queuePornLearned();
});

// ── Adult services ──
// familyAdult (family.js) and the VPN guard's vpnState (vpnguard.js) both allow. Then one allow
// rule, above the porn lists (20) and below the lockout (5000), lets the adult-service sites
// through; sites you marked adult yourself, or keep in your links, stay blocked. Anything else: no rule, blocked as before.
const PB_SERVICES_ALLOW = 9971;
let pbServices = false;
const pbServiceOk = host => pbServices && thureaServices.isService(host);
async function syncServices() {
  const { familyAdult = false, vpnState = {}, adultSites = {} } = await chrome.storage.local.get(["familyAdult", "vpnState", "adultSites"]);
  pbServices = familyAdult === true && vpnAllowed === true && !!vpnState && vpnState.allowed === true;
  const mine = typeof vaultHosts === "function" ? await vaultHosts().catch(() => []) : [];
  const marked = [...new Set([...Object.keys(adultSites).filter(h => adultSites[h] === true), ...mine]
    .map(h => h.replace(/^www\./, "").toLowerCase()))].filter(h => /^[a-z0-9.-]+\.[a-z]{2,}$/.test(h));
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [PB_SERVICES_ALLOW],
    addRules: pbServices ? [{ id: PB_SERVICES_ALLOW, priority: 25, action: { type: "allow" },
      condition: { requestDomains: thureaServices.domains, ...(marked.length ? { excludedRequestDomains: marked } : {}),
        resourceTypes: ["main_frame", ...PB_SUB_TYPES] } }] : []
  });
}
chrome.storage.onChanged.addListener((c, area) => {
  if (area === "local" && (c.familyAdult || c.vpnState || c.adultSites || c.randomVault)) syncServices().catch(e => thureaError("adult services", e));
});
syncServices().catch(e => thureaError("adult services", e));

// ── Identity verification ──
// A site's ID or age check (often opened from a QR code) must always load, on every account:
// one allow rule above the porn lists (20-25), a child's family rules (90) and the VPN guard
// (1000). Only the lockout (5000) is above it, and that ends on its own within minutes.
const PB_VERIFY_ALLOW = 9972;
async function syncVerify() {
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [PB_VERIFY_ALLOW],
    addRules: [{ id: PB_VERIFY_ALLOW, priority: 4000, action: { type: "allow" },
      condition: { requestDomains: thureaVerify.domains, resourceTypes: ["main_frame", ...PB_SUB_TYPES] } }]
  });
}
syncVerify().catch(e => thureaError("identity verification", e));
// Forget verification pages learned as porn by older versions (an age check shows an 18+ gate).
chrome.storage.local.get({ pornLearned: {} }).then(({ pornLearned }) => {
  const wrong = Object.keys(pornLearned).filter(h => thureaVerify.isVerify(h));
  if (!wrong.length) return;
  wrong.forEach(h => delete pornLearned[h]);
  return chrome.storage.local.set({ pornLearned });
}).catch(e => thureaError("identity verification", e));

// content.js found a porn page Thurea didn't know yet.
chrome.runtime.onMessage.addListener((msg, sender) => {
  if (msg.type !== "porn:detected") return;
  const h = String(msg.host || "").replace(/^www\./, "").toLowerCase();
  if (!/^[a-z0-9.-]+\.[a-z]{2,}$/.test(h) || PB_NEVER.test(h) || thureaVerify.isVerify(h)) return;
  if (pbServiceOk(h) && !["marked", "your links"].includes(msg.why)) return;
  chrome.storage.local.get({ pornLearned: {} }).then(({ pornLearned }) => {
    if (pornLearned[h]) return;
    pornLearned[h] = { why: String(msg.why || "").slice(0, 20) };
    return chrome.storage.local.set({ pornLearned });
  });
  if (typeof thureaLog === "function" && sender.tab) thureaLog({ site: hostOfUrl(sender.tab.url || ""), kind: "adult site found", target: h });
});

// Switch a tab to the block page.
chrome.runtime.onMessage.addListener((msg, sender) => {
  if (msg.type !== "porn:blockTab" || !sender.tab || sender.frameId !== 0) return;
  if (thureaVerify.isVerify(String(msg.host || ""))) return;
  if (pbServiceOk(String(msg.host || "")) && !["marked", "your links"].includes(msg.why)) return;
  chrome.tabs.update(sender.tab.id, { url: chrome.runtime.getURL("porn-block.html") + "#" + encodeURIComponent(String(msg.host || "").slice(0, 200)) }).catch(() => {});
});

// ── Porn searches ──
// Word lists: adult-words.js. "sex", "cum" and the other sexual search words count on their own,
// including in phrases that used to pass (sex education, cum laude). Names that contain another
// word (Moby Dick, blue tits) are taken out first. A word that is also on the pair or topic list
// still goes through search-check.html, so the whole search is read.
const PB_WORDS = thureaAdult.porn.filter(w => !thureaAdult.pair.includes(w) && !thureaAdult.topic.includes(w));
const PB_CHECK_WORDS = thureaAdult.porn.filter(w => thureaAdult.pair.includes(w) || thureaAdult.topic.includes(w));
const PB_TOPIC_WORDS = thureaAdult.topic.filter(w => !thureaAdult.porn.includes(w)), PB_PAIR_WORDS = thureaAdult.pair;
// Search engines: an adult search opens in Google AI Mode (Gemini, filtered) instead of results.
const PB_ENGINE_DOMAINS = ["google.com", "google.co.uk", "google.ch", "google.de", "google.fr", "google.nl", "google.ie", "google.ca",
  "google.com.au", "google.es", "google.it", "google.at", "google.be", "google.se", "google.no", "google.dk", "google.pl", "google.pt",
  "bing.com", "duckduckgo.com", "search.yahoo.com", "search.brave.com", "startpage.com", "ecosia.org", "yandex.com", "yandex.ru", "qwant.com"];
// Social and video sites: a porn search gets the block page.
// Grok and the other AI chats, and the big social apps' websites, count as social sites: a porn
// search or prompt there gets the block page, made from the address or inside the page.
const PB_SOCIAL_DOMAINS = ["reddit.com", "x.com", "twitter.com", "youtube.com", "tiktok.com", "grok.com", "x.ai",
  "instagram.com", "facebook.com", "threads.net", "threads.com", "tumblr.com", "pinterest.com", "pinterest.co.uk",
  "bsky.app", "twitch.tv", "kick.com", "discord.com", "telegram.org", "snapchat.com", "chatgpt.com",
  "gemini.google.com", "perplexity.ai", "character.ai", "poe.com", "meta.ai", "copilot.microsoft.com"];
const PB_AI_ALLOW = 9658;                                  // the AI Mode page itself is left alone (no loop)
const PB_SOCIAL_FIRST = 9700, PB_SOCIAL_LAST = 9759;
const PB_PAIR_FIRST = 9760, PB_PAIR_LAST = 9799;           // context and disguised words → search-check.html
// In the rules, every letter may repeat ("fuuuck", "pooorn"); see also thureaAdult.disguised.
const pbStretch = list => list.map(w => w.replace(/[a-z]/g, "$&+"));
const PB_QUERY_KEYS = ["q", "p", "query", "text", "search_query"];
const PB_ENGINE_FIRST = 9860, PB_ENGINE_LAST = 9959;
const PB_ANY_FIRST = 9600, PB_ANY_LAST = 9649;            // porn inside a longer word → search-check.html
// A word counts only as a whole word in the query (q=, p=, query=, text=, search_query=).
const pbRegex = words => `[?&](?:q|p|query|text|search_query)=(?:[^&#]*(?:\\+|%20|%22|%2b|-))?(?:${words.join("|")})(?:[+&#-]|%20|%22|%2b|%3f|%21|$)`;
// Same, matching the whole address so it can be handed to search-check.html.
const pbWhole = words => `^https?://[^?#]*\\?(?:[^#]*&)?(?:q|p|query|text|search_query)=(?:[^&#]*(?:\\+|%20|%22|%2b|-))?(?:${words.join("|")})(?:[+&#-]|%20|%22|%2b|%3f|%21|$).*$`;
// A word anywhere in the query, also inside a longer word, matching the whole address.
const pbInside = words => `^https?://[^?#]*\\?(?:[^#]*&)?(?:q|p|query|text|search_query)=[^&#]*(?:${words.join("|")}).*$`;
// Same, capturing the whole query so it can be handed to AI Mode.
// (Matches the whole address: Chromium replaces only the matched part.)
const pbCapture = words => `^https?://[^?#]*\\?(?:[^#]*&)?(?:q|p|query|text)=((?:[^&#]*(?:\\+|%20|%22|%2b|-))?(?:${words.join("|")})(?:(?:[+-]|%20|%22|%2b|%3f|%21)[^&#]*)?)(?:[&#].*)?$`;
async function syncPornSearch() {
  const inRange = id => (id >= 9600 && id <= PB_SEARCH_LAST) || (id >= PB_SOCIAL_FIRST && id <= PB_PAIR_LAST) || (id >= PB_ENGINE_FIRST && id <= PB_ENGINE_LAST);
  const old = (await chrome.declarativeNetRequest.getDynamicRules()).filter(r => inRange(r.id)).map(r => r.id);
  // Rule 9990 is an obsolete allow rule that can persist across browser updates.
  await chrome.declarativeNetRequest.updateDynamicRules({ removeRuleIds: [...old, PB_AI_ALLOW, 9990] });
  const chunk = (list, n) => { const out = []; for (let i = 0; i < list.length; i += n) out.push(list.slice(i, i + n)); return out; };
  const engineRule = (words, id) => ({ id, priority: 21,
    action: { type: "redirect", redirect: { regexSubstitution: "https://www.google.com/search?q=\\1&udm=50&safe=active" } },
    condition: { regexFilter: pbCapture(words), isUrlFilterCaseSensitive: false, requestDomains: PB_ENGINE_DOMAINS, resourceTypes: ["main_frame"] } });
  const socialRule = (words, id) => ({ id, priority: 31,
    action: { type: "redirect", redirect: { extensionPath: "/porn-block.html" } },
    condition: { regexFilter: pbRegex(words), isUrlFilterCaseSensitive: false, requestDomains: [...PB_ENGINE_DOMAINS, ...PB_SOCIAL_DOMAINS], resourceTypes: ["main_frame", "sub_frame", "xmlhttprequest"] } });
  const anyRule = (words, id) => ({ id, priority: 31,
    action: { type: "redirect", redirect: { regexSubstitution: chrome.runtime.getURL("search-check.html") + "#\\0" } },
    condition: { regexFilter: pbInside(words), isUrlFilterCaseSensitive: false,
      requestDomains: [...PB_ENGINE_DOMAINS, ...PB_SOCIAL_DOMAINS], resourceTypes: ["main_frame"] } });
  // A search with a context word is checked as a whole first (search-check.js decides).
  // Above the AI Mode allow (30), so a porn query opened as AI Mode is still checked.
  const pairRule = (words, id) => ({ id, priority: 31,
    action: { type: "redirect", redirect: { regexSubstitution: chrome.runtime.getURL("search-check.html") + "#\\0" } },
    condition: { regexFilter: pbWhole(words), isUrlFilterCaseSensitive: false,
      requestDomains: [...PB_ENGINE_DOMAINS, ...PB_SOCIAL_DOMAINS], resourceTypes: ["main_frame"] } });
  // Adds word groups; a group Chromium finds too big (2 KB compiled limit) is split in half and retried.
  const install = async (groups, make, first, last) => {
    const queue = [...groups]; let id = first;
    while (queue.length && id <= last) {
      const words = queue.shift();
      try { await chrome.declarativeNetRequest.updateDynamicRules({ addRules: [make(words, id)] }); id++; }
      catch (e) {
        if (words.length > 1 && /2KB/.test(e.message)) queue.unshift(words.slice(0, words.length >> 1), words.slice(words.length >> 1));
        else thureaError("porn search rule", e);
      }
    }
  };
  // Porn words: the block page everywhere, search engines included. Adult-health and other topic
  // words: Google AI Mode on the search engines.
  await install(chunk(pbStretch(PB_TOPIC_WORDS), 2), engineRule, PB_ENGINE_FIRST, PB_ENGINE_LAST);
  await install(chunk(pbStretch(PB_WORDS), 2), socialRule, PB_SOCIAL_FIRST, PB_SOCIAL_LAST);
  // "porn" (and porn sites' names) inside a longer word: "pornstar", "hotporn", "hentaihaven".
  // search-check.html lets the SFW ones ("foodporn", "unixporn") through.
  await install(chunk(pbStretch(thureaAdult.compound), 4), anyRule, PB_ANY_FIRST, PB_ANY_LAST);
  // Context words, and any word with numbers or * among its letters ("d1ck", "p0rn", "f*ck"):
  // search-check.html reads those with obscenity, which knows the disguised spellings.
  await install([[thureaAdult.disguised], ...chunk(pbStretch(PB_PAIR_WORDS), 2), ...chunk(pbStretch(PB_CHECK_WORDS), 2)], pairRule, PB_PAIR_FIRST, PB_PAIR_LAST);
  // Image searches of those words, adult topics, and anatomy go to the search check, which
  // blocks the image tab. A name such as "Moby Dick" is still read as a whole and can pass.
  const imageWords = [...new Set([...PB_WORDS, ...PB_CHECK_WORDS, ...PB_PAIR_WORDS, ...PB_TOPIC_WORDS,
    "anatomy", "anatomical", "reproductive", "genitalia"])];
  const pbImage = words => {
    const w = `(?:${words.join("|")})`;
    // The query word may already have consumed the "&" before the image flag, so the flag
    // can follow that "&" or stand on its own.
    const img = `(?:/images(?:/|$|\\?)|(?:[?&])?(?:tbm=isch|udm=2|ia=images|iax=images)(?:[=&]|$))`;
    const q = `(?:[?&](?:q|p|query|text|search_query)=[^&#]*(?:\\+|%20|%22|%2b|-)?${w}(?:[+&#-]|%20|%22|%2b|%3f|%21|$))`;
    return `^https?://[^#]*(?:${img}[^#]*${q}|${q}[^#]*${img}).*$`;
  };
  const imageRule = (words, id) => ({ id, priority: 31,
    action: { type: "redirect", redirect: { regexSubstitution: chrome.runtime.getURL("search-check.html") + "#\\0" } },
    condition: { regexFilter: pbImage(pbStretch(words)), isUrlFilterCaseSensitive: false,
      requestDomains: PB_ENGINE_DOMAINS, resourceTypes: ["main_frame"] } });
  await install(chunk(imageWords, 6), imageRule, PB_SEARCH_FIRST, PB_SEARCH_LAST);
  const aiAllow = { id: PB_AI_ALLOW, priority: 30, action: { type: "allow" },
    condition: { regexFilter: "^https://www\\.google\\.[a-z.]+/search\\?(?:[^#]*&)?udm=50(?:[&#]|$)", resourceTypes: ["main_frame"] } };
  const rules = [aiAllow];
// SafeSearch on, whatever the search page asks for.
  const safe = [
    ["^https://(?:www\\.|html\\.|lite\\.)?duckduckgo\\.com/", { kp: "1" }],
    ["^https://(?:www\\.|cn\\.)?bing\\.com/(?:search|images|videos)", { adlt: "strict" }],
    ["^https://(?:[a-z]+\\.)?search\\.yahoo\\.com/", { vm: "r" }],
    ["^https://search\\.brave\\.com/(?:search|images|videos)", { safesearch: "strict" }],
    ["^https://(?:www\\.)?google\\.[a-z.]+/(?:search|images)", { safe: "active" }]
  ].map(([regexFilter, params], i) => ({
    id: PB_SAFE_FIRST + i, priority: 19,
    action: { type: "redirect", redirect: { transform: { queryTransform: { addOrReplaceParams: Object.entries(params).map(([key, value]) => ({ key, value })) } } } },
    condition: { regexFilter, resourceTypes: ["main_frame"] }
  }));
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [...new Set([PB_AI_ALLOW, ...safe.map(r => r.id)])],
    addRules: [...rules, ...safe]
  });
}

syncPornLearned().catch(e => thureaError("porn learned", e));
syncPornSearch().catch(e => thureaError("porn search", e));

// Every search on the search engines and social sites is read here too (as it is made, before
// any rule above redirects it): a porn search starts the lockout (lockout-bg.js). Searches made
// inside Reddit, X and YouTube pages (no page load, so search-check.html never sees them) also
// send the tab to the block page. Typing suggestions on the search engines are not counted.
// Also X's in-app search (GraphQL SearchTimeline: variables={"rawQuery": ...}) and other apps'
// JSON parameters with a query in them.
const PB_JSON_KEYS = ["rawQuery", "query", "q", "searchQuery", "search_query", "text", "keyword", "term"];
const pbQueryOf = url => {
  try {
    const p = new URL(url).searchParams;
    const out = [...PB_QUERY_KEYS, "keyword", "term", "search", "searchQuery"].map(k => p.get(k)).filter(Boolean);
    const vars = p.get("variables");
    if (vars) { try { const v = JSON.parse(vars); for (const k of PB_JSON_KEYS) if (typeof v[k] === "string") out.push(v[k]); } catch {} }
    return out.join(" ");
  } catch { return ""; }
};
const pbHostIn = (host, list) => list.some(d => host === d || host.endsWith("." + d));
// Drop the blocked search from history, then restart this browser window as far as the
// extension can: a fresh window opens on the lock page and the old window closes, so the
// address, the page and the results are gone. The lockout still runs for its full time.
async function forgetBlockedSearch(tabId, url) {
  try { if (url && chrome.history) await chrome.history.deleteUrl({ url }); } catch {}
  try {
    if (chrome.history) {
      const recent = await chrome.history.search({ text: "", startTime: Date.now() - 15 * 60 * 1000, maxResults: 40 });
      for (const it of recent) {
        const q = pbQueryOf(it.url);
        if (q && thureaAdult.classify(q, { services: pbServices }) === "porn") await chrome.history.deleteUrl({ url: it.url });
      }
    }
  } catch {}
  try {
    if (chrome.browsingData && chrome.browsingData.removeCache)
      await chrome.browsingData.removeCache({ since: Date.now() - 15 * 60 * 1000 });
  } catch {}
  if (!(tabId >= 0)) return;
  const lock = chrome.runtime.getURL("lock.html");
  try {
    const tab = chrome.tabs.get ? await chrome.tabs.get(tabId) : null;
    if (tab && chrome.windows && chrome.windows.create && chrome.windows.remove) {
      await chrome.windows.create({ url: lock, focused: true, type: "normal" });
      await chrome.windows.remove(tab.windowId);
      return;
    }
    if (tab && chrome.tabs.remove) {
      await chrome.tabs.create({ windowId: tab.windowId, index: (tab.index || 0) + 1, url: lock, active: true });
      await chrome.tabs.remove(tabId);
      return;
    }
  } catch {}
  chrome.tabs.update(tabId, { url: lock }).catch(() => {});
}
chrome.webRequest.onBeforeRequest.addListener(d => {
  if (d.tabId < 0) return;
  let host = ""; try { host = new URL(d.url).hostname; } catch { return; }
  const social = pbHostIn(host, PB_SOCIAL_DOMAINS);
  if (!social && d.type !== "main_frame") return;
  // On X and Reddit more counts (opts.feed). Their suggestions are asked for at every letter, so
  // only a page load or X's own search request is a finished search.
  const feed = thureaAdult.isFeed(host) && (d.type === "main_frame" || /\/SearchTimeline\b/.test(d.url) ? true : "typing");
  const query = pbQueryOf(d.url);
  const kind = thureaAdult.classify(query, { services: pbServices, feed });
  if (kind !== "porn") {
    // An adult-topic or anatomy image search is blocked. It is not a porn search, so it does not lock.
    if (d.type === "main_frame" && thureaAdult.imageSearch(d.url) && (kind === "topic" || thureaAdult.anatomy(query)))
      chrome.tabs.update(d.tabId, { url: chrome.runtime.getURL("porn-block.html") }).catch(() => {});
    return;
  }
  // A medical or educational search on a search engine is not a bare sexual search. The image
  // tab is still the block page. Social sites have no SafeSearch, so those stay blocked.
  if (!social && thureaAdult.education(query)) {
    if (d.type === "main_frame" && thureaAdult.imageSearch(d.url))
      chrome.tabs.update(d.tabId, { url: chrome.runtime.getURL("porn-block.html") }).catch(() => {});
    return;
  }
  lockStrike().catch(e => thureaError("lockout", e));
  forgetBlockedSearch(d.tabId, d.url).catch(e => thureaError("porn search", e));
  if (d.type !== "main_frame") chrome.tabs.update(d.tabId, { url: chrome.runtime.getURL("porn-block.html") }).catch(() => {});
}, { urls: [...PB_SOCIAL_DOMAINS, ...PB_ENGINE_DOMAINS].flatMap(h => [`*://${h}/*`, `*://*.${h}/*`]),
     types: ["main_frame", "xmlhttprequest", "sub_frame"] });

// search-guard.js: porn typed into a page (Grok's prompt, X's or Reddit's own search box, any
// site's search or text box). The box is already emptied; this locks and shows the block page.
chrome.runtime.onMessage.addListener((msg, sender) => {
  if (msg.type !== "porn:typed" || !sender.tab) return;
  lockStrike().catch(e => thureaError("lockout", e));
  forgetBlockedSearch(sender.tab.id, sender.tab.url).catch(e => thureaError("porn search", e));
});
// search-guard.js asks whether escort and massage searches are let through (an adult's account).
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.type !== "adult:services") return;
  reply({ services: pbServices });
});

// blur.js asks whether a search is adult ("porn", "topic" or "").
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.type !== "adult:classify" || typeof msg.text !== "string") return;
  const text = msg.text.slice(0, 2000);
  reply({ kind: thureaAdult.classify(text, { services: pbServices }), cover: thureaAdult.cover(text, { services: pbServices }) });
});

// ── Is this host an adult site? (for blur.js: images from / linking to adult sites) ──
let pbSet = null;
const pbKnown = () => (pbSet ||= (async () => {
  const txt = await (await fetch(chrome.runtime.getURL("filters/porn-domains.txt"))).text();
  const s = new Set(txt.split("\n").filter(Boolean));
  for (const h of await pornLearnedHosts()) s.add(h);
  return s;
})().catch(e => { pbSet = null; throw e; }));
chrome.storage.onChanged.addListener((c, area) => { if (area === "local" && (c.pornLearned || c.adultSites)) pbSet = null; });
const pbIsAdult = (set, host) => {
  const h = host.replace(/^www\./, "");
  if (PB_NEVER.test(h) || pbServiceOk(h) || thureaVerify.isVerify(h)) return false;
  if (VPN_ADULT_HOST.test(h)) return true;
  const parts = h.split(".");
  for (let i = 0; i < parts.length - 1; i++) if (set.has(parts.slice(i).join("."))) return true;
  return false;
};
chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.type !== "adult:hosts" || !Array.isArray(msg.hosts)) return;
  pbKnown()
    .then(set => reply({ adult: msg.hosts.filter(h => typeof h === "string" && pbIsAdult(set, h)) }),
          () => reply({ adult: [] }));
  return true;
});
