// node --test extension/tests/*.test.js
// The block and lock screens' verses and quotes (encouragement.js) match policy/verses.json (NIV)
// and policy/quotes.json, and stay inside Biblica's NIV gratis-use terms.
const test = require("node:test");
const assert = require("node:assert");
const path = require("node:path");
require("../encouragement.js");
const e = globalThis.thureaEncouragement;
const verses = require(path.join(__dirname, "../../policy/verses.json"));
const quotes = require(path.join(__dirname, "../../policy/quotes.json"));

test("encouragement.js is up to date (python3 -I release/encouragement.py)", () => {
  assert.deepStrictEqual(e.verses, verses.verses.map(v => ({ ref: v.ref, text: v.text })));
  assert.deepStrictEqual(e.quotes, quotes.quotes.map(q => ({ text: q.text, by: q.by })));
  assert.strictEqual(e.abbreviation, verses.abbreviation);
  assert.strictEqual(e.notice, verses.notice);
});

test("NIV, with Biblica's notice, well under 500 verses", () => {
  assert.strictEqual(e.abbreviation, "NIV");
  assert.match(e.notice, /New International Version® NIV®/);
  assert.match(e.notice, /Biblica, Inc\./);
  assert.match(e.notice, /All rights reserved worldwide\./);
  const count = e.verses.reduce((n, v) => {
    const r = v.ref.match(/:(\d+)(?:[–-](\d+))?$/);
    return n + (r[2] ? r[2] - r[1] + 1 : 1);
  }, 0);
  assert.ok(count <= 500, `${count} verses`);
});

test("every quote says who said it", () => {
  assert.ok(e.quotes.length >= 5);
  for (const q of e.quotes) assert.ok(q.text.length > 10 && q.by.length > 2, q.text);
});
