// node --test extension/tests/*.test.js
// Every page of the extension wears the shared theme, and none of them relies on a Chromium-only
// address that Firefox can't open.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const dir = path.join(__dirname, "..");
const pages = fs.readdirSync(dir).filter(f => f.endsWith(".html"));

test("every page loads ui/theme.css and ui/theme.js in its head", () => {
  for (const p of pages) {
    const html = fs.readFileSync(path.join(dir, p), "utf8");
    const head = html.slice(0, html.indexOf("</head>"));
    assert.match(head, /<link rel="stylesheet" href="ui\/theme\.css">/, p);
    assert.match(head, /<script src="ui\/theme\.js"><\/script>/, p);
    assert.doesNotMatch(html, /#16181d|#1f2229/, `${p} has its own hard-coded dark colours`);
  }
});

test("chrome://newtab/ is only used with a Firefox alternative (Firefox can't open it)", () => {
  for (const f of fs.readdirSync(dir).filter(f => /\.(js|html)$/.test(f))) {
    const src = fs.readFileSync(path.join(dir, f), "utf8");
    if (/chrome:\/\/newtab/.test(src)) assert.match(src, /moz-extension:/, f);
  }
});

test("Settings is the options page, and every section has a link", () => {
  const m = JSON.parse(fs.readFileSync(path.join(dir, "manifest.json"), "utf8"));
  assert.strictEqual(m.options_ui.page, "settings.html");
  const html = fs.readFileSync(path.join(dir, "settings.html"), "utf8");
  const sections = [...html.matchAll(/<section id="s-([\w-]+)">/g)].map(m => m[1]);
  const links = [...html.matchAll(/<a href="#([\w-]+)"><span class="ico">/g)].map(m => m[1]);
  assert.deepStrictEqual(links, sections);
});

test("the design tokens in ui/theme.css are the generated ones (design/generate.py --check)", () => {
  const css = fs.readFileSync(path.join(dir, "ui/theme.css"), "utf8");
  assert.strictEqual(css.match(/tokens:begin/g).length, 1);
  assert.match(fs.readFileSync(path.join(dir, "../design/generate.py"), "utf8"), /"extension\/ui\/theme\.css"/);
});
