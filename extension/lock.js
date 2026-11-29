// Shown on every page while the lockout is on (lockout-bg.js). Counts down, then opens a new tab page.
const left = document.getElementById("left"), more = document.getElementById("more");
let until = 0;
const tick = () => {
  const ms = until - Date.now();
  if (ms <= 0) {
    left.textContent = "0:00";
    chrome.tabs.getCurrent(tab => tab && chrome.tabs.update(tab.id, { url: "chrome://newtab/" }));
    return;
  }
  const s = Math.ceil(ms / 1000);
  left.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  setTimeout(tick, 1000);
};
chrome.storage.local.get({ lockUntil: 0, lockStrikes: 1 }).then(s => {
  until = s.lockUntil;
  more.textContent = `Each blocked search today adds 5 more minutes (this one: ${s.lockStrikes * 5}). It starts again at 5 minutes tomorrow.`;
  tick();
});
chrome.storage.onChanged.addListener((c, area) => { if (area === "local" && c.lockUntil) until = c.lockUntil.newValue || 0; });
