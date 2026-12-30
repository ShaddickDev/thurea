// Thurea family: on a child's account of a shared computer, Thurea's family helper (a native
// messaging host, `thurea family-host`, running as the signed-in user) says whose account this
// is and what the family's rules are. For a child's account the extension then sends the
// child's blocked sites to the family block page (where the child can ask a parent) and forces
// YouTube Restricted Mode, in this browser profile only (family-rules.js has the rules).
// Anywhere else (no helper, or an adult's account) nothing changes. If the helper stops answering
// on a child's account, the last rules stay.
const FAMILY_HOST = "com.thurea.family";

async function familyRefresh() {
  let r = null;
  try { r = await chrome.runtime.sendNativeMessage(FAMILY_HOST, { type: "rules" }); }
  catch { r = null; }                     // no helper, or it failed
  const helper = !!r;
  r = thureaFamilyRules.settle(r, await chrome.storage.local.get(["familyChild", "familyBlocked", "familyRestrict"]));
  const old = (await chrome.declarativeNetRequest.getSessionRules()).filter(x => thureaFamilyRules.ours(x.id)).map(x => x.id);
  const { rules, sites } = thureaFamilyRules.build(r);
  await chrome.declarativeNetRequest.updateSessionRules({ removeRuleIds: old, addRules: rules });
  // familyAdult: the helper answered, this is an adult's account, and the computer is a single
  // adult's (no family, no buddy). Anything else, or no answer: false.
  const adult = !!(r && typeof r === "object" && "child" in r && !r.child && r.single === true);
  // Sites asked for stay "asked" while they're still blocked (a week at most).
  const { familyAsked = {} } = await chrome.storage.local.get("familyAsked");
  const week = Date.now() - 7 * 864e5;
  const asked = Object.fromEntries(Object.entries(familyAsked).filter(([d, t]) => t > week && sites.includes(d)));
  await chrome.storage.local.set({
    familyChild: r && r.child ? r.child : null, familyAdult: adult, familyBlocked: sites,
    familyRestrict: r && r.child ? (r.youtube_restrict | 0) : 0, familyHelper: helper, familyAsked: asked,
  });
}

// The family block page's "Ask a parent": Thurea's helper sends the request (the child comes from
// the account, never from here).
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (!msg || msg.type !== "family:ask" || sender.id !== chrome.runtime.id) return;
  const site = thureaFamilyRules.host(msg.site);
  if (!site) { reply({ ok: false, error: "That isn't a website address." }); return; }
  chrome.runtime.sendNativeMessage(FAMILY_HOST, { type: "ask", site }, async r => {
    if (chrome.runtime.lastError || !r) { reply({ ok: false, error: "Thurea isn't installed on this computer." }); return; }
    if (r.ok) {
      const { familyAsked = {} } = await chrome.storage.local.get("familyAsked");
      await chrome.storage.local.set({ familyAsked: { ...familyAsked, [site]: Date.now() } });
    }
    reply(r.ok ? r : { ok: false, error: r.error || "Thurea couldn't send it. Update Thurea and try again." });
  });
  return true;
});

// The popup's tray actions (set up a phone, family, re-apply): handed to Thurea's helper, which
// opens them in the Thurea window on Linux (the tray on Windows). A helper that answers with an
// address (older versions) gets it opened here in a tab.
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (!msg || msg.type !== "thurea:open" || sender.id !== chrome.runtime.id) return;
  if (!["main", "phone", "reset", "family", "reapply"].includes(msg.what)) return;
  chrome.runtime.sendNativeMessage(FAMILY_HOST, { type: "open", what: msg.what }, r => {
    if (chrome.runtime.lastError || !r) { reply({ ok: false, error: "Thurea isn't installed on this computer." }); return; }
    if (r.ok && r.url && /^http:\/\/127\.0\.0\.1:\d+\//.test(r.url)) chrome.tabs.create({ url: r.url });
    reply(r);
  });
  return true;   // replies later
});

// Settings and the popup ask for the rules again (after a parent answers, say).
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (!msg || msg.type !== "family:refresh" || sender.id !== chrome.runtime.id) return;
  familyRefresh().then(() => reply({ ok: true }), e => reply({ ok: false, error: String(e && e.message || e) }));
  return true;
});

chrome.runtime.onStartup.addListener(familyRefresh);
chrome.runtime.onInstalled.addListener(familyRefresh);
chrome.alarms.create("thurea-family", { periodInMinutes: 1 });
chrome.alarms.onAlarm.addListener(a => { if (a.name === "thurea-family") familyRefresh(); });
familyRefresh();
