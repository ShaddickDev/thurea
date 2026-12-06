// node --test extension/tests/*.test.js
// Escort, massage and hook-up advert sites (adult-services.js): let through on an adult's account
// only, and their search words don't count there. A child's account blocks them as before.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
require("../lib/obscenity.min.js");
require("../adult-words.js");
require("../adult-services.js");
const { classify } = globalThis.thureaAdult, { domains, isService } = globalThis.thureaServices;

test("same list as policy/adult-services.txt", () => {
  const txt = fs.readFileSync(path.join(__dirname, "../../policy/adult-services.txt"), "utf8")
    .split("\n").map(l => l.trim()).filter(l => l && !l.startsWith("#"));
  assert.deepStrictEqual([...domains].sort(), txt.sort());
});

test("sites are matched by name, subdomains included", () => {
  for (const h of ["vivastreet.co.uk", "www.vivastreet.co.uk", "WWW.VIVASTREET.CO.UK", "london.vivastreet.co.uk",
    "www.massagerepublic.com", "tryst.link"])
    assert.ok(isService(h), h);
  for (const h of ["notvivastreet.co.uk", "vivastreet.co.uk.evil.com", "pornhub.com", "eros.com.example", "google.com", ""])
    assert.ok(!isService(h), h);
});

test("an adult's service searches search normally", () => {
  for (const q of ["escorts in Leeds", "escort girls Manchester", "vivastreet escorts", "massage near me",
    "hookup tonight", "hot massage", "independent escort", "hookers london"])
    assert.strictEqual(classify(q, { services: true }), "", q);
});

test("porn is still porn on an adult's account", () => {
  for (const q of ["escort porn", "massage porn", "hookup sex video", "escort xxx", "big tits escort", "pornhub"])
    assert.strictEqual(classify(q, { services: true }), "porn", q);
});

test("a child's account (or no answer) still counts service searches", () => {
  for (const q of ["escort girls Manchester", "hookup girls", "hot escorts"]) {
    assert.strictEqual(classify(q), "porn", q);
    assert.strictEqual(classify(q, { services: false }), "porn", q);
  }
});

test("AdultWork is not let through: it sells porn clips and webcam shows as well as adverts", () => {
  assert.ok(!isService("adultwork.com") && !isService("www.adultwork.com"));
  const core = fs.readFileSync(path.join(__dirname, "../../policy/blocklist.txt"), "utf8").split("\n");
  assert.ok(core.includes("adultwork.com"), "adultwork.com is on the core blocklist (every account)");
});
