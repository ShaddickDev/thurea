// node --test extension/tests/*.test.js
// Medical and adult-topic searches: educational results only where a search already showed
// results. Sexual words stay blocked. Image searches of those subjects are the block page,
// and images on the educational page are covered. No safe phrase is added.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
require("../lib/obscenity.min.js");
require("../adult-words.js");
require("../adult-services.js");
const { classify, imageSearch, anatomy, cover, education, educationPending } = globalThis.thureaAdult;
const read = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");

test("sexual words and the old safe phrases stay blocked", () => {
  for (const q of ["sex", "sexy", "vagina", "penis", "ejaculation", "bj", "sex education", "what is a vagina",
    "vagina anatomy", "penis anatomy", "sex education images"])
    assert.strictEqual(classify(q), "porn", q);
  for (const q of ["sex education", "sex ed", "what is a vagina", "vagina anatomy", "penis anatomy"])
    assert.ok(education(q), q);
  for (const q of ["sex", "sexy", "vagina", "penis", "ejaculation", "bj", "sex education pics", "vagina photos"])
    assert.ok(!education(q), q);
  assert.ok(educationPending("sex "));
  assert.ok(educationPending("vagina anat"));
  assert.ok(!educationPending("sexy"));
  assert.strictEqual(classify("sexual health"), "topic");
  assert.strictEqual(classify("what is an erection"), "topic");
  assert.strictEqual(classify("genital anatomy"), "topic");
  assert.strictEqual(classify("Moby Dick"), "");
  const phrases = read("adult-words.js").match(/const SAFE_PHRASES = list\(([\s\S]*?)\);/)[1];
  assert.doesNotMatch(phrases, /sex education|sex ed|same sex/);
});

test("anatomy image searches are recognised, and ordinary image searches are not adult by themselves", () => {
  assert.ok(imageSearch("https://www.google.com/search?q=sexual+health&tbm=isch"));
  assert.ok(imageSearch("https://www.google.com/search?q=sexual+health&udm=2"));
  assert.ok(imageSearch("https://www.bing.com/images/search?q=condoms"));
  assert.ok(imageSearch("https://duckduckgo.com/?q=erection&iax=images&ia=images"));
  assert.ok(!imageSearch("https://www.google.com/search?q=sexual+health&udm=50&safe=active"));
  assert.ok(anatomy("human anatomy"));
  assert.ok(anatomy("reproductive system"));
  assert.ok(!anatomy("sexual health"));
  assert.ok(cover("sexual health"));
  assert.ok(cover("human anatomy"));
  assert.ok(!cover("cats"));
  assert.strictEqual(classify("human anatomy"), "");
});

const rules = () => {
  const added = [];
  const ev = { addListener() {} };
  const chrome = {
    runtime: { onMessage: ev, getURL: p => "chrome-extension://thurea/" + p },
    storage: { local: { get: async d => (typeof d === "object" && !Array.isArray(d) ? d : {}), set: async () => {} }, onChanged: ev },
    declarativeNetRequest: { getDynamicRules: async () => [], updateDynamicRules: async u => { added.push(...(u.addRules || [])); } },
    webRequest: { onBeforeRequest: ev }, tabs: { update: async () => {} },
  };
  const ctx = vm.createContext({ chrome, console, URL, thureaAdult, thureaServices, setTimeout, clearTimeout,
    thureaVerify: { isVerify: () => false, domains: ["example.org"] }, VPN_ADULT_HOST: /porn/, vpnAllowed: false,
    thureaError: e => { throw e; }, lockStrike: async () => {}, fetch: async () => ({ text: async () => "" }) });
  vm.runInContext(read("pornblock-bg.js") + "\n;globalThis.syncPornSearch = syncPornSearch;", ctx);
  return ctx.syncPornSearch().then(() => added);
};
const winner = (list, url) => list.filter(r => {
  const host = new URL(url).hostname, c = r.condition || {};
  if (c.resourceTypes && !c.resourceTypes.includes("main_frame")) return false;
  if (c.requestDomains && !c.requestDomains.some(d => host === d || host.endsWith("." + d))) return false;
  return c.regexFilter && new RegExp(c.regexFilter, c.isUrlFilterCaseSensitive === false ? "i" : "").test(url);
}).sort((a, b) => (b.priority || 0) - (a.priority || 0))[0];

