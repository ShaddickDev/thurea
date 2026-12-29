// node --test extension/tests/*.test.js
// Porn sites opened inside a translator, archive or web proxy.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
require("../wrapped.js");
const { hostsIn, proxies, wrappers } = globalThis.thureaWrapped;
const root = path.join(__dirname, "../..");
const known = new Set(fs.readFileSync(path.join(root, "extension/filters/porn-domains.txt"), "utf8").split("\n"));
const adult = url => hostsIn(url).some(h => h.split(".").some((_, i, p) => known.has(p.slice(i).join("."))));

test("a wrapped porn site is seen", () => {
  for (const url of [
    "https://www-pornhub-com.translate.goog/?_x_tr_sl=en&_x_tr_tl=fr",
    "https://translate.google.com/translate?sl=auto&tl=en&u=https://www.pornhub.com/",
    "https://translate.google.com/translate?u=pornhub.com",
    "https://translate.google.com/website?sl=en&u=https%3A%2F%2Fwww.pornhub.com%2Fvideo",
    "https://translate.google.com/website?u=https%253A%252F%252Fwww.pornhub.com",
    "https://web.archive.org/web/20240101000000/https://www.pornhub.com/",
    "https://web.archive.org/web/2024*/pornhub.com",
    "https://web.archive.org/web/2024id_/http://pornhub.com:80/x",
    "https://archive.ph/newest/https://www.xvideos.com/",
    "https://webcache.googleusercontent.com/search?q=cache:pornhub.com",
    "https://translated.turbopages.org/proxy_u/en-ru.ru.abc/https/www.pornhub.com/",
    "https://r.jina.ai/https://www.pornhub.com",
  ]) assert.ok(adult(url), url);
});

test("ordinary wrapped pages and other sites pass", () => {
  for (const url of [
    "https://en-wikipedia-org.translate.goog/wiki/Shield",
    "https://translate.google.com/?sl=en&tl=fr&text=good%20morning",
    "https://web.archive.org/web/2024/https://www.bbc.co.uk/news",
    "https://archive.ph/abcde",
  ]) assert.ok(!adult(url), url);
  assert.deepStrictEqual(hostsIn("https://www.example.com/?u=https://pornhub.com"), []);
  assert.deepStrictEqual(hostsIn("not an address"), []);
});

test("a dash in the site's own name survives Google's spelling", () => {
  assert.ok(hostsIn("https://www-my--site-com.translate.goog/").includes("www.my-site.com"));
});

test("the proxy list is the one phones and the hosts file use", () => {
  const txt = fs.readFileSync(path.join(root, "policy/web-proxies.txt"), "utf8").split("\n").filter(l => l && !l.startsWith("#"));
  assert.deepStrictEqual([...proxies].sort(), txt.sort());
  assert.ok(!wrappers.some(w => proxies.includes(w)));
});
