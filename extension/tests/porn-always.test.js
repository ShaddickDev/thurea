// node --test extension/tests/*.test.js
// Porn searches are blocked everywhere and on every account (an adult's included): "porn" inside
// a longer word, spaced out or disguised, on search engines, social sites, Grok and other AI chats,
// and typed into a page's own search or prompt box. SFW compounds like foodporn and unixporn are let through.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
require("../lib/obscenity.min.js");
require("../adult-words.js");
require("../adult-services.js");
const { classify } = globalThis.thureaAdult, pass = globalThis.thureaAdultPass;
const read = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");
const both = q => [classify(q), classify(q, { services: true })];

const PORN = ["porn", "pornstar", "porn star", "pornstars", "pornography", "pornographic", "hotporn", "freeporn",
  "teenporn", "gayporn", "pornvideos", "pornos", "porno", "PORN", "p0rn", "pr0n", "p o r n", "p.o.r.n", "p*rn",
  "pooorn", "#porn", "r/porn", "porn.com", "best porn sites", "grok porn", "grok make porn", "porn ai",
  "porn reddit", "x porn", "food porn", "xxxvideos", "sexvideo", "sextape", "hentaihaven", "freeonlyfans",
  "xvideosfree", "nsfwgifs", "escort porn", "massageporn", "hookupporn"];
const SAFE = ["foodporn", "FoodPorn", "#foodporn", "r/foodporn", "unixporn", "r/unixporn", "unixporn rice",
  "earthporn", "r/EarthPorn", "cityporn", "spaceporn", "skyporn", "villageporn", "architectureporn",
  "mapporn", "cabinporn", "roomporn", "carporn", "battlestationporn", "foodporn recipes pasta",
  "apron", "pronounce", "pronto", "prone", "popcorn", "Pornic", "XXXTentacion", "Scorpion"];

test("porn is porn on every account: inside words, spaced out and disguised", () => {
  for (const q of PORN) assert.deepStrictEqual(both(q), ["porn", "porn"], q);
});

test("SFW porn compounds and look-alike words pass", () => {
  for (const q of SAFE) assert.deepStrictEqual(both(q), ["", ""], q);
});

test("the name fixes still hold", () => {
  for (const q of ["Luke Shaddick", "Moby Dick", "Dick Van Dyke", "blue tits", "Ford Escort",
    "Sussex", "Middlesex", "Scunthorpe", "analysis", "cocktail"])
    assert.strictEqual(classify(q), "", q);
  assert.strictEqual(classify("magna cum laude"), "porn");
  assert.strictEqual(classify("sex education"), "porn");
});

test("a SFW compound passed back to the site can't be caught again, and keeps its meaning", () => {
  const inside = new RegExp(thureaAdult.compound.map(w => w.replace(/[a-z]/g, "$&+")).join("|"), "i");
  for (const q of ["unixporn", "foodporn+pasta", "r%2Fearthporn"]) {
    const out = pass("https://www.reddit.com/search/?q=" + q);
    assert.strictEqual(new URL(out).searchParams.get("q"), decodeURIComponent(q.replace(/\+/g, " ")), q);
    assert.doesNotMatch(new URL(out).search, inside, q);
  }
});

test("the lists agree with the Rust core (crates/thurea-core/src/words.rs)", () => {
  const rs = fs.readFileSync(path.join(__dirname, "../../crates/thurea-core/src/words.rs"), "utf8");
  for (const [name, list] of [["safePorn", thureaAdult.safePorn], ["porn", thureaAdult.porn], ["safeWords", thureaAdult.safeWords],
    ["strongIn", thureaAdult.strongIn], ["strongStart", thureaAdult.strongStart]])
    for (const w of list) assert.ok(new RegExp(`[|"]${w}[|"]`).test(rs), `${name}: "${w}" is missing from words.rs`);
});

// The background's porn rules, built with a stand-in for the browser.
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
const hit = (list, url, type = "main_frame") => list.find(r => {
  const host = new URL(url).hostname, c = r.condition;
  if (c.resourceTypes && !c.resourceTypes.includes(type)) return false;
  if (c.requestDomains && !c.requestDomains.some(d => host === d || host.endsWith("." + d))) return false;
  return c.regexFilter && new RegExp(c.regexFilter, c.isUrlFilterCaseSensitive === false ? "i" : "").test(url);
});

