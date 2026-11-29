// node --test extension/tests/*.test.js
// The account manager's sites (accounts-catalog.js): clean records, sign-in pages on the site's
// own hosts only, and the same list as the Android app (Accounts.java).
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
require("../accounts-catalog.js");
const A = globalThis.thureaAccounts;

test("accounts keep an email and nothing secret", () => {
  assert.deepStrictEqual(A.clean({ service: "google", email: " Me@Gmail.com ", password: "x" }), { service: "google", email: "me@gmail.com" });
  assert.strictEqual(A.clean({ service: "google", email: "not an email" }), null);
  assert.strictEqual(A.clean({ service: "other", email: "a@b.co", url: "http://plain.example/login" }), null);
  assert.strictEqual(A.clean({ service: "other", email: "a@b.co", url: "javascript:alert(1)" }), null);
  assert.deepStrictEqual(A.clean({ service: "other", email: "a@b.co", url: "https://site.example/login" }),
    { service: "other", email: "a@b.co", url: "https://site.example/login" });
});

test("sign-in pages are https, carry the email, and are on the site's own hosts", () => {
  for (const s of A.SERVICES) {
    const acct = { service: s.id, email: "me+test@example.com" };
    const u = new URL(A.signInUrl(acct));
    assert.strictEqual(u.protocol, "https:", s.id);
    assert.ok(A.hostsFor(acct).includes(u.hostname), `${s.id}: ${u.hostname} not in its hosts`);
    assert.ok(u.href.includes(encodeURIComponent("me+test@example.com")), s.id);
    assert.strictEqual(new URL(s.addKey).protocol, "https:", s.id);
  }
  assert.deepStrictEqual(A.hostsFor({ service: "other", email: "a@b.co", url: "https://login.site.example/x" }), ["login.site.example"]);
});

test("the Android app has the same sites", () => {
  const java = fs.readFileSync(path.join(__dirname, "../../android/src/com/thurea/guard/Accounts.java"), "utf8");
  const found = [...java.matchAll(/new Service\("([^"]+)", "([^"]+)",\s*"([^"]+)",\s*"([^"]+)"\)/g)]
    .map(m => ({ id: m[1], name: m[2], signIn: m[3], addKey: m[4] }));
  assert.deepStrictEqual(found, A.SERVICES.map(({ id, name, signIn, addKey }) => ({ id, name, signIn, addKey })));
});
