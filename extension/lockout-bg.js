// ── Lockout after porn searches ──
// A porn search (not an adult-health or other educational one: thureaAdult.classify says
// "porn", not "topic") locks this browser: every web page shows lock.html for 5 minutes, then
// 10, 15... for each further one the same day. The count starts again at midnight.
// Searches made while locked don't count (they can't load anyway). Survives restarts.
const LOCK_RULE = 9970;                                    // free id between the porn rule ranges
const LOCK_STEP = 5 * 60 * 1000;
const lockDay = () => new Date().toLocaleDateString("en-CA");      // local date, YYYY-MM-DD

async function lockApply() {
  const { lockUntil = 0 } = await chrome.storage.local.get("lockUntil");
  const on = Date.now() < lockUntil;
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [LOCK_RULE],
    addRules: on ? [{ id: LOCK_RULE, priority: 5000, action: { type: "redirect", redirect: { extensionPath: "/lock.html" } },
      condition: { regexFilter: "^https?://", resourceTypes: ["main_frame", "sub_frame"] } }] : []
  });
  if (!on) return chrome.alarms.clear("thurea-lock");
  chrome.alarms.create("thurea-lock", { when: lockUntil + 500 });
  // Pages already open are locked too (also a block page the search just landed on).
  const ours = ["porn-block.html", "search-check.html"].map(f => chrome.runtime.getURL(f));
  for (const t of await chrome.tabs.query({}))
    if (/^https?:/.test(t.url || t.pendingUrl || "") || ours.some(u => (t.url || "").startsWith(u)))
      chrome.tabs.update(t.id, { url: chrome.runtime.getURL("lock.html") }).catch(() => {});
}

async function lockStrike() {
  const now = Date.now(), day = lockDay();
  const s = await chrome.storage.local.get({ lockUntil: 0, lockStrikes: 0, lockStrikeDay: "" });
  if (now < s.lockUntil) return;
  const strikes = (s.lockStrikeDay === day ? s.lockStrikes : 0) + 1;
  await chrome.storage.local.set({ lockStrikes: strikes, lockStrikeDay: day, lockUntil: now + strikes * LOCK_STEP });
  await lockApply();
  // A buddy (opt-in, chosen in Thurea) hears that the browser locked and for how long: never the
  // search. Thurea's helper drops it for the service, which sends nothing without a buddy.
  try {
    chrome.runtime.sendNativeMessage("com.thurea.family", { type: "lockout", minutes: strikes * LOCK_STEP / 60000 },
      () => void chrome.runtime.lastError);
  } catch {}
}

chrome.alarms.onAlarm.addListener(a => { if (a.name === "thurea-lock") lockApply().catch(e => thureaError("lockout", e)); });
lockApply().catch(e => thureaError("lockout", e));
