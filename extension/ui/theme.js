// Thurea's Appearance on every page of the extension (load it first, in <head>, so the page
// opens in the right colours). One setting, shared with Thurea's window and tray:
//  - With Thurea on this computer, its Settings → Appearance is the setting (the popup and the
//    Settings page read it through the helper and keep a copy in `appLook`; changing it here
//    changes it there).
//  - Without Thurea, the extension keeps its own (`appearance`).
// Either way the default is System (auto): light or dark as the computer is.
"use strict";
globalThis.thureaTheme ||= (() => {
  const THEMES = [["auto", "System"], ["light", "Light"], ["dark", "Dark"], ["black", "Black"], ["expressive", "Material You Expressive"]];
  const HUES = { blue: 255, green: 150, purple: 300, rose: 5, amber: 70 };
  const VARS = ["--bg", "--card", "--raised", "--raised-hi", "--line", "--text", "--muted", "--faint", "--accent", "--accent-hi",
    "--on-accent", "--good", "--warn", "--bad", "--bad-soft", "--warn-soft", "--good-soft"];
  const DEFAULT = Object.freeze({ theme: "auto", accent: "blue" });

  // Material You Expressive: tonal colours grown from the accent's hue (oklch), as in Thurea's window.
  function expressive(accent, dark) {
    const H = HUES[accent] || HUES.blue, c = (l, ch, h = H) => `oklch(${l}% ${ch} ${h})`;
    return dark ? {
      "--bg": c(14, .012), "--card": c(19, .018), "--raised": c(25, .024), "--raised-hi": c(30, .03), "--line": c(31, .03),
      "--text": c(94, .01), "--muted": c(78, .03), "--faint": c(66, .03), "--accent": c(82, .13), "--accent-hi": c(87, .11), "--on-accent": c(22, .06),
      "--good": c(80, .15, 150), "--warn": c(84, .14, 80), "--bad": c(74, .15, 25), "--bad-soft": c(28, .06, 25),
      "--warn-soft": c(28, .05, 80), "--good-soft": c(27, .05, 150),
    } : {
      "--bg": c(97.5, .008), "--card": c(99.5, .004), "--raised": c(93, .02), "--raised-hi": c(89, .03), "--line": c(88, .025),
      "--text": c(20, .02), "--muted": c(42, .03), "--faint": c(52, .03), "--accent": c(48, .17), "--accent-hi": c(54, .17), "--on-accent": "#ffffff",
      "--good": c(50, .13, 150), "--warn": c(55, .13, 70), "--bad": c(52, .18, 25), "--bad-soft": c(93, .04, 25),
      "--warn-soft": c(94, .04, 80), "--good-soft": c(94, .04, 150),
    };
  }

  // A setting that isn't one of the five (or the five accents) counts as the default.
  function normalize(look) {
    const l = look && typeof look === "object" ? look : {};
    return {
      theme: THEMES.some(t => t[0] === l.theme) ? l.theme : DEFAULT.theme,
      accent: Object.hasOwn(HUES, l.accent) ? l.accent : DEFAULT.accent,
    };
  }

  // Which look is in charge: Thurea's (when it answered), else the extension's own.
  function pick(appLook, appearance) {
    return normalize(appLook && appLook.theme ? appLook : appearance);
  }

  // What the page wears: data-theme ("" = dark), data-shape, and the colour overrides.
  function resolve(look, prefersLight) {
    const { theme, accent } = normalize(look);
    const light = theme === "light" || ((theme === "auto" || theme === "expressive") && prefersLight);
    const attr = theme === "black" ? "black" : light ? "light" : "";
    return {
      theme: attr,
      shape: theme === "expressive" ? "expressive" : "",
      vars: theme === "expressive" ? expressive(accent, !light) : {},
      scheme: light ? "light" : "dark",
    };
  }

  const api = { THEMES, ACCENTS: Object.keys(HUES), DEFAULT, normalize, pick, resolve, expressive };
  if (typeof document === "undefined" || typeof chrome === "undefined" || !chrome.storage) return api;

  const el = document.documentElement;
  const media = matchMedia("(prefers-color-scheme: light)");
  let current = DEFAULT, managed = false;
  function apply(look) {
    current = normalize(look);
    const r = resolve(current, media.matches);
    VARS.forEach(n => el.style.removeProperty(n));
    if (r.theme) el.dataset.theme = r.theme; else delete el.dataset.theme;
    if (r.shape) el.dataset.shape = r.shape; else delete el.dataset.shape;
    for (const n in r.vars) el.style.setProperty(n, r.vars[n]);
    try { localStorage.setItem("look", JSON.stringify(current)); } catch {}
    api.onchange?.(current, managed);
  }
  // Paint at once from the last look (extension pages share localStorage), then check storage.
  try { apply(JSON.parse(localStorage.getItem("look"))); } catch { apply(DEFAULT); }
  const load = () => chrome.storage.local.get({ appLook: null, appearance: DEFAULT }).then(s => {
    managed = !!(s.appLook && s.appLook.theme);
    apply(pick(s.appLook, s.appearance));
  }).catch(() => {});
  load();
  chrome.storage.onChanged.addListener((c, area) => { if (area === "local" && (c.appLook || c.appearance)) load(); });
  media.addEventListener("change", () => apply(current));

  api.current = () => ({ ...current, managed });
  // Changes the setting: Thurea's when it is installed (through its helper), else the extension's.
  api.set = async look => {
    const next = normalize({ ...current, ...look });
    if (managed) {
      const ask = msg => new Promise(res => chrome.runtime.sendNativeMessage("com.thurea.family", msg,
        r => res(chrome.runtime.lastError ? null : r)));
      const a = await ask({ type: "prefs", key: "theme", value: next.theme });
      const b = await ask({ type: "prefs", key: "accent", value: next.accent });
      if (a && a.ok && b && b.ok) { await chrome.storage.local.set({ appLook: next }); return { ok: true }; }
      return { ok: false, error: (a && a.error) || (b && b.error) || "Couldn't reach Thurea on this computer." };
    }
    await chrome.storage.local.set({ appearance: next });
    return { ok: true };
  };
  return api;
})();
