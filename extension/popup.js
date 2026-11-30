// The popup: the page you're on (this site, its videos, its sound). Settings that apply
// everywhere are in Settings (settings.html). The header and Thurea's card are home.js.
"use strict";
const $ = id => document.getElementById(id);
const openSettings = section => {
  chrome.tabs.create({ url: chrome.runtime.getURL("settings.html" + (section ? "#" + section : "")) });
  window.close();
};
$("openSettings").onclick = () => openSettings();
$("settingsBtn").onclick = () => openSettings();
$("videoSettings").onclick = () => openSettings("video");
$("panic").onclick = async () => { await chrome.runtime.sendMessage({ type: "thurea:panic" }).catch(() => {}); window.close(); };

// Tabs: reopen the last one.
let currentTab = "site";
function showTab(name) {
  if (!document.querySelector(`#tabs button[data-tab="${CSS.escape(name)}"]`)) name = "site";
  currentTab = name;
  for (const b of document.querySelectorAll("#tabs button")) b.setAttribute("aria-selected", String(b.dataset.tab === name));
  for (const p of document.querySelectorAll(".panel")) p.hidden = p.dataset.panel !== name;
  chrome.storage.local.set({ popupTab: name });
}
for (const b of document.querySelectorAll("#tabs button")) b.onclick = () => showTab(b.dataset.tab);
chrome.storage.local.get({ popupTab: "site" }).then(r => showTab(r.popupTab));

const fmtCount = n => (n || 0).toLocaleString();
const hostOf = url => { try { return new URL(url).hostname.replace(/^www\./, ""); } catch { return ""; } };

// A child's account, or ad blocking switched off everywhere: said at the top.
chrome.storage.local.get({ familyChild: null, familyBlocked: [], familyRestrict: 0, enabled: true }).then(s => {
  if (s.familyChild) {
    $("familyBanner").hidden = false;
    $("familyTitle").textContent = `${s.familyChild}'s account`;
    const bits = [];
    if (s.familyBlocked.length) bits.push(`${s.familyBlocked.length} site${s.familyBlocked.length === 1 ? " needs" : "s need"} a parent's OK`);
    if (s.familyRestrict) bits.push(`YouTube ${s.familyRestrict >= 2 ? "strict" : "restricted"} mode`);
    $("familyLine").textContent = bits.length ? bits.join(" · ") : "Your family's rules are on.";
  }
  $("offBanner").hidden = s.enabled !== false;
});

