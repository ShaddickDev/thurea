// The popup's header and Thurea card: what Thurea's tray apps show (protection status, verse of
// the day, set up a phone, family, re-apply). It all comes from Thurea on this computer through
// its helper (`thurea family-host`), so it matches the tray exactly. Without the helper (Thurea
// isn't installed here) the popup is just the extension. Its Appearance setting is kept in
// `appLook` for every page of the extension (ui/theme.js).
"use strict";
(() => {
  const FAMILY_HOST = "com.thurea.family";
  const $ = id => document.getElementById(id);
  const ask = msg => new Promise(resolve =>
    chrome.runtime.sendNativeMessage(FAMILY_HOST, msg, reply => resolve(chrome.runtime.lastError ? null : reply)));
  let animated = false;

  function mark(play) {
    if (animated) return;
    animated = true;
    $("mark").classList.add(play ? "play" : "done");
  }
  // No answer soon (no helper, or it's slow): show the logo finished.
  setTimeout(() => mark(false), 600);

  function render(h) {
    const st = h.status || {}, v = h.verse || {}, p = h.prefs || {};
    chrome.storage.local.set({ appLook: { theme: p.theme || "auto", accent: p.accent || "blue" } });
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
    line.classList.toggle("bad", !ok && !!st.state);
    $("verse").hidden = p.verses === false || !v.text;
    $("verse-text").textContent = v.text ? `“${v.text}”` : "";
    $("verse-ref").textContent = v.ref ? `${v.ref} · ${v.translation || "NIV"}` : "";
    $("home").hidden = false;
    mark(p.animation !== false);
  }

  // Without Thurea: the extension's own status line.
  async function standalone() {
    chrome.storage.local.remove("appLook");
    const { enabled = true } = await chrome.storage.local.get("enabled");
    $("title").textContent = enabled ? "Thurea is protecting this browser" : "Ad blocking is off";
    $("title").classList.toggle("bad", !enabled);
    $("line").textContent = enabled ? "Ads, trackers and harmful sites are blocked." : "Turn it on in Settings → Protection.";
  }

  const refresh = () => ask({ type: "home" }).then(h => { if (h && h.status) render(h); else standalone(); });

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
  refresh();
})();
