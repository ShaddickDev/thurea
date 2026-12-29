// node --test extension/tests/*.test.js
// family-rules.js: a child's blocked sites go to the family block page (where the child can ask
// a parent), and pausing Thurea on a site never lets a blocked site through.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
require("../family-rules.js");
const F = globalThis.thureaFamilyRules;
const read = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");
const worker = JSON.parse(read("manifest.json")).background.service_worker;

test("an adult's account, or no Thurea, adds nothing", () => {
  assert.deepStrictEqual(F.build(null), { rules: [], sites: [] });
  assert.deepStrictEqual(F.build({ child: null, single: true }), { rules: [], sites: [] });
});

test("a blocked site opens the family block page, naming the site", () => {
  const { rules, sites } = F.build({ child: "Sam", blocked_sites: ["Instagram.com.", "tiktok.com", "tiktok.com", "not a site", ""], youtube_restrict: 0 });
  assert.deepStrictEqual(sites, ["instagram.com", "tiktok.com"]);
  const main = rules.filter(r => r.action.type === "redirect");
  assert.strictEqual(main.length, 2);
  assert.strictEqual(main[0].action.redirect.extensionPath, "/family-block.html?site=instagram.com");
  assert.deepStrictEqual(main[0].condition, { requestDomains: ["instagram.com"], resourceTypes: ["main_frame"] });
  const sub = rules.find(r => r.action.type === "block");
  assert.deepStrictEqual(sub.condition.requestDomains, sites);
  assert.ok(!sub.condition.resourceTypes.includes("main_frame"));
  assert.ok(sub.condition.resourceTypes.includes("sub_frame"));
  assert.ok(!rules.some(r => r.action.type === "modifyHeaders"));
});

test("YouTube Restricted Mode: Moderate or Strict", () => {
  const yt = n => F.build({ child: "Sam", blocked_sites: [], youtube_restrict: n }).rules.find(r => r.action.type === "modifyHeaders");
  assert.strictEqual(yt(1).action.requestHeaders[0].value, "Moderate");
  assert.strictEqual(yt(2).action.requestHeaders[0].value, "Strict");
  assert.ok(yt(1).condition.requestDomains.includes("youtube.com"));
  assert.strictEqual(F.build({ child: "Sam", blocked_sites: [], youtube_restrict: 0 }).rules.length, 0);
});

test("rule ids stay in the family's range and never repeat", () => {
  const many = Array.from({ length: 1200 }, (_, i) => `site${i}.example`);
  const { rules, sites } = F.build({ child: "Sam", blocked_sites: many, youtube_restrict: 2 });
  assert.strictEqual(sites.length, F.MAX_SITES);
  const ids = rules.map(r => r.id);
  assert.strictEqual(new Set(ids).size, ids.length);
  assert.ok(ids.every(F.ours));
});

test("pausing a site never beats the family's rules or the harmful-site blocker", () => {
  const allow = Number(read(worker).match(/const ALLOW_PRIORITY = (\d+);/)[1]);
  const porn = [...read("pornblock-bg.js").matchAll(/priority: (\d+)/g)].map(m => +m[1]);
  assert.ok(allow > 4, "beats ad and tracker blocking");
  assert.ok(porn.every(p => p > allow), "harmful-site rules outrank a paused site");
  assert.ok(F.PRIORITY > allow, "family rules outrank a paused site");
  assert.ok(F.PRIORITY < 1000, "the VPN guard still outranks the family's rules");
});

test("the family block page can be opened by a redirect and asks through the background", () => {
  const m = JSON.parse(read("manifest.json"));
  assert.ok(m.web_accessible_resources.some(w => w.resources.includes("family-block.html")));
  assert.match(read("family-block.js"), /type: "family:ask"/);
  assert.match(read("family.js"), /type: "ask", site/);
  assert.match(read(worker), /"family-rules.js", "family.js"/);
});

// family.js itself, with the helper answering `reply` and `stored` left from last time.
async function refresh(reply, stored) {
  const vm = require("node:vm");
  const local = { ...stored }, on = { addListener() {} };
  let session = [];
  const chrome = {
    runtime: { id: "x", onMessage: on, onStartup: on, onInstalled: on,
      sendNativeMessage: async () => { if (reply instanceof Error) throw reply; return reply; } },
    alarms: { create() {}, onAlarm: on },
    declarativeNetRequest: { getSessionRules: async () => session, updateSessionRules: async u => { session = u.addRules; } },
    storage: { local: { get: async () => ({ ...local }), set: async v => { Object.assign(local, v); } } },
  };
  const ctx = vm.createContext({ chrome, thureaFamilyRules: F, Date, console });
  vm.runInContext(read("family.js"), ctx);
  await vm.runInContext("familyRefresh()", ctx);
  return { local, session };
}

test("a child's rules stay when the helper doesn't answer", async () => {
  const sam = { child: "Sam", blocked_sites: ["tiktok.com"], youtube_restrict: 2 };
  const { local, session } = await refresh(sam, {});
  assert.strictEqual(local.familyChild, "Sam");
  for (const silent of [new Error("Native host has exited."), null, undefined, { ok: false, error: "unreadable" }]) {
    const again = await refresh(silent, local);
    assert.strictEqual(JSON.stringify(again.session), JSON.stringify(session));
    assert.strictEqual(again.local.familyChild, "Sam");
    assert.strictEqual(again.local.familyAdult, false);
  }
});

test("only the helper's answer lifts a child's rules, and no helper means no rules", async () => {
  const stored = { familyChild: "Sam", familyBlocked: ["tiktok.com"], familyRestrict: 2 };
  const lifted = await refresh({ child: null, single: false }, stored);
  assert.strictEqual(lifted.session.length, 0);
  assert.strictEqual(lifted.local.familyChild, null);
  assert.strictEqual((await refresh(new Error("not found"), {})).session.length, 0);
});
