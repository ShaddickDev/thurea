// node --test extension/tests/*.test.js
// The lockout counts time that really passed: changing the computer's clock doesn't end it.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const code = fs.readFileSync(path.join(__dirname, "../lockout-bg.js"), "utf8");
const MIN = 60000;

// A browser: `clock` is the computer's clock, `real` the time that really passed.
const browser = (store = {}) => {
  const b = { clock: Date.UTC(2026, 0, 5, 12), real: 0, store, rules: new Map() };
  b.start = () => {
    const mine = b.real, alarms = [];
    class FakeDate extends Date { constructor(...a) { super(...(a.length ? a : [b.clock])); } static now() { return b.clock; } }
    const chrome = {
      storage: { local: {
        get: async d => typeof d === "string" ? { [d]: store[d] } : Object.fromEntries(Object.entries(d).map(([k, v]) => [k, k in store ? store[k] : v])),
        set: async o => void Object.assign(store, o) } },
      declarativeNetRequest: { updateDynamicRules: async u => { u.removeRuleIds.forEach(i => b.rules.delete(i)); (u.addRules || []).forEach(r => b.rules.set(r.id, r)); } },
      alarms: { create() {}, clear() {}, onAlarm: { addListener: f => alarms.push(f) } },
      tabs: { query: async () => [], update: async () => {} },
      runtime: { getURL: p => p, sendNativeMessage() {}, lastError: null },
    };
    const ctx = vm.createContext({ chrome, Date: FakeDate, performance: { now: () => b.real - mine }, setInterval: () => 1, clearInterval() {},
      thureaError: (w, e) => { throw e; } });
    vm.runInContext(code + "\n;globalThis.api = { lockStrike, lockRun };", ctx);
    b.strike = () => ctx.api.lockStrike();
    b.tick = async () => { alarms.forEach(f => f({ name: "thurea-lock" })); await ctx.api.lockRun(() => {}); };
    return ctx.api.lockRun(() => {});
  };
  b.pass = async ms => { for (let t = 0; t < ms; t += 5000) { b.clock += 5000; b.real += 5000; await b.tick(); } };
  b.locked = () => b.rules.has(9970);
  return b;
};

test("a porn search locks for 5 real minutes, the next one for 10", async () => {
  const b = browser(); await b.start();
  assert.ok(!b.locked());
  await b.strike();
  assert.ok(b.locked());
  await b.pass(5 * MIN - 5000); assert.ok(b.locked());
  await b.pass(5000); assert.ok(!b.locked());
  await b.strike();
  await b.pass(9 * MIN); assert.ok(b.locked());
  await b.pass(MIN); assert.ok(!b.locked());
});

test("setting the clock forward or back changes nothing", async () => {
  for (const jump of [60 * MIN, 48 * 60 * MIN, -60 * MIN]) {
    const b = browser(); await b.start();
    await b.strike();
    b.clock += jump; await b.tick();
    assert.ok(b.locked(), String(jump));
    await b.pass(4 * MIN); assert.ok(b.locked(), String(jump));
    await b.pass(MIN); assert.ok(!b.locked(), String(jump));
  }
});

test("setting the clock forward and restarting the browser doesn't end it", async () => {
  const b = browser(); await b.start();
  await b.strike();
  b.clock += 60 * MIN; await b.start();
  assert.ok(b.locked());
  assert.ok(b.store.lockLeft >= 4 * MIN);
});

test("a lockout from an older version carries on after the update", async () => {
  const b = browser(); b.store.lockUntil = b.clock + 3 * MIN;
  await b.start();
  assert.ok(b.locked());
  await b.pass(3 * MIN);
  assert.ok(!b.locked());
});
