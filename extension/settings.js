// Thurea's Settings (the extension's options page): everything that applies everywhere, in one
// full page. The popup keeps what's about the page you're on. Settings are the same storage keys
// the popup used before, so updating keeps every choice.
"use strict";
const $ = id => document.getElementById(id);
const FAMILY_HOST = "com.thurea.family";
const askThurea = msg => new Promise(res =>
  chrome.runtime.sendNativeMessage(FAMILY_HOST, msg, r => res(chrome.runtime.lastError ? null : r)));
const el = (tag, props = {}, ...kids) => { const e = Object.assign(document.createElement(tag), props); e.append(...kids); return e; };
const fmt = n => (n || 0).toLocaleString();
const isFirefox = location.protocol === "moz-extension:";

// ── Sections: one at a time, from the address (#protection…) ──
const SECTIONS = [...document.querySelectorAll("main > section")].map(s => s.id.slice(2));
function show() {
  const name = SECTIONS.includes(location.hash.slice(1)) ? location.hash.slice(1) : "overview";
  for (const s of document.querySelectorAll("main > section")) s.classList.toggle("on", s.id === "s-" + name);
  for (const a of document.querySelectorAll("nav.side a")) {
    if (a.getAttribute("href") === "#" + name) a.setAttribute("aria-current", "page"); else a.removeAttribute("aria-current");
  }
  document.title = `Thurea Settings · ${document.querySelector(`#s-${name} > h1`)?.textContent || "Overview"}`;
  scrollTo(0, 0);
}
addEventListener("hashchange", show);
show();

// ── Plain switches: data-key = storage key, data-default = its default ──
for (const input of document.querySelectorAll("input[data-key]")) {
  const key = input.dataset.key, def = input.dataset.default === "true";
  chrome.storage.local.get({ [key]: def }).then(r => { input.checked = r[key]; });
  input.onchange = () => chrome.storage.local.set({ [key]: input.checked });
}

// ── Protection ──
(async () => {
  const enabled = $("enabled");
  const { enabled: on = true } = await chrome.storage.local.get("enabled");
  enabled.checked = on;
  enabled.onchange = () => chrome.storage.local.set({ enabled: enabled.checked });

  const { pornLearned = {} } = await chrome.storage.local.get("pornLearned");
  const managed = await chrome.storage.managed.get("pornBlock").catch(() => ({}));
  if (managed.pornBlock) $("pbState").textContent = "On · set by Thurea";
  const n = Object.keys(pornLearned).length;
  $("pbStats").textContent = "64,000+ harmful sites blocked" + (n ? `, and ${fmt(n)} more Thurea found.` : ".");
})();

const filtersStatus = $("filtersStatus");
function showFilters(st) {
  if (!st) { filtersStatus.textContent = "Not downloaded yet. They download a few minutes after Thurea starts."; return; }
  if (st.error) { filtersStatus.textContent = "Update failed: " + st.error; filtersStatus.className = "help err"; return; }
  filtersStatus.className = "help";
  const ago = Math.round((Date.now() - st.updated) / 60000);
  const when = ago < 1 ? "just now" : ago < 60 ? ago + " min ago" : ago < 1440 ? Math.round(ago / 60) + " h ago" : Math.round(ago / 1440) + " days ago";
  filtersStatus.textContent = `${fmt(st.rules)} blocking rules, hiding rules for ${fmt(st.sites)} sites. Updated ${when}` + (st.source === "bundled" ? " (built-in copy)." : ".");
}
chrome.storage.local.get("filterStatus").then(r => showFilters(r.filterStatus));
$("filtersUpdate").onclick = async e => {
  e.target.disabled = true;
  filtersStatus.textContent = "Updating from EasyList…";
  showFilters(await chrome.runtime.sendMessage({ type: "filters:update" }).catch(err => ({ error: String(err.message || err) })));
  e.target.disabled = false;
};

