// The family's rules for a child's account as the browser's network rules (family.js applies
// them; tests/family.test.js checks them). From Thurea's helper: {"child", "blocked_sites",
// "youtube_restrict"}.
//  - A blocked site opens the family block page (family-block.html), which says which site and
//    lets the child ask a parent. Everything else from it (frames, images, scripts…) is blocked.
//  - YouTube Restricted Mode: Moderate (1) or Strict (2).
"use strict";
globalThis.thureaFamilyRules ||= (() => {
  const BASE = 880000;                     // session rules 880000–880999
  const MAX_SITES = 900;                   // one redirect each: 880000–880899
  const SUB_RULE = BASE + 998, YT_RULE = BASE + 999;
  // Above the per-site pause (10) and the harmful-site blocker (19–30), below the VPN guard.
  const PRIORITY = 90;
  const SUB_TYPES = ["sub_frame", "xmlhttprequest", "media", "websocket", "image", "script", "stylesheet", "font", "object", "ping", "other"];
  const YT_TYPES = ["main_frame", "sub_frame", "xmlhttprequest", "media", "websocket", "image", "script", "other"];
  const YOUTUBE = ["youtube.com", "m.youtube.com", "youtubei.googleapis.com", "youtube.googleapis.com", "youtube-nocookie.com"];

  // "Example.com." → "example.com"; anything that isn't a host name → "".
  const host = d => {
    const h = String(d || "").trim().toLowerCase().replace(/\.$/, "");
    return /^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(h) ? h : "";
  };

  function build(r) {
    if (!r || !r.child) return { rules: [], sites: [] };
    const sites = [...new Set((r.blocked_sites || []).map(host).filter(Boolean))].slice(0, MAX_SITES);
    const rules = sites.map((d, i) => ({
      id: BASE + i, priority: PRIORITY,
      action: { type: "redirect", redirect: { extensionPath: "/family-block.html?site=" + encodeURIComponent(d) } },
      condition: { requestDomains: [d], resourceTypes: ["main_frame"] },
    }));
    if (sites.length) rules.push({
      id: SUB_RULE, priority: PRIORITY, action: { type: "block" },
      condition: { requestDomains: sites, resourceTypes: SUB_TYPES },
    });
    if (r.youtube_restrict) rules.push({
      id: YT_RULE, priority: PRIORITY,
      action: { type: "modifyHeaders", requestHeaders: [{ header: "YouTube-Restrict", operation: "set", value: r.youtube_restrict >= 2 ? "Strict" : "Moderate" }] },
      condition: { requestDomains: YOUTUBE, resourceTypes: YT_TYPES },
    });
    return { rules, sites };
  }

  const ours = id => id >= BASE && id < BASE + 1000;
  return { BASE, MAX_SITES, PRIORITY, build, ours, host };
})();