(async () => {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  let web = false;
  try { web = /^https?:$/.test(new URL(tab.url).protocol); } catch {}
  const host = web ? hostOf(tab.url) : "";
  $("host").textContent = host || "This page";
  if (web && tab.favIconUrl && /^(https?|data):/.test(tab.favIconUrl)) { $("favicon").src = tab.favIconUrl; $("favicon").hidden = false; }
  $("copyUrl").onclick = () => { navigator.clipboard.writeText(tab.url || "").catch(() => {}).finally(() => window.close()); };

  // ── Counts ──
  const { blockStats } = await chrome.storage.local.get("blockStats");
  const today = blockStats && blockStats.day === new Date().toDateString() ? blockStats.today : 0;
  $("statToday").textContent = fmtCount(today);
  $("statTotal").textContent = fmtCount(blockStats && blockStats.total);

  // ── Ad blocking on this site (the pause list) ──
  const { enabled = true, allowlist = [] } = await chrome.storage.local.get(["enabled", "allowlist"]);
  const siteOn = $("siteOn"), pill = $("sitePill");
  const renderSite = () => {
    const paused = allowlist.includes(host);
    siteOn.checked = enabled && !paused;
    pill.textContent = !web ? "Not a website" : !enabled ? "Off everywhere" : paused ? "Paused here" : "Protected";
    pill.className = "pill " + (!web ? "" : !enabled || paused ? "warn" : "good");
  };
  renderSite();
  if (!web || !host || !enabled) siteOn.disabled = true;
  siteOn.onchange = async () => {
    const i = allowlist.indexOf(host);
    if (siteOn.checked && i >= 0) allowlist.splice(i, 1);
    if (!siteOn.checked && i < 0) allowlist.push(host);
    await chrome.storage.local.set({ allowlist });
    renderSite();
    chrome.tabs.reload(tab.id);
  };

  // ── Site protection (automatic per site, or switched on here; never off) ──
  const adult = $("adult"), adultMode = $("adultMode");
  const state = web ? await chrome.tabs.sendMessage(tab.id, { type: "thureaState" }).catch(() => null) : null;
  if (!state || !enabled || allowlist.includes(host)) {
    adult.disabled = true;
    adult.checked = true;
    adultMode.textContent = state ? "(paused here)" : "(always on)";
  } else if (state.adult) {
    adult.checked = true;
    adult.disabled = true;
    adultMode.textContent = "(always on)";
  } else {
    adult.checked = false;
    adultMode.textContent = "";
  }
  adult.onchange = async () => {
    if (!adult.checked) return;
    const { adultSites = {} } = await chrome.storage.local.get("adultSites");
    adultSites[host] = true;
    await chrome.storage.local.set({ adultSites });
    chrome.tabs.reload(tab.id);
  };

  // ── Pop-ups and redirects allowed here ──
  const nav = $("allowNavHere");
  if (!host || !web) nav.disabled = true;
  else {
    const { allowNav = [] } = await chrome.storage.local.get("allowNav");
    nav.checked = allowNav.includes(host);
    nav.onchange = async () => {
      const { allowNav: cur = [] } = await chrome.storage.local.get("allowNav");
      const next = nav.checked ? [...new Set([...cur, host])] : cur.filter(d => d !== host);
      await chrome.storage.local.set({ allowNav: next });
      chrome.tabs.reload(tab.id);
    };
  }

  // ── What was blocked here ──
  const ago = t => { const s = Math.round((Date.now() - t) / 1000); return s < 60 ? s + "s ago" : s < 3600 ? Math.round(s / 60) + " min ago" : Math.round(s / 3600) + " h ago"; };
  const { blockLog = [] } = await chrome.storage.session.get("blockLog");
  const mine = host ? blockLog.filter(e => e.site === host || (e.site || "").endsWith("." + host)).slice(0, 8) : [];
  if (mine.length) {
    const box = $("blockLog");
    box.replaceChildren();
    $("blockedBox").querySelector("summary").textContent = `What Thurea blocked here (${mine.length})`;
    for (const e of mine) {
      const row = document.createElement("div");
      row.className = "blk";
      const what = document.createElement("span");
      what.append(Object.assign(document.createElement("b"), { textContent: e.kind }), " → " + (e.target || "?"));
      row.append(what, Object.assign(document.createElement("span"), { textContent: ago(e.at) }));
      box.append(row);
    }
  }

  // ── Hide an element, and what you've hidden here ──
  if (!web) $("pickEl").disabled = true;
  else {
    const url = new URL(tab.url);
    $("pickEl").onclick = () => {
      chrome.tabs.sendMessage(tab.id, { type: "picker:start" }, { frameId: 0 }).catch(() => {});
      window.close();
    };
    const KEY = "userHide:" + url.hostname;
    const box = $("userHides");
    const renderHides = list => {
      box.replaceChildren();
      if (!list.length) return;
      box.append(Object.assign(document.createElement("div"), { className: "note", textContent: `Hidden by you on ${url.hostname}:`, style: "margin-top:8px" }));
      for (const sel of list) {
        const row = document.createElement("div");
        row.className = "hide-item";
        const code = Object.assign(document.createElement("code"), { textContent: sel, title: sel });
        const del = Object.assign(document.createElement("button"), { className: "small", textContent: "Show", title: "Show it again" });
        del.onclick = async () => {
          const { [KEY]: cur = [] } = await chrome.storage.local.get(KEY);
          const next = cur.filter(s => s !== sel);
          await chrome.storage.local.set({ [KEY]: next });
          renderHides(next);
        };
        row.append(code, del);
        box.append(row);
      }
    };
    chrome.storage.local.get(KEY).then(r => renderHides(r[KEY] || []));
  }

  // ── Userscripts that run on this page ──
  const { userscripts = [] } = await chrome.storage.local.get("userscripts");
  const { userScriptsAvailable = true } = await chrome.storage.session.get("userScriptsAvailable");
  const onTwitch = /(^|\.)twitch\.tv$/.test(host);
  const isTwitchScript = s => /twitch/i.test(`${s.meta && s.meta.name} ${s.installedFrom || ""}`);
  const here = userscripts.filter(s => tab.url && userScriptMatchesUrl(s.meta, tab.url) && !(onTwitch && isTwitchScript(s)));
  if (here.length) {
    $("usBox").hidden = false;
    $("usWarn").hidden = userScriptsAvailable !== false;
    for (const s of here) {
      const name = Object.assign(document.createElement("span"), { textContent: s.meta.name });
      const sw = document.createElement("label");
      sw.className = "switch";
      sw.innerHTML = '<input type="checkbox"><span class="slider"></span>';
      const cb = sw.querySelector("input");
      cb.checked = s.enabled;
      cb.setAttribute("aria-label", s.meta.name);
      cb.onchange = async () => {
        const { userscripts: all = [] } = await chrome.storage.local.get("userscripts");
        const t = all.find(x => x.id === s.id);
        if (t) { t.enabled = cb.checked; await chrome.storage.local.set({ userscripts: all }); }
        setTimeout(() => chrome.tabs.reload(tab.id), 300);   // let the background re-register first
      };
      const row = document.createElement("div");
      row.className = "us";
      row.append(name, sw);
      $("usList").append(row);
    }
  }

  setupDownloads(tab, web);
})();

