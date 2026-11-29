// Block and lock screens: a motivational NIV verse or quote (encouragement.js), a different one
// each time the page opens. A verse ends with its reference and "NIV", as Biblica asks; the full
// NIV notice is in the credits (CREDITS.md and each app's settings).
(() => {
  const box = document.getElementById("encourage");
  const e = globalThis.thureaEncouragement;
  if (!box || !e) return;
  const pool = [...e.verses.map(v => ({ text: v.text, by: `${v.ref} (${e.abbreviation})` })), ...e.quotes];
  const pick = pool[Math.floor(Math.random() * pool.length)];
  const text = document.createElement("div"), by = document.createElement("div");
  text.className = "encourage-text"; by.className = "encourage-by";
  text.textContent = `“${pick.text.replace(/^“|”$/g, "")}”`;
  by.textContent = `— ${pick.by}`;
  box.replaceChildren(text, by);
  box.hidden = false;
})();
