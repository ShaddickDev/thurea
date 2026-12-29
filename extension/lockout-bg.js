// ── Lockout after porn searches ──
// A porn search (not an adult-health or other educational one: thureaAdult.classify says
// "porn", not "topic") locks this browser: every web page shows lock.html for 5 minutes, then
// 10, 15... for each further one the same day. The count starts again at midnight.
// Searches made while locked don't count (they can't load anyway). Survives restarts.
//
// The time left (lockLeft) counts down by time that really passed while the browser ran, never by
// comparing clock times: setting the computer's clock forward doesn't end a lockout, and setting it
// back doesn't make one longer. Closing the browser pauses it.
const LOCK_RULE = 9970;                                    // free id between the porn rule ranges
const LOCK_STEP = 5 * 60 * 1000;
const LOCK_TICK = 5000;
// After this worker restarted only the clock says how long it was gone: count the backup alarm's
// 30 seconds at most.
const LOCK_GAP = 35 * 1000;
const lockDay = () => new Date().toLocaleDateString("en-CA");      // local date, YYYY-MM-DD

let lockMark = null;       // performance.now() of the last count in this worker's life
let lockTimer = 0;

// Counts and strikes run one at a time, so one can't overwrite the other's time left.
let lockQueue = Promise.resolve();
const lockRun = fn => {
  const p = lockQueue.then(fn);
  lockQueue = p.catch(() => {});
  return p;
};

// Counts the time since the last call; returns what is left (ms).
async function lockCount() {
  const s = await chrome.storage.local.get({ lockLeft: null, lockSeen: 0, lockUntil: 0 });
  const now = Date.now(), mark = performance.now();
  // Versions up to 1.1.8 stored the clock time it ended: carry a running lockout over.
  let left = s.lockLeft === null ? Math.max(0, s.lockUntil - now) : s.lockLeft;
  if (s.lockLeft !== null && left > 0)
    left -= lockMark !== null ? Math.max(0, mark - lockMark) : Math.min(LOCK_GAP, Math.max(0, now - s.lockSeen));
  left = Math.max(0, Math.round(left));
  lockMark = mark;
  if (left > 0 || s.lockLeft !== 0) await chrome.storage.local.set({ lockLeft: left, lockSeen: now, lockUntil: 0 });
  return left;
}

async function lockApply() {
  const on = await lockCount() > 0;
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: [LOCK_RULE],
    addRules: on ? [{ id: LOCK_RULE, priority: 5000, action: { type: "redirect", redirect: { extensionPath: "/lock.html" } },
      condition: { regexFilter: "^https?://", resourceTypes: ["main_frame", "sub_frame"] } }] : []
  });
  clearInterval(lockTimer);
  if (!on) return chrome.alarms.clear("thurea-lock");
  lockTimer = setInterval(lockTick, LOCK_TICK);
  chrome.alarms.create("thurea-lock", { periodInMinutes: 0.5 });      // if the browser stops this worker
  // Pages already open are locked too (also a block page the search just landed on).
  const ours = ["porn-block.html", "search-check.html"].map(f => chrome.runtime.getURL(f));
  for (const t of await chrome.tabs.query({}))
    if (/^https?:/.test(t.url || t.pendingUrl || "") || ours.some(u => (t.url || "").startsWith(u)))
      chrome.tabs.update(t.id, { url: chrome.runtime.getURL("lock.html") }).catch(() => {});
}
const lockTick = () => lockRun(async () => { if (await lockCount() <= 0) await lockApply(); })
  .catch(e => thureaError("lockout", e));

const lockStrike = () => lockRun(async () => {
  if (await lockCount() > 0) return;
  const day = lockDay();
  const s = await chrome.storage.local.get({ lockStrikes: 0, lockStrikeDay: "" });
  const strikes = (s.lockStrikeDay === day ? s.lockStrikes : 0) + 1;
  await chrome.storage.local.set({ lockStrikes: strikes, lockStrikeDay: day, lockLeft: strikes * LOCK_STEP, lockSeen: Date.now() });
  await lockApply();
  // A buddy (opt-in, chosen in Thurea) hears that the browser locked and for how long: never the
  // search. Thurea's helper drops it for the service, which sends nothing without a buddy.
  try {
    chrome.runtime.sendNativeMessage("com.thurea.family", { type: "lockout", minutes: strikes * LOCK_STEP / 60000 },
      () => void chrome.runtime.lastError);
  } catch {}
});

chrome.alarms.onAlarm.addListener(a => { if (a.name === "thurea-lock") lockTick(); });
lockRun(lockApply).catch(e => thureaError("lockout", e));
