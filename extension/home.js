// The popup's header and home: what Thurea's tray apps show (protection status, verse of the
// day, set up a phone, family, re-apply, and their two settings). It all comes from Thurea on
// this computer through its helper (`thurea family-host`), so it matches the tray exactly.
// Without the helper (Thurea isn't installed here) the popup is just the extension.
"use strict";
(() => {
  const FAMILY_HOST = "com.thurea.family";
  const $ = id => document.getElementById(id);
  const ask = msg => new Promise(resolve =>
    chrome.runtime.sendNativeMessage(FAMILY_HOST, msg, reply => resolve(chrome.runtime.lastError ? null : reply)));
  let animated = false;

  // Settings → Appearance on this computer (the Thurea window): the popup wears the same theme.
  // Kept in localStorage too, so the popup opens in it before Thurea answers.
  const HUES = { blue: 255, green: 150, purple: 300, rose: 5, amber: 70 };
  const VARS = ["--bg", "--card", "--raised", "--raised-hi", "--line", "--text", "--muted", "--faint", "--accent", "--accent-hi", "--on-accent", "--good", "--warn", "--bad", "--bad-soft"];
  function expressive(accent, dark) {
    const H = HUES[accent] || HUES.blue, c = (l, ch, h = H) => `oklch(${l}% ${ch} ${h})`;
    return dark ? {
      "--bg": c(14, .012), "--card": c(19, .018), "--raised": c(25, .024), "--raised-hi": c(30, .03), "--line": c(31, .03),
      "--text": c(94, .01), "--muted": c(78, .03), "--faint": c(66, .03), "--accent": c(82, .13), "--accent-hi": c(87, .11), "--on-accent": c(22, .06),
      "--good": c(80, .15, 150), "--warn": c(84, .14, 80), "--bad": c(74, .15, 25), "--bad-soft": c(28, .06, 25),
    } : {
      "--bg": c(97.5, .008), "--card": c(99.5, .004), "--raised": c(93, .02), "--raised-hi": c(89, .03), "--line": c(88, .025),
      "--text": c(20, .02), "--muted": c(42, .03), "--faint": c(52, .03), "--accent": c(48, .17), "--accent-hi": c(54, .17), "--on-accent": "#ffffff",
      "--good": c(50, .13, 150), "--warn": c(55, .13, 70), "--bad": c(52, .18, 25), "--bad-soft": c(93, .04, 25),
    };
  }
  const light = matchMedia("(prefers-color-scheme: light)");
  function look(theme, accent) {
    const el = document.documentElement;
    VARS.forEach(n => el.style.removeProperty(n));
    const t = theme === "auto" || !theme ? (light.matches ? "light" : "") : theme === "dark" ? "" : theme;
    if (t) el.dataset.theme = t; else delete el.dataset.theme;
    if (theme === "expressive") {
      el.dataset.shape = "expressive";
      const v = expressive(accent, !light.matches);
      for (const n in v) el.style.setProperty(n, v[n]);
    } else delete el.dataset.shape;
    try { localStorage.setItem("look", JSON.stringify([theme || "auto", accent || "blue"])); } catch {}
  }
  let saved = ["auto", "blue"];
  try { saved = JSON.parse(localStorage.getItem("look")) || saved; } catch {}
  look(...saved);
  light.addEventListener("change", () => look(...saved));

  function mark(play) {
    if (animated) return;
    animated = true;
    $("mark").classList.add(play ? "play" : "done");
  }
  // No answer soon (no helper, or it's slow): show the logo finished.
  setTimeout(() => mark(false), 600);

  function render(h) {
    const st = h.status || {}, v = h.verse || {}, p = h.prefs || {};
    saved = [p.theme || "auto", p.accent || "blue"];
    look(...saved);
    const ok = st.state === "ok";
    // The hierarchy of Thurea's window: whether this computer is protected is the title, and
    // the line under it says when it was checked or what's wrong.
    const title = ok ? "Your Device is protected by Thurea" : st.state === "degraded" ? "Not fully protected"
      : st.state === "stale" ? "Protection hasn't been checked lately" : st.state === "unknown" ? "Thurea isn't running" : "Checking protection…";
    const mins = Math.round((st.age || 0) / 60);
    $("title").textContent = title;
    $("title").classList.toggle("bad", !ok && !!st.state);
    const line = $("line");
    line.textContent = ok ? `Checked ${mins < 1 ? "just now" : mins + " min ago"}` : st.line || "";
    $("verse").hidden = p.verses === false || !v.text;
    $("verse-text").textContent = v.text ? `“${v.text}”` : "";
    $("verse-ref").textContent = v.ref ? `${v.ref} · ${v.translation || "NIV"}` : "";
    $("p-verses").checked = p.verses !== false;
    $("p-animation").checked = p.animation !== false;
    $("home").hidden = false;
    $("appPrefs").hidden = false;
    mark(p.animation !== false);
  }

  const refresh = () => ask({ type: "home" }).then(h => { if (h && h.status) render(h); });

  // Actions go through the background, so they finish even when the popup closes.
  function act(what, note) {
    $("actionNote").textContent = note || "";
    chrome.runtime.sendMessage({ type: "thurea:open", what }, r => {
      if (chrome.runtime.lastError || !r) { $("actionNote").textContent = "Couldn't reach Thurea on this computer."; return; }
      if (!r.ok) { $("actionNote").textContent = r.error || "That didn't work."; return; }
      if (r.message) { $("actionNote").textContent = r.message; setTimeout(refresh, 20000); return; }
      window.close();    // the tray's window (or a tab) has it now
    });
  }
  $("phoneBtn").onclick = () => act("phone", "Opening phone setup…");
  $("familyBtn").onclick = () => act("family", "Opening the family center…");
  $("reapplyBtn").onclick = () => act("reapply", "Re-applying…");

  for (const k of ["verses", "animation"]) {
    $(`p-${k}`).onchange = e => ask({ type: "prefs", key: k, on: e.target.checked }).then(refresh);
  }
  refresh();
})();
