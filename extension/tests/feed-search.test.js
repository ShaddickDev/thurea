// node --test extension/tests/*.test.js
// Searches on X and Reddit: they have no SafeSearch, so more counts there than elsewhere.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
require("../lib/obscenity.min.js");
require("../adult-words.js");
require("../adult-services.js");
const { classify, feedPath } = globalThis.thureaAdult;
const read = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");
const cases = read("tests/feed-searches.txt").split("\n").filter(l => l && !l.startsWith("#"))
  .map(l => [l.slice(0, l.indexOf(" ")), l.slice(l.indexOf(" ") + 1)]);

test("X and Reddit: one-word porn searches count, ordinary searches don't", () => {
  assert.ok(cases.length > 60);
  for (const [want, q] of cases) {
    assert.strictEqual(classify(q, { feed: "typing" }) === "porn", want === "block", q + " (typing)");
    assert.strictEqual(classify(q, { feed: true }) === "porn", want !== "pass", q);
  }
  assert.strictEqual(classify("escorts", { feed: true, services: true }), "");
  assert.strictEqual(classify("nudes"), "porn", "nudes is blocked on every site");
  assert.strictEqual(classify("sex"), "porn", "sex is blocked on every site");
});

test("invisible characters and other alphabets count everywhere", () => {
  for (const q of ["p\u200Born", "po\u00ADrn", "порно", "ポルノ", "야동"]) assert.strictEqual(classify(q), "porn", q);
  for (const q of ["погода", "エロイーズ", "ヒエログリフ"]) assert.strictEqual(classify(q), "", q);
});

test("the lists agree with the Rust core", () => {
  const rs = fs.readFileSync(path.join(__dirname, "../../crates/thurea-core/src/words.rs"), "utf8");
  for (const [name, list] of Object.entries(thureaAdult.feedLists))
    assert.ok(rs.includes(`const ${name}: &str = "${list.join("|")}";`), name);
});

test("hashtags on X and communities on Reddit are read from the address", () => {
  assert.strictEqual(feedPath("https://x.com/hashtag/nudes?src=hash").text, "nudes");
  assert.strictEqual(feedPath("https://old.reddit.com/r/gonewild/top").text, "gonewild");
  assert.strictEqual(feedPath("https://x.com/r/porn"), null);          // a person called "r"
  assert.strictEqual(feedPath("https://example.com/hashtag/porn"), null);
  assert.strictEqual(feedPath("https://x.com/hashtag/%E0%A4%A"), null);  // broken address
});

// search-guard.js on an address, with nothing typed.
const opened = href => {
  const sent = [];
  const ctx = vm.createContext({ thureaAdult, document: { addEventListener() {} }, location: new URL(href), URLSearchParams, setInterval() {},
    chrome: { runtime: { id: "x", sendMessage: async m => { sent.push(m); return { services: false }; } } } });
  ctx.globalThis = ctx;
  vm.runInContext(read("search-guard.js"), ctx);
  return sent.some(m => m.type === "porn:typed");
};
test("opening a porn search, hashtag or community on X or Reddit is blocked", () => {
  for (const u of ["https://x.com/search?q=nudes&src=typed_query", "https://x.com/search?q=sex", "https://x.com/hashtag/tits",
    "https://twitter.com/hashtag/porn", "https://www.reddit.com/search/?q=naked+women", "https://www.reddit.com/r/gonewild/",
    "https://www.reddit.com/r/pics/search/?q=boobs", "https://old.reddit.com/r/nsfw"]) assert.ok(opened(u), u);
  for (const u of ["https://x.com/home", "https://x.com/search?q=moby%20dick", "https://x.com/hashtag/foodporn", "https://www.reddit.com/r/unixporn/",
    "https://www.reddit.com/r/linux/", "https://www.google.com/search?q=weather"]) assert.ok(!opened(u), u);
  assert.ok(opened("https://www.reddit.com/search/?q=sex+education"));
});

// The background's own reading of requests.
test("requests: X's search counts, its suggestions at every letter only for finished porn words", () => {
  let onRequest; const strikes = [];
  const ev = { addListener() {} };
  const chrome = {
    runtime: { onMessage: ev, getURL: p => p },
    storage: { local: { get: async d => (typeof d === "object" && !Array.isArray(d) ? d : {}), set: async () => {} }, onChanged: ev },
    declarativeNetRequest: { getDynamicRules: async () => [], updateDynamicRules: async () => {} },
    webRequest: { onBeforeRequest: { addListener: f => { onRequest = f; } } }, tabs: { update: async () => {} },
  };
  vm.runInContext(read("pornblock-bg.js"), vm.createContext({ chrome, console, URL, thureaAdult, thureaServices, setTimeout, clearTimeout,
    thureaVerify: { isVerify: () => false, domains: ["example.org"] }, VPN_ADULT_HOST: /porn/, vpnAllowed: false,
    thureaError: e => { throw e; }, lockStrike: async () => { strikes.push(1); }, fetch: async () => ({ text: async () => "" }) }));
  const blocked = (url, type = "xmlhttprequest") => { strikes.length = 0; onRequest({ tabId: 1, url, type }); return strikes.length > 0; };
  const x = q => "https://x.com/i/api/graphql/abc/SearchTimeline?variables=" + encodeURIComponent(JSON.stringify({ rawQuery: q }));
  assert.ok(blocked(x("sex")));
  assert.ok(blocked(x("nudes")));
  assert.ok(blocked(x("sex education")));
  assert.ok(blocked("https://x.com/i/api/1.1/search/typeahead.json?q=sex"));
  assert.ok(blocked("https://x.com/i/api/1.1/search/typeahead.json?q=nudes"));
  assert.ok(blocked("https://www.reddit.com/search/?q=tits", "main_frame"));
  assert.ok(blocked("https://www.youtube.com/results?search_query=tits", "main_frame"));
  assert.ok(!blocked("https://www.youtube.com/results?search_query=weather", "main_frame"));
});