test("porn words get the block page on search engines, social sites and Grok, not AI Mode", async () => {
  const list = await rules();
  for (const url of ["https://www.google.com/search?q=porn", "https://www.bing.com/search?q=free+porn",
    "https://duckduckgo.com/?q=porn+videos", "https://x.com/search?q=porn", "https://grok.com/?q=porn",
    "https://www.reddit.com/search/?q=porn", "https://www.instagram.com/explore/search/?q=porn"]) {
    const r = hit(list, url);
    assert.ok(r, url);
    assert.strictEqual(r.action.redirect.extensionPath, "/porn-block.html", url);
  }
  // X's in-page search suggestions.
  assert.ok(hit(list, "https://x.com/i/api/1.1/search/typeahead.json?q=porn", "xmlhttprequest"));
  // An adult topic still opens in AI Mode.
  assert.match(hit(list, "https://www.google.com/search?q=what+is+an+erection").action.redirect.regexSubstitution, /udm=50/);
  // A sexual search word is checked as a whole. "sex" itself always blocks, including "sex education".
  assert.match(hit(list, "https://www.google.com/search?q=sex").action.redirect.regexSubstitution, /search-check\.html/);
  assert.match(hit(list, "https://www.google.com/search?q=vagina").action.redirect.regexSubstitution, /search-check\.html/);
  assert.ok(hit(list, "https://www.google.com/search?q=dildo"));
});

test("porn inside a longer word goes to the search check, which the passed SFW search gets past", async () => {
  const list = await rules();
  for (const url of ["https://www.google.com/search?q=pornstar", "https://x.com/search?q=hotporn",
    "https://www.reddit.com/search/?q=unixporn", "https://grok.com/?q=hentaihaven"])
    assert.match(hit(list, url).action.redirect.regexSubstitution, /search-check\.html/, url);
  assert.strictEqual(hit(list, pass("https://www.reddit.com/search/?q=unixporn")), undefined);
});

test("the typing guard loads on every page after the word list", () => {
  const cs = JSON.parse(read("manifest.json")).content_scripts.find(c => (c.js || []).includes("search-guard.js"));
  assert.deepStrictEqual(cs.matches, ["<all_urls>"]);
  assert.deepStrictEqual(cs.js, ["lib/obscenity.min.js", "adult-words.js", "search-guard.js"]);
  assert.strictEqual(cs.run_at, "document_start");
});

// search-guard.js in a small stand-in page.
const page = (href = "https://grok.com/") => {
  const handlers = {}, sent = [];
  const document = { addEventListener: (t, f) => (handlers[t] ||= []).push(f), execCommand() {} };
  const ctx = vm.createContext({ thureaAdult, document, location: new URL(href), URLSearchParams, Event: class { constructor(t) { this.type = t; } },
    Object, setInterval() {}, chrome: { runtime: { id: "x", sendMessage: async m => { sent.push(m); return { services: false }; } } } });
  ctx.globalThis = ctx;
  vm.runInContext(read("search-guard.js"), ctx);
  const box = (value, tag = "TEXTAREA") => ({ nodeType: 1, tagName: tag, type: "text", value, isConnected: true,
    dispatchEvent() {}, closest: () => null });
  const fire = (t, e) => { e.stopped = false; e.preventDefault = () => { e.stopped = true; }; e.stopImmediatePropagation = () => {};
    for (const f of handlers[t] || []) f(e); return e; };
  return { sent: () => sent.filter(m => m.type === "porn:typed"), box, fire };
};

test("porn typed into Grok's prompt or X's search box is emptied, blocked and locks", () => {
  for (const text of ["make me some porn", "pornstar", "big tits video"]) {
    const p = page(), el = p.box(text);
    const e = p.fire("keydown", { key: "Enter", target: el });
    assert.ok(e.stopped, text);
    assert.strictEqual(el.value, "", text);
    assert.strictEqual(p.sent().length, 1, text);
  }
  // As you type: a finished word is enough.
  const p = page("https://x.com/explore"), el = p.box("free porn ", "INPUT");
  p.fire("input", { target: el });
  assert.strictEqual(el.value, "");
  assert.strictEqual(p.sent().length, 1);
});

test("the typing guard leaves ordinary text, SFW compounds and unfinished words alone", () => {
  for (const text of ["r/unixporn rice", "foodporn pasta", "Luke Shaddick", "Moby Dick", "joi"]) {
    const p = page(), el = p.box(text);
    if (text !== "joi") assert.ok(!p.fire("keydown", { key: "Enter", target: el }).stopped, text);
    else p.fire("input", { target: el });             // "joi" while typing "join"
    assert.strictEqual(el.value, text, text);
    assert.strictEqual(p.sent().length, 0, text);
  }
  const p = page(), pw = p.box("porn", "INPUT");
  pw.type = "password";
  assert.ok(!p.fire("keydown", { key: "Enter", target: pw }).stopped, "password boxes are never read");
});

test("a porn search in the address of a page that changes without loading is blocked", () => {
  const p = page("https://x.com/search?q=porn&src=typed_query");
  assert.strictEqual(p.sent().length, 1);
  assert.strictEqual(page("https://www.reddit.com/r/unixporn/search/?q=unixporn").sent().length, 0);
});
