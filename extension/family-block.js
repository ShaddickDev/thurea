// Shown instead of a site a child's family rules block (family.js). The child can ask a parent:
// Thurea's helper sends the same request a child's phone does, and the parents answer it in
// Thurea. Once a parent allows the site, the rules change and the site opens.
"use strict";
(() => {
  const $ = id => document.getElementById(id);
  const site = (new URLSearchParams(location.search).get("site") || "").toLowerCase().replace(/[^a-z0-9.-]/g, "").slice(0, 253);
  if (site) { $("site").textContent = site; $("site").hidden = false; }
  $("back").onclick = () => thureaPage.back();

  const status = (text, cls = "") => { $("status").textContent = text; $("status").className = "status " + cls; };
  chrome.storage.local.get({ familyChild: null, familyAsked: {} }).then(s => {
    if (s.familyChild) $("why").textContent = `${s.familyChild}'s family rules don't allow this site yet. You can ask a parent: they'll see it on their phone or computer.`;
    if (site && s.familyAsked[site]) { $("ask").disabled = true; status("Already asked. Waiting for a parent.", "ok"); }
  });
  if (!site) $("ask").hidden = true;

  $("ask").onclick = async () => {
    $("ask").disabled = true;
    status("Asking…");
    const r = await chrome.runtime.sendMessage({ type: "family:ask", site }).catch(() => null);
    if (r && r.ok) { status(r.message || "Asked. A parent will see it.", "ok"); return; }
    $("ask").disabled = false;
    status((r && r.error) || "Couldn't reach Thurea on this computer.", "err");
  };

  // A parent allowed it: the rules no longer block it, so go there.
  chrome.storage.onChanged.addListener((c, area) => {
    if (area !== "local" || !c.familyBlocked || !site) return;
    if (!(c.familyBlocked.newValue || []).includes(site)) location.replace("https://" + site + "/");
  });
})();