// ── Sites: the exceptions, each with a way to undo it ──
function siteList(box, items, empty, render) {
  box.replaceChildren();
  if (!items.length) { box.append(el("div", { className: "empty", textContent: empty })); return; }
  for (const it of items) box.append(render(it));
}
function item(label, button, onclick, detail) {
  const b = el("button", { className: "small", textContent: button });
  b.onclick = onclick;
  const what = el("span", { className: "what", textContent: label, title: label });
  if (detail) what.append(" ", el("code", { textContent: detail }));
  return el("div", { className: "list-item" }, what, b);
}
async function drawSites() {
  const all = await chrome.storage.local.get(null);
  const allowlist = all.allowlist || [], allowNav = all.allowNav || [];
  siteList($("pausedList"), allowlist, "None. Ads are blocked on every site.", host =>
    item(host, "Block ads again", () => chrome.storage.local.set({ allowlist: allowlist.filter(h => h !== host) })));
  siteList($("navList"), allowNav, "None. Pop-ups and ad redirects are blocked on every site.", host =>
    item(host, "Block again", () => chrome.storage.local.set({ allowNav: allowNav.filter(h => h !== host) })));
  const hides = Object.entries(all).filter(([k, v]) => k.startsWith("userHide:") && Array.isArray(v) && v.length);
  siteList($("hiddenList"), hides, "None. Use “Hide an element” in the toolbar button to hide something on a page.", ([k, v]) =>
    item(k.slice(9), "Show all again", () => chrome.storage.local.remove(k), `${v.length} element${v.length === 1 ? "" : "s"}`));
}
drawSites();
chrome.storage.onChanged.addListener((c, area) => {
  if (area === "local" && Object.keys(c).some(k => k === "allowlist" || k === "allowNav" || k.startsWith("userHide:"))) drawSites();
});

// ── Privacy ──
$("panic").onclick = async e => {
  e.target.disabled = true;
  await chrome.runtime.sendMessage({ type: "thurea:panic" }).catch(() => {});
  e.target.textContent = "Done";
};

// ── YouTube: SponsorBlock categories (used by sponsorblock.js) ──
const SB_CATS = [["sponsor", "Sponsor", "#00d400"], ["selfpromo", "Self-promo", "#ffff00"],
  ["interaction", "Subscribe reminders", "#cc00ff"], ["intro", "Intros", "#00ffff"], ["outro", "End cards", "#0202ed"],
  ["preview", "Previews/recaps", "#008fd6"], ["filler", "Filler", "#7300ff"], ["music_offtopic", "Non-music in music videos", "#ff9900"]];
chrome.storage.local.get({ sponsorSkip: true, sponsorCategories: ["sponsor", "selfpromo", "interaction"] }).then(st => {
  const on = $("sbOn"), box = $("sbCats");
  on.checked = st.sponsorSkip;
  on.onchange = () => { chrome.storage.local.set({ sponsorSkip: on.checked }); box.hidden = !on.checked; };
  box.hidden = !st.sponsorSkip;
  const chosen = new Set(st.sponsorCategories);
  for (const [id, label, color] of SB_CATS) {
    const c = el("input", { type: "checkbox", checked: chosen.has(id) });
    c.onchange = () => { c.checked ? chosen.add(id) : chosen.delete(id); chrome.storage.local.set({ sponsorCategories: [...chosen] }); };
    const dot = el("span", { className: "dot" });
    dot.style.background = color;
    box.append(el("label", {}, c, dot, label));
  }
});

// ── Twitch: the built-in scripts, and any Twitch userscripts you added ──
const isTwitchScript = s => /twitch/i.test(`${s.meta && s.meta.name} ${s.installedFrom || ""}`);
function switchRow(label, help, checked, onchange) {
  const input = el("input", { type: "checkbox", checked });
  input.setAttribute("aria-label", label);
  input.onchange = () => onchange(input.checked);
  const sw = el("label", { className: "switch" }, input, el("span", { className: "slider" }));
  return el("div", { className: "row" }, el("span", { className: "label" }, el("span", { textContent: label }), el("span", { className: "help", textContent: help })), sw);
}
async function drawUserscripts() {
  const { userscripts = [] } = await chrome.storage.local.get("userscripts");
  const { userScriptsAvailable = true } = await chrome.storage.session.get("userScriptsAvailable").catch(() => ({}));
  const tw = $("twList");
  tw.replaceChildren(
    el("div", { className: "row" }, el("span", { className: "label" }, el("span", { textContent: "Block Twitch ads" }), el("span", { className: "help", textContent: "Built in." })), el("span", { className: "pill good", textContent: "On" })),
    el("div", { className: "row" }, el("span", { className: "label" }, el("span", { textContent: "Collect channel points" }), el("span", { className: "help", textContent: "Built in: claims the bonus as soon as it appears." })), el("span", { className: "pill good", textContent: "On" })));
  for (const s of userscripts.filter(x => isTwitchScript(x) && !isBuiltIn(x))) {
    tw.append(switchRow(s.meta.name, "Your userscript.", s.enabled, async on => {
      const { userscripts: all = [] } = await chrome.storage.local.get("userscripts");
      const t = all.find(x => x.id === s.id);
      if (t) { t.enabled = on; await chrome.storage.local.set({ userscripts: all }); }
    }));
  }
  const mine = userscripts.filter(x => !isBuiltIn(x));
  $("usCount").textContent = mine.length ? `${mine.length} userscript${mine.length === 1 ? "" : "s"} (${mine.filter(x => x.enabled).length} on)` : "No userscripts of your own yet";
  $("usState").textContent = userScriptsAvailable === false
    ? "Userscripts are switched off in this browser. Manage userscripts shows how to turn them on."
    : "Install from Greasy Fork or any .user.js link, or write your own.";
  $("usState").className = "help" + (userScriptsAvailable === false ? " err" : "");
}
drawUserscripts();