test("image searches of adult topics and anatomy go to the search check, above AI Mode", async () => {
  const list = await rules();
  for (const url of [
    "https://www.google.com/search?q=sexual+health&tbm=isch",
    "https://www.google.com/search?q=what+is+an+erection&udm=2",
    "https://www.bing.com/images/search?q=condoms",
    "https://www.google.com/search?q=human+anatomy&tbm=isch",
    "https://www.google.com/search?q=vagina&tbm=isch",
    "https://www.google.com/search?q=penis&udm=2",
  ]) {
    const r = winner(list, url);
    assert.ok(r, url);
    assert.match(r.action.redirect.regexSubstitution, /search-check\.html/, url);
  }
  // A web search of an adult topic still opens in AI Mode. A bare sexual search is still checked.
  assert.match(winner(list, "https://www.google.com/search?q=what+is+an+erection").action.redirect.regexSubstitution, /udm=50/);
  assert.match(winner(list, "https://www.google.com/search?q=sex").action.redirect.regexSubstitution, /search-check\.html/);
  assert.match(winner(list, "https://www.google.com/search?q=sex+education").action.redirect.regexSubstitution, /search-check\.html/);
  // AI Mode itself cannot be used to open a sexual word.
  assert.match(winner(list, "https://www.google.com/search?q=vagina&udm=50&safe=active").action.redirect.regexSubstitution, /search-check\.html/);
  assert.strictEqual(winner(list, "https://www.google.com/search?q=sexual+health&udm=50&safe=active").action.type, "allow");
});

const decide = href => new Promise(resolve => {
  const location = { hash: "#" + href, replace: resolve };
  const chrome = {
    runtime: { getURL: p => "chrome-extension://thurea/" + p },
    storage: { local: { get: async () => ({ familyAdult: false, vpnState: {} }) } },
  };
  vm.runInNewContext(read("search-check.js"), { location, chrome, URL, thureaAdult, thureaAdultPass });
});

test("the search check blocks image tabs and keeps bare sexual searches on the block page", async () => {
  assert.match(await decide("https://www.google.com/search?q=sex"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=sexy"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=vagina"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=penis"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=ejaculation"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=bj"), /porn-block\.html/);
  for (const q of ["sex+education", "what+is+a+vagina", "vagina+anatomy", "penis+anatomy"]) {
    const dest = await decide("https://www.google.com/search?q=" + q);
    assert.match(dest, /udm=50/, q);
    assert.match(dest, /safe=active/, q);
    assert.doesNotMatch(dest, /porn-block/, q);
  }
  assert.match(await decide("https://www.google.com/search?q=sex+education&tbm=isch"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=vagina+anatomy&udm=2"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=sex+education+pics"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=sexual+health&tbm=isch"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=human+anatomy&tbm=isch"), /porn-block\.html/);
  assert.match(await decide("https://www.google.com/search?q=sexual+health"), /udm=50/);
  assert.match(await decide("https://www.google.com/search?q=sexual+health"), /safe=active/);
  const passed = await decide("https://www.google.com/search?q=Moby+Dick&tbm=isch");
  assert.strictEqual(new URL(passed).searchParams.get("q"), "Moby Dick");
  assert.doesNotMatch(passed, /porn-block/);
});

test("typing a medical search is not blocked, and a bare sexual search still is", () => {
  const handlers = {}, sent = [];
  const document = { addEventListener: (t, f) => (handlers[t] ||= []).push(f), execCommand() {} };
  const ctx = vm.createContext({ thureaAdult, document, location: new URL("https://www.google.com/"), URLSearchParams,
    Event: class { constructor(t) { this.type = t; } }, Object, setInterval() {},
    chrome: { runtime: { id: "x", sendMessage: async m => { sent.push(m); return { services: false }; } } } });
  ctx.globalThis = ctx;
  vm.runInContext(read("search-guard.js"), ctx);
  const box = value => ({ nodeType: 1, tagName: "INPUT", type: "text", value, isConnected: true, dispatchEvent() {}, closest: () => null });
  const fire = (t, e) => { e.stopped = false; e.preventDefault = () => { e.stopped = true; }; e.stopImmediatePropagation = () => {};
    for (const f of handlers[t] || []) f(e); return e; };
  const med = box("sex education");
  assert.ok(!fire("keydown", { key: "Enter", target: med }).stopped);
  assert.strictEqual(med.value, "sex education");
  const bare = box("sex");
  assert.ok(fire("keydown", { key: "Enter", target: bare }).stopped);
  assert.strictEqual(bare.value, "");
});

test("images on an adult or anatomy results page are covered, and the lockout step is unchanged", () => {
  const blur = read("blur.js");
  assert.match(blur, /brightness\(0\)/);
  assert.doesNotMatch(blur, /data-thurea-blur-strict[\s\S]{0,200}blur\(40px\)/);
  assert.match(read("lockout-bg.js"), /LOCK_STEP = 5 \* 60 \* 1000/);
});
