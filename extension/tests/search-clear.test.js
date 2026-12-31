// node --test extension/tests/*.test.js
// A blocked search is deleted from history. When the browser lets the extension, a new window
// opens on the lock page and the old window closes. Tests without those APIs still see the tab
// sent to the lock page.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

require("../lib/obscenity.min.js");
require("../adult-words.js");
require("../adult-services.js");
const read = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");

test("a blocked search restarts the window when the browser allows it", async () => {
  const calls = [];
  let onRequest;
  const ev = { addListener() {} };
  const chrome = {
    runtime: { onMessage: ev, getURL: p => "chrome-extension://thurea/" + p },
    storage: { local: { get: async d => (typeof d === "object" && !Array.isArray(d) ? d : {}), set: async () => {} }, onChanged: ev },
    declarativeNetRequest: { getDynamicRules: async () => [], updateDynamicRules: async () => {} },
    webRequest: { onBeforeRequest: { addListener: f => { onRequest = f; } } },
    history: { deleteUrl: async ({ url }) => { calls.push(["delete", url]); }, search: async () => [] },
    browsingData: { removeCache: async () => { calls.push(["cache"]); } },
    tabs: {
      get: async id => ({ id, windowId: 7, index: 0, url: "https://www.google.com/search?q=sex" }),
      update: async () => { calls.push(["update"]); },
      create: async () => { calls.push(["tab"]); },
      remove: async () => { calls.push(["remove-tab"]); },
    },
    windows: {
      create: async spec => { calls.push(["window", spec.url]); return { id: 8 }; },
      remove: async id => { calls.push(["close", id]); },
    },
  };
  vm.runInContext(read("pornblock-bg.js"), vm.createContext({
    chrome, console, URL, thureaAdult, thureaServices, setTimeout, clearTimeout,
    thureaVerify: { isVerify: () => false, domains: ["example.org"] }, VPN_ADULT_HOST: /porn/, vpnAllowed: false,
    thureaError: (w, e) => { throw e || new Error(w); }, lockStrike: async () => {}, fetch: async () => ({ text: async () => "" }),
  }));
  onRequest({ tabId: 3, url: "https://www.google.com/search?q=sex", type: "main_frame" });
  await new Promise(r => setTimeout(r, 40));
  assert.ok(calls.some(c => c[0] === "delete"), JSON.stringify(calls));
  assert.ok(calls.some(c => c[0] === "window" && /lock\.html$/.test(c[1])), JSON.stringify(calls));
  assert.ok(calls.some(c => c[0] === "close" && c[1] === 7), JSON.stringify(calls));
  assert.ok(!calls.some(c => c[0] === "update"), JSON.stringify(calls));
});