// ── Family ──
async function drawFamily() {
  const s = await chrome.storage.local.get({ familyChild: null, familyBlocked: [], familyRestrict: 0, familyHelper: false, familyAdult: false });
  const card = $("famCard");
  card.replaceChildren();
  const row = (label, value, cls = "") => el("div", { className: "row" }, el("span", { className: "label", textContent: label }), el("span", { className: "pill " + cls, textContent: value }));
  $("famBtns").hidden = !s.familyHelper;
  if (!s.familyHelper && !s.familyChild) {
    $("famLead").textContent = "Thurea's family rules come from Thurea on this computer, which isn't installed here.";
    card.append(el("div", { className: "row" }, el("span", { className: "label" },
      el("span", { textContent: "Not a Thurea family computer" }),
      el("span", { className: "help", textContent: "With Thurea for Windows or Linux, a parent picks which sites a child can use, and the child can ask for more from here." }))));
    $("ovFamily").textContent = "Not set up on this computer.";
    return;
  }
  if (!s.familyChild) {
    $("famLead").textContent = "This is an adult's account, so the family's rules don't apply in this browser.";
    card.append(row("This account", "Adult", "good"));
    $("ovFamily").textContent = "An adult's account.";
    return;
  }
  $("famLead").textContent = `This is ${s.familyChild}'s account. A parent sets these rules in Thurea; a blocked site lets ${s.familyChild} ask for it.`;
  card.append(row("This account", s.familyChild),
    row("Sites that need a parent's OK", fmt(s.familyBlocked.length), s.familyBlocked.length ? "warn" : ""),
    row("YouTube", s.familyRestrict >= 2 ? "Strict restricted mode" : s.familyRestrict ? "Restricted mode" : "Not restricted", s.familyRestrict ? "warn" : ""));
  $("ovFamily").textContent = `${s.familyChild}'s account: family rules are on.`;
}
drawFamily();
chrome.storage.onChanged.addListener((c, area) => { if (area === "local" && (c.familyChild || c.familyBlocked || c.familyHelper || c.familyRestrict)) drawFamily(); });
$("famOpen").onclick = () => chrome.runtime.sendMessage({ type: "thurea:open", what: "family" }, r => {
  $("famNote").textContent = chrome.runtime.lastError || !r ? "Couldn't reach Thurea on this computer." : !r.ok ? (r.error || "That didn't work.") : r.message || "Opened in Thurea.";
});
$("famRefresh").onclick = async e => {
  e.target.disabled = true;
  const r = await chrome.runtime.sendMessage({ type: "family:refresh" }).catch(() => null);
  $("famNote").textContent = r && r.ok ? "Up to date." : "Couldn't check: " + ((r && r.error) || "no answer");
  e.target.disabled = false;
};

// ── Appearance: System by default; Thurea's own setting when Thurea is on this computer ──
const T = globalThis.thureaTheme;
const SWATCH = { auto: ["#dcd3fa", "#30283f"], light: ["#f4f1fb", "#dcd3fa"], dark: ["#16121f", "#30283f"], black: ["#000000", "#1d182b"] };
function drawLook() {
  const cur = T.current();
  const box = $("themes");
  box.replaceChildren();
  for (const [id, name] of T.THEMES) {
    const input = el("input", { type: "radio", name: "theme", value: id, checked: cur.theme === id });
    input.onchange = () => setLook({ theme: id });
    const sw = el("div", { className: "swatch" });
    const [a, b] = id === "expressive" ? [T.expressive(cur.accent, false)["--accent"], T.expressive(cur.accent, true)["--accent"]] : SWATCH[id];
    sw.append(el("span"), el("span"));
    sw.children[0].style.background = a; sw.children[1].style.background = b;
    box.append(el("label", { className: "theme" }, input, sw, el("div", { className: "name", textContent: name + (id === "auto" ? " (default)" : "") })));
  }
  $("accentBox").hidden = cur.theme !== "expressive";
  const acc = $("accents");
  acc.replaceChildren();
  for (const id of T.ACCENTS) {
    const input = el("input", { type: "radio", name: "accent", value: id, checked: cur.accent === id });
    input.setAttribute("aria-label", id);
    input.onchange = () => setLook({ accent: id });
    const dot = el("label", { className: "accent", title: id[0].toUpperCase() + id.slice(1) }, input);
    dot.style.background = T.expressive(id, true)["--accent"];
    acc.append(dot);
  }
  $("lookLead").textContent = cur.managed
    ? "The same setting as Thurea's window and tray on this computer: change it here or there."
    : "How Thurea looks in this browser. System follows your computer's light or dark mode.";
  const name = (T.THEMES.find(t => t[0] === cur.theme) || [, "System"])[1];
  $("ovLook").textContent = name + (cur.managed ? ", the same as Thurea on this computer." : ".");
}
async function setLook(look) {
  const r = await T.set(look);
  $("lookNote").textContent = r.ok ? "" : r.error;
  drawLook();
}
T.onchange = drawLook;
drawLook();

