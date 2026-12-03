// node --test extension/tests/*.test.js
// Identity and age verification pages (identity-verification.js): never blocked on any account.
// Only the verification address is listed, never the site that asked for the check.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
require("../identity-verification.js");
const { domains, isVerify } = globalThis.thureaVerify;
const ext = f => fs.readFileSync(path.join(__dirname, "..", f), "utf8");

test("same list as policy/identity-verification.txt", () => {
  const txt = fs.readFileSync(path.join(__dirname, "../../policy/identity-verification.txt"), "utf8")
    .split("\n").map(l => l.trim()).filter(l => l && !l.startsWith("#"));
  assert.deepStrictEqual([...domains].sort(), txt.sort());
});

test("none of them is on the porn list (the hosts file and porn-rules.json come from it)", () => {
  const porn = ext("filters/porn-domains.txt").split("\n").map(l => l.trim()).filter(Boolean);
  assert.deepStrictEqual(porn.filter(isVerify), []);
});

test("verification pages are matched by name, subdomains included", () => {
  for (const h of ["id2.onlyfans.com", "ID2.OnlyFans.com.", "www.id2.onlyfans.com", "age.yoti.com", "idv.ondato.com",
    "magic.veriff.me", "withpersona.com", "inquiry.withpersona.com"])
    assert.ok(isVerify(h), h);
});

test("the site that asked for the check stays blocked", () => {
  for (const h of ["onlyfans.com", "www.onlyfans.com", "public.onlyfans.com", "cdn2.onlyfans.com", "id2.onlyfans.com.evil.com",
    "notyoti.com", "yoti.com.example", "pornhub.com", ""])
    assert.ok(!isVerify(h), h);
});

test("loaded wherever pages are checked", () => {
  assert.match(ext("background-66.js"), /importScripts\([^)]*"identity-verification\.js"/);
  const m = JSON.parse(ext("manifest.json"));
  for (const script of ["content.js", "blur.js"]) {
    const cs = m.content_scripts.find(c => (c.js || []).includes(script));
    assert.ok(cs.js.indexOf("identity-verification.js") > -1 && cs.js.indexOf("identity-verification.js") < cs.js.indexOf(script), script);
  }
});

test("the allow rule sits above every block but the lockout", () => {
  const src = ext("pornblock-bg.js");
  const prio = Number(/PB_VERIFY_ALLOW, priority: (\d+)/.exec(src)[1]);
  const vpn = Number(/priority: (\d+), action,/.exec(ext("vpnguard.js"))[1]);
  const lock = Number(/LOCK_RULE, priority: (\d+)/.exec(ext("lockout-bg.js"))[1]);
  assert.ok(prio > vpn && prio > 90 && prio < lock, String(prio));
});
