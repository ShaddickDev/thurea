// Shown on every page while the lockout is on (lockout-bg.js). Counts down, then opens a new tab page.
// The background keeps the time (lockLeft); this page only shows it, so the computer's clock doesn't matter.
const left = document.getElementById("left"), more = document.getElementById("more");
let ms = 0, at = performance.now(), over = false;
const take = v => { ms = v; at = performance.now(); over = v <= 0; };
const tick = () => {
  if (over) {
    left.textContent = "0:00";
    thureaPage.newTab();
    return;
  }
  const s = Math.max(0, Math.ceil((ms - (performance.now() - at)) / 1000));
  left.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  setTimeout(tick, 1000);
};
chrome.storage.local.get({ lockLeft: 0, lockStrikes: 1 }).then(s => {
  take(s.lockLeft);
  more.textContent = `Each blocked search today adds 5 more minutes (this one: ${s.lockStrikes * 5}). It starts again at 5 minutes tomorrow.`;
  tick();
});
chrome.storage.onChanged.addListener((c, area) => { if (area === "local" && c.lockLeft) take(c.lockLeft.newValue || 0); });