// ── Video: downloads through Thurea's downloader (yt-dlp), or the files found on the page ──
async function setupDownloads(tab, web) {
  if (!web) { $("dlNone").hidden = false; return; }
  const url = new URL(tab.url);
  $("dlGroup").hidden = false;
  const isPlaylist = /(^|\.)youtube\.com$/.test(url.hostname) &&
    (url.searchParams.has("list") || /^\/(playlist|@[^/]+(\/(videos|streams|shorts))?\/?$|channel\/|c\/|user\/)/.test(url.pathname));
  $("dlPlaylist").hidden = !isPlaylist;
  const send = (quality, playlist) => async e => {
    e.target.disabled = true;
    const r = await askHost({ type: "download", url: tab.url, quality, title: tab.title || "", playlist, from: "browser" });
    e.target.disabled = false;
    if (r && r.error) alertJob(r.missing ? HOST_MISSING : r.error);
    refreshJobs();
  };
  // Twitch: only past broadcasts (VODs), never live streams.
  const onTwitch = /(^|\.)twitch\.tv$/.test(url.hostname);
  const twitchVod = /^\/(videos\/\d+|[\w-]+\/v(ideo)?\/\d+)\/?$/.test(url.pathname);
  if (onTwitch && !twitchVod) {
    $("dlNote").textContent = "Live streams can't be downloaded. Open a past broadcast (twitch.tv/videos/…).";
    for (const id of ["dlVideo", "dlAudio", "dlPlaylist", "dlPick"]) $(id).disabled = true;
  }
  $("dlVideo").onclick = send("best", false);
  $("dlAudio").onclick = send("audio", false);
  $("dlPlaylist").onclick = send("best", true);
  $("dlPick").onclick = () => showQualities($("dlQualities"), tab.url, tab.title || "");
  $("dlOpenThurea").onclick = e => {
    e.preventDefault();
    chrome.runtime.sendNativeMessage("com.thurea.family", { type: "open", what: "downloads" }, () => void chrome.runtime.lastError);
  };
  refreshJobs();
  setInterval(refreshJobs, 1000);

  // A YouTube video: its resolutions straight away.
  const ytUrl = youTubeVideoUrl(tab.url);
  if (ytUrl) {
    $("yt").hidden = false;
    $("generic").hidden = true;
    const title = (tab.title || "").replace(/ - YouTube$/, "");
    $("ytTitle").textContent = title;
    showQualities($("ytQualities"), ytUrl, title);
    return;
  }
  // Not on Twitch: VODs go through the downloader, live streams aren't allowed.
  if (onTwitch) { $("generic").hidden = true; return; }

  const list = $("list");
  const title = safeName(tab.title || url.hostname || "video");
  const media = await chrome.runtime.sendMessage({ type: "getMedia", tabId: tab.id }).catch(() => []) || [];
  // Streams first, then biggest files.
  media.sort((a, b) => (a.kind === "hls" ? -1 : 0) - (b.kind === "hls" ? -1 : 0) || (b.size || 0) - (a.size || 0) || (+b.quality || 0) - (+a.quality || 0));
  list.replaceChildren();
  const files = media.filter(m => m.kind !== "hls");
  if (files.length > 1) {
    const all = Object.assign(document.createElement("button"), { className: "full primary", textContent: `Download all ${files.length} videos` });
    all.style.marginBottom = "6px";
    all.onclick = () => {
      files.forEach((m, i) => chrome.downloads.download({ url: m.url, filename: `${title} ${i + 1}${m.quality ? " " + m.quality + "p" : ""}.${m.ext}`, saveAs: false }));
      all.textContent = "Started ✓";
      all.disabled = true;
    };
    list.before(all);
  }
  if (!media.length) {
    list.append(Object.assign(document.createElement("div"), { className: "empty", textContent: "No videos found yet. Play the video, then open this again." }));
    return;
  }
  const fmtSize = b => b > 1e9 ? (b / 1e9).toFixed(2) + " GB" : b > 1e6 ? (b / 1e6).toFixed(1) + " MB" : Math.round(b / 1e3) + " KB";
  for (const m of media) {
    const row = document.createElement("div");
    row.className = "media";
    const info = document.createElement("div");
    info.className = "info";
    const tags = document.createElement("div");
    const tag = (text, cls = "") => tags.append(Object.assign(document.createElement("span"), { className: "tag " + cls, textContent: text }));
    tag(m.kind === "hls" ? "STREAM" : String(m.ext || "").toUpperCase(), m.kind === "hls" ? "hls" : "");
    if (m.quality) tag(m.quality + "p", "q");
    if (m.size) tag(fmtSize(m.size));
    info.append(tags, Object.assign(document.createElement("div"), { className: "url", textContent: m.url }));
    const dl = Object.assign(document.createElement("button"), { className: "primary small", textContent: m.kind === "hls" ? "Choose quality" : "Download" });
    dl.onclick = () => {
      if (m.kind === "hls") {
        chrome.tabs.create({ url: chrome.runtime.getURL(`downloader.html?url=${encodeURIComponent(m.url)}&title=${encodeURIComponent(title)}&ref=${encodeURIComponent(tab.url)}`) });
      } else {
        chrome.downloads.download({ url: m.url, filename: `${title}${m.quality ? ` ${m.quality}p` : ""}.${m.ext}`, saveAs: false });
        dl.textContent = "Started ✓";
      }
    };
    row.append(info, dl);
    list.append(row);
  }
}