// Thurea on this computer: its theme, verse and animation settings, and whether it's protected.
(async () => {
  const h = await askThurea({ type: "home" });
  $("helperState").textContent = h && h.status ? "Installed" : "Not installed";
  if (!h || !h.status) { chrome.storage.local.remove("appLook"); return; }
  const p = h.prefs || {};
  await chrome.storage.local.set({ appLook: { theme: p.theme || "auto", accent: p.accent || "blue" } });
  $("appPrefs").hidden = false;
  for (const k of ["verses", "animation"]) {
    const box = $(`p-${k}`);
    box.checked = p[k] !== false;
    box.onchange = () => askThurea({ type: "prefs", key: k, on: box.checked });
  }
  const st = h.status;
  if (st.state === "ok") { $("ovTitle").textContent = "All safe here"; $("ovLine").textContent = "Thurea on this computer and this browser are both on. Filtering stays on: these settings cannot switch it off."; }
  else if (st.state) { $("ovSafe").classList.add("bad"); $("ovTitle").textContent = "Protection needs a look"; $("ovLine").textContent = st.line || "Open Thurea to see what to do."; }
})();

// ── Overview counts ──
chrome.storage.local.get(["blockStats", "enabled", "allowlist"]).then(({ blockStats, enabled = true, allowlist = [] }) => {
  const today = blockStats && blockStats.day === new Date().toDateString() ? blockStats.today : 0;
  $("ovToday").textContent = fmt(today);
  $("ovTotal").textContent = fmt(blockStats && blockStats.total);
  $("ovAds").textContent = !enabled ? "Off everywhere." : allowlist.length ? `On, paused on ${allowlist.length} site${allowlist.length === 1 ? "" : "s"}.` : "On everywhere.";
  if (!enabled) { $("ovSafe").classList.add("bad"); $("ovTitle").textContent = "Ad blocking is off"; $("ovLine").textContent = "Harmful sites are still blocked. Turn ad blocking on under Protection."; }
});

// ── Shortcuts ──
chrome.commands.getAll().then(cmds => {
  const box = $("keys");
  box.replaceChildren();
  for (const c of cmds.filter(c => c.description)) {
    const keys = c.shortcut ? c.shortcut.split("+").flatMap((k, i) => i ? ["+", el("kbd", { textContent: k })] : [el("kbd", { textContent: k })]) : [el("span", { className: "muted", textContent: "Not set" })];
    box.append(el("div", { className: "row" }, el("span", { className: "label", textContent: c.description }), el("span", {}, ...keys)));
  }
});
$("keysChange").onclick = () => {
  if (isFirefox) { $("keysNote").textContent = "In Firefox: open about:addons, click the gear, then Manage Extension Shortcuts."; return; }
  chrome.tabs.create({ url: "chrome://extensions/shortcuts" });
};

// ── About ──
const m = chrome.runtime.getManifest();
$("ver").textContent = m.version;
async function drawDiag() {
  const { bgLastError, bgStarted } = await chrome.storage.local.get(["bgLastError", "bgStarted"]);
  $("bgState").textContent = bgStarted ? `Running since ${new Date(bgStarted).toLocaleString()}.` : "Hasn't started yet.";
  $("errBox").hidden = !bgLastError;
  if (bgLastError) $("bgError").textContent = `${new Date(bgLastError.at).toLocaleString()}\n${bgLastError.msg}`;
}
drawDiag();
$("errClear").onclick = () => chrome.storage.local.remove("bgLastError").then(drawDiag);
