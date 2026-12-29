// ── Porn sites inside other sites (wrapped.js) ──
// Loaded after pornblock-bg.js, whose lists say which sites are porn.
const PB_PROXY_MAIN = 9973, PB_PROXY_SUB = 9974;
chrome.declarativeNetRequest.updateDynamicRules({
  removeRuleIds: [PB_PROXY_MAIN, PB_PROXY_SUB],
  addRules: [
    { id: PB_PROXY_MAIN, priority: 22, action: { type: "redirect", redirect: { extensionPath: "/porn-block.html" } },
      condition: { requestDomains: thureaWrapped.proxies, resourceTypes: ["main_frame"] } },
    { id: PB_PROXY_SUB, priority: 22, action: { type: "block" },
      condition: { requestDomains: thureaWrapped.proxies, resourceTypes: PB_SUB_TYPES } }
  ]
}).catch(e => thureaError("web proxies", e));
// A translated or archived copy of a porn site: the block page.
chrome.webRequest.onBeforeRequest.addListener(d => {
  if (d.tabId < 0) return;
  const inside = thureaWrapped.hostsIn(d.url);
  if (!inside.length) return;
  pbKnown().then(set => {
    if (inside.some(h => pbIsAdult(set, h)))
      return chrome.tabs.update(d.tabId, { url: chrome.runtime.getURL("porn-block.html") });
  }).catch(e => thureaError("wrapped site", e));
}, { urls: thureaWrapped.wrappers.flatMap(h => [`*://${h}/*`, `*://*.${h}/*`]), types: ["main_frame", "sub_frame"] });