function safeName(s) {
  return s.replace(/[\\/:*?"<>|\u0000-\u001f]+/g, " ").replace(/\s+/g, " ").trim().slice(0, 120) || "video";
}

// A YouTube video/short/live page → a clean watch URL (no playlist, no timestamp).
function youTubeVideoUrl(raw) {
  let u;
  try { u = new URL(raw); } catch { return null; }
  const host = u.hostname.replace(/^(www|m|music)\./, "");
  let id = null;
  if (host === "youtube.com" && u.pathname === "/watch") id = u.searchParams.get("v");
  else if (host === "youtube.com") id = (u.pathname.match(/^\/(?:shorts|live|embed)\/([\w-]{6,})/) || [])[1];
  else if (host === "youtu.be") id = u.pathname.slice(1);
  return id && /^[\w-]{6,}$/.test(id) ? `https://www.youtube.com/watch?v=${id}` : null;
}

const HOST = "com.thurea.ytdlp";
const askHost = msg => new Promise(resolve => {
  chrome.runtime.sendNativeMessage(HOST, msg, reply => {
    resolve(chrome.runtime.lastError ? { error: chrome.runtime.lastError.message, missing: true } : reply);
  });
});

const HOST_MISSING = "Thurea's video downloader isn't on this computer. It comes with Thurea for Windows and Linux.";

// Every resolution the video comes in (as Thurea's downloader reports it), then Audio.
async function showQualities(box, url, title) {
  box.hidden = false;
  box.replaceChildren(Object.assign(document.createElement("div"), { className: "empty", textContent: "Checking available resolutions…" }));
  const info = await askHost({ type: "formats", url });
  box.replaceChildren();
  if (!info || info.error) {
    box.style.display = "block";
    box.append(Object.assign(document.createElement("div"), {
      className: "empty",
      textContent: !info || info.missing ? HOST_MISSING : "Couldn't read this video: " + info.error
    }));
    return;
  }
  // Newer helpers say the frame rate too ("1080p60"); older ones only the heights.
  const formats = info.formats || (info.heights || []).map(h => ({ height: h, label: h >= 2160 ? "4K" : h + "p" }));
  const choices = [...formats.filter(f => f.height >= 144).map(f => [String(f.height), f.label]), ["audio", "Audio (MP3)"]];
  for (const [quality, label] of choices) {
    const b = document.createElement("button");
    b.textContent = label;
    if (quality === choices[0][0]) b.className = "primary";
    b.onclick = async () => {
      b.disabled = true;
      const r = await askHost({ type: "download", url, quality, title: info.title || title, from: "browser" });
      b.disabled = false;
      if (r.error) alertJob(r.missing ? HOST_MISSING : r.error);
      refreshJobs();
    };
    box.append(b);
  }
}

function alertJob(text) {
  const box = document.getElementById("dlJobs");
  box.prepend(Object.assign(document.createElement("div"), { className: "job", innerHTML: '<div class="s err"></div>' }));
  box.firstChild.firstChild.textContent = text;
}

const baseName = p => String(p || "").split(/[\\/]/).pop();
const smallButton = (text, on) => {
  const b = Object.assign(document.createElement("button"), { textContent: text });
  b.className = "small";
  b.style.marginLeft = "6px";
  b.onclick = e => { e.preventDefault(); b.disabled = true; on(); };
  return b;
};

// The same list as Thurea's Downloads page: a download started there shows here, and the other way.
async function refreshJobs() {
  const r = await askHost({ type: "jobs" });
  if (!r || !r.jobs) return;
  const box = document.getElementById("dlJobs");
  box.replaceChildren();
  if (!r.jobs.length) box.innerHTML = '<div class="empty">No downloads yet.</div>';
  const running = j => !["done", "failed", "cancelled"].includes(j.state);
  for (const j of r.jobs.slice(0, 4)) {
    const row = document.createElement("div");
    row.className = "job";
    const label = (j.playlist ? "📃 " : "") + (j.quality === "audio" ? "MP3" : j.quality === "best" ? "Best" : j.quality + "p");
    let status, cls = "s";
    if (j.state === "done") { status = "✓ Saved: " + (j.name || baseName(j.file)); cls += " done"; }
    else if (j.state === "failed") { status = "Failed: " + (j.error || "unknown error"); cls += " err"; }
    else if (j.state === "cancelled") { status = "Cancelled"; cls += " err"; }
    else if (j.state === "converting") status = "Joining video and audio…";
    else if (j.state === "preparing") status = "Getting the downloader ready…";
    else if (j.state === "queued") status = "Starting…";
    else status = (j.item ? `Item ${j.item} · ` : "") + `${(j.percent || 0).toFixed(1)}%` + (j.part > 1 && !j.playlist ? " (audio)" : "") + (j.speed ? ` · ${j.speed}` : "") + (j.eta ? ` · ${j.eta} left` : "");
    row.innerHTML = '<div class="t"></div><div></div><div class="pbar"><div></div></div>';
    row.querySelector(".t").textContent = `${label} · ${j.title || j.url}`;
    row.children[1].className = cls;
    row.children[1].textContent = status;
    if (running(j)) row.children[1].append(smallButton("Cancel", () => askHost({ type: "cancel", job: j.id }).then(refreshJobs)));
    if (j.state === "done") row.children[1].append(smallButton("Show", () => askHost({ type: "reveal", job: j.id })));
    row.querySelector(".pbar div").style.width = (j.state === "done" ? 100 : j.percent || 0) + "%";
    if (!running(j)) row.querySelector(".pbar").remove();
    box.append(row);
  }
}

// ── Sound: a volume slider (0–400%) and mute button for this tab and every tab playing sound ──
(() => {
  const list = document.getElementById("mixList");
  const rows = new Map();                   // tabId → { el, input, val, mute, warn }
  let dragging = false;
  const pct = g => Math.round(g * 100) + "%";
  const setGain = (id, g) => chrome.runtime.sendMessage({ type: "vol:set", tabId: id, gain: g }).catch(() => {});

  const makeRow = t => {
    const el = document.createElement("div"); el.className = "mix";
    el.innerHTML = `<div class="mix-head"><img alt=""><span class="mix-title"></span><span class="here" hidden>This tab</span><button title="Mute"></button></div>
      <div class="mix-ctl"><input type="range" min="0" max="400" step="5"><span class="mix-val"></span></div>
      <div class="mix-warn" hidden>⚠ This site's sound can't be boosted (mute still works)</div>`;
    const r = { el, img: el.querySelector("img"), title: el.querySelector(".mix-title"), here: el.querySelector(".here"),
      mute: el.querySelector("button"), input: el.querySelector("input"), val: el.querySelector(".mix-val"), warn: el.querySelector(".mix-warn") };
    r.input.oninput = () => {
      let v = +r.input.value;
      if (v >= 94 && v <= 106) { v = 100; r.input.value = 100; }      // snaps to 100%
      r.val.textContent = v + "%"; r.input.classList.toggle("boost", v > 100);
      setGain(t.id, v / 100);
    };
    r.input.ondblclick = () => { r.input.value = 100; r.input.oninput(); };
    r.input.onpointerdown = () => { dragging = true; };
    r.input.onpointerup = () => { dragging = false; };
    r.mute.onclick = async () => { const tab = await chrome.tabs.get(t.id); await chrome.tabs.update(t.id, { muted: !tab.mutedInfo.muted }); refresh(); };
    return r;
  };

  const update = (r, t) => {
    r.img.src = t.icon || ""; r.img.style.visibility = t.icon ? "visible" : "hidden";
    r.title.textContent = t.title; r.title.title = t.title;
    r.here.hidden = !t.here;
    r.mute.textContent = t.muted ? "🔇" : (t.audible ? "🔊" : "🔈");
    r.mute.title = t.muted ? "Unmute" : "Mute";
    r.input.disabled = !t.web;
    if (!dragging || document.activeElement !== r.input) {
      r.input.value = Math.round(t.gain * 100); r.val.textContent = pct(t.gain); r.input.classList.toggle("boost", t.gain > 1);
    }
    r.warn.hidden = !(t.cantBoost && t.gain !== 1);
  };

  async function refresh() {
    if (currentTab !== "mix") return;
    const tabs = await chrome.runtime.sendMessage({ type: "vol:list" }).catch(() => null);
    if (!tabs) return;
    const ids = new Set(tabs.map(t => t.id));
    for (const [id, r] of rows) if (!ids.has(id)) { r.el.remove(); rows.delete(id); }
    if (!tabs.length) { list.innerHTML = '<div class="note" style="padding:10px 0">No tabs are playing sound.</div>'; return; }
    list.querySelector(".note")?.remove();
    tabs.forEach((t, i) => {
      let r = rows.get(t.id);
      if (!r) { r = makeRow(t); rows.set(t.id, r); }
      update(r, t);
      if (list.children[i] !== r.el) list.insertBefore(r.el, list.children[i] || null);
    });
  }

  document.getElementById("mixReset").onclick = async () => {
    for (const id of rows.keys()) setGain(id, 1);
    setTimeout(refresh, 100);
  };
  document.getElementById("mixSolo").onclick = async () => {
    const [here] = await chrome.tabs.query({ active: true, currentWindow: true });
    for (const t of await chrome.tabs.query({ audible: true })) if (t.id !== here?.id) await chrome.tabs.update(t.id, { muted: true });
    refresh();
  };

  document.querySelector('#tabs button[data-tab="mix"]').addEventListener("click", () => setTimeout(refresh, 0));
  refresh();
  setInterval(refresh, 1000);
})();

