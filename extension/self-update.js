// Thurea's extension keeps up with Thurea. On a computer, the installed Thurea serves the
// extension's update (127.0.0.1:8137/updates.xml, or the store for a store copy); Chromium on its
// own only looks every few hours, so the extension asks every 15 minutes and, when a newer
// version is waiting, restarts into it at once rather than whenever the browser next restarts.
// The browser still checks the update's signature and that it comes from the same extension ID.
const SELF_UPDATE_ALARM = "thurea-self-update";

async function selfUpdateCheck() {
  if (!chrome.runtime.requestUpdateCheck) return;
  try {
    const r = await chrome.runtime.requestUpdateCheck();
    // Chromium: { status, version }. Firefox: an array [status, details].
    const status = Array.isArray(r) ? r[0] : r && r.status;
    chrome.storage.local.set({ selfUpdate: { at: Date.now(), status: String(status || "") } });
  } catch (e) {
    chrome.storage.local.set({ selfUpdate: { at: Date.now(), status: "error", msg: String(e && e.message || e).slice(0, 200) } });
  }
}

chrome.runtime.onUpdateAvailable?.addListener(details => {
  chrome.storage.local.set({ selfUpdate: { at: Date.now(), status: "installing", version: details && details.version } });
  chrome.runtime.reload();
});
chrome.alarms.create(SELF_UPDATE_ALARM, { periodInMinutes: 15, delayInMinutes: 1 });
chrome.alarms.onAlarm.addListener(a => { if (a.name === SELF_UPDATE_ALARM) selfUpdateCheck(); });
