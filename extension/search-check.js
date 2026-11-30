// A search containing a word that is only sometimes adult ("dick", "cum", "tits", "escort"...)
// lands here first (pornblock-bg.js). The whole search decides where it goes:
//  - porn in context ("fuck dick", "big tits")  → block page (Reddit, X, YouTube, TikTok)
//                                                  or Google AI Mode (search engines), as for porn words
//  - a name or an ordinary search ("Moby Dick", "cum laude", "Luke Shaddick") → the search itself,
//    with that word's last letter percent-encoded ("dic%6B") so the same rule doesn't catch it again.
//    Sites decode it back to the same search; SafeSearch is still forced on.
//  - on an adult's account, a search for an escort, a massage or a paid hook-up
//    ("escorts in Leeds", "vivastreet massage") → the search itself, as for a name.
(() => {
  const target = location.hash.slice(1);
  let url;
  try { url = new URL(target); } catch { url = null; }
  if (!url || !/^https?:$/.test(url.protocol)) { location.replace(chrome.runtime.getURL("porn-block.html")); return; }
  const KEYS = ["q", "p", "query", "text", "search_query"];
  const query = KEYS.map(k => url.searchParams.get(k)).filter(Boolean).join(" ");
  // On an adult's account (family.js) escort, massage and hook-up words don't count.
  const decide = services => {
    const kind = thureaAdult.classify(query, { services });
    const social = /(^|\.)(reddit\.com|x\.com|twitter\.com|youtube\.com|tiktok\.com)$/i.test(url.hostname);
    if (kind === "porn" || (kind === "topic" && !social)) {
      location.replace(social ? chrome.runtime.getURL("porn-block.html")
        : "https://www.google.com/search?q=" + encodeURIComponent(query) + "&udm=50&safe=active");
      return;
    }
    location.replace(thureaAdultPass(target));
  };
  chrome.storage.local.get({ familyAdult: false }).then(r => decide(r.familyAdult === true), () => decide(false));
})();
