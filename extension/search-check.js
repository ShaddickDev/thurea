// A search containing a word that needs the whole query ("dick", "sex", "tits", "escort"...)
// lands here first (pornblock-bg.js). The whole search decides where it goes:
//  - a sexual search word ("sex", "cum") or porn in context ("fuck dick", "big tits"), or
//    "porn" inside a word ("pornstar") → block page
//  - an image search of porn, an adult topic, or anatomy → block page
//  - an adult topic ("sexual health") on a search engine → Google AI Mode, images covered
//  - a name or an ordinary search ("Moby Dick", "Luke Shaddick") → the search itself,
//    with that word's last letter percent-encoded ("dic%6B") so the same rule doesn't catch it again.
//    Sites decode it back to the same search; SafeSearch is still forced on.
(() => {
  const target = location.hash.slice(1);
  let url;
  try { url = new URL(target); } catch { url = null; }
  if (!url || !/^https?:$/.test(url.protocol)) { location.replace(chrome.runtime.getURL("porn-block.html")); return; }
  const KEYS = ["q", "p", "query", "text", "search_query"];
  const query = KEYS.map(k => url.searchParams.get(k)).filter(Boolean).join(" ");
  const decide = services => {
    const kind = thureaAdult.classify(query, { services, feed: thureaAdult.isFeed(url.hostname) });
    const social = !/(^|\.)(google\.[a-z.]+|bing\.com|duckduckgo\.com|yahoo\.com|brave\.com|startpage\.com|ecosia\.org|yandex\.[a-z]+|qwant\.com)$/i.test(url.hostname);
    // An image search of porn, an adult topic, anatomy, or a medical query: the block page.
    if (thureaAdult.imageSearch(url.href) && (kind === "porn" || kind === "topic" || thureaAdult.anatomy(query) || thureaAdult.education(query))) {
      location.replace(chrome.runtime.getURL("porn-block.html"));
      return;
    }
    // A medical or educational search on a search engine: educational results only.
    // Not an ordinary search. Images on that page are covered by blur.js. SafeSearch stays on.
    if (thureaAdult.education(query) && !social) {
      location.replace("https://www.google.com/search?q=" + encodeURIComponent(query) + "&udm=50&safe=active");
      return;
    }
    // Porn: the block page, on every site. An adult topic on a search engine: Google AI Mode.
    // Images on that page are covered by blur.js. SafeSearch stays on.
    if (kind === "porn") { location.replace(chrome.runtime.getURL("porn-block.html")); return; }
    if (kind === "topic" && !social) {
      location.replace("https://www.google.com/search?q=" + encodeURIComponent(query) + "&udm=50&safe=active");
      return;
    }
    location.replace(thureaAdultPass(target));
  };
  chrome.storage.local.get({ familyAdult: false, vpnState: {} })
    .then(r => decide(r.familyAdult === true && !!r.vpnState && r.vpnState.allowed === true), () => decide(false));
})();
