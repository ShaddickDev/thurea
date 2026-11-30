// node --test extension/tests/*.test.js
// ui/theme.js: every page wears Thurea's Appearance setting, System (auto) by default, and
// Thurea's own setting wins when Thurea is on this computer.
const test = require("node:test");
const assert = require("node:assert");
require("../ui/theme.js");
const T = globalThis.thureaTheme;

test("System is the default, and anything unknown falls back to it", () => {
  assert.deepStrictEqual(T.DEFAULT, { theme: "auto", accent: "blue" });
  assert.deepStrictEqual(T.normalize(undefined), T.DEFAULT);
  assert.deepStrictEqual(T.normalize({ theme: "neon", accent: "teal" }), T.DEFAULT);
  assert.strictEqual(T.THEMES[0][0], "auto");
  assert.strictEqual(T.THEMES[0][1], "System");
});

test("the same five themes and five accents as Thurea's window (prefs.rs)", () => {
  const rs = require("node:fs").readFileSync(require("node:path").join(__dirname, "../../crates/thurea-agent/src/prefs.rs"), "utf8");
  const list = name => rs.match(new RegExp(`\\("${name}", &\\[([^\\]]*)\\]`))[1].match(/"(\w+)"/g).map(s => s.slice(1, -1));
  assert.deepStrictEqual(T.THEMES.map(t => t[0]), list("theme"));
  assert.deepStrictEqual(T.ACCENTS, list("accent"));
});

test("System follows the computer: light or dark", () => {
  assert.strictEqual(T.resolve({ theme: "auto" }, true).theme, "light");
  assert.strictEqual(T.resolve({ theme: "auto" }, false).theme, "");
  assert.strictEqual(T.resolve({ theme: "light" }, false).theme, "light");
  assert.strictEqual(T.resolve({ theme: "dark" }, true).theme, "");
  assert.strictEqual(T.resolve({ theme: "black" }, true).theme, "black");
});

test("Material You Expressive: its own shape and tonal colours, light or dark", () => {
  const dark = T.resolve({ theme: "expressive", accent: "green" }, false);
  const light = T.resolve({ theme: "expressive", accent: "green" }, true);
  assert.strictEqual(dark.shape, "expressive");
  assert.strictEqual(light.theme, "light");
  assert.match(dark.vars["--accent"], /oklch\(.* 150\)/);
  assert.notStrictEqual(dark.vars["--bg"], light.vars["--bg"]);
  assert.deepStrictEqual(T.resolve({ theme: "light" }, true).vars, {});
});

test("Thurea's setting wins over the extension's own", () => {
  assert.deepStrictEqual(T.pick({ theme: "black", accent: "rose" }, { theme: "light", accent: "blue" }), { theme: "black", accent: "rose" });
  assert.deepStrictEqual(T.pick(null, { theme: "light", accent: "blue" }), { theme: "light", accent: "blue" });
  assert.deepStrictEqual(T.pick(null, undefined), T.DEFAULT);
});
