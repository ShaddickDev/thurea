// Account manager, page side. Put into a sign-in tab by accounts-bg.js only, on the account's own
// sign-in host. It fills in the email, presses Next / Continue, then picks the site's "passkey /
// security key" option (via "Try another way" if the site asks for a password first), so all
// that's left is touching or tapping the YubiKey. It NEVER reads or types into a password field,
// never types a PIN, and stops after 2 minutes on a page.
(() => {
  if (globalThis.__thureaFill) return;
  globalThis.__thureaFill = true;

  const PASSKEY = /^(sign in with (a |your )?(passkey|security key)|use (a |your )?(passkey|security key)|(use )?(a )?(usb or nfc )?security key|continue with (a |your )?passkey|passkey|sign in with passkey)$/i;
  const OTHER_WAY = /^(try another way|more ways to sign in|sign in another way|other ways to sign in|use another method)$/i;
  const NEXT = /^(next|continue|sign in|log in|login)$/i;
  const USERISH = /e-?mail|user|login|identifier|account/i;

  let email = "", filled = false, stop = 0, timer = null;

  const text = el => (el.innerText || el.textContent || el.value || el.getAttribute("aria-label") || "").replace(/\s+/g, " ").trim();
  const visible = el => !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length) && getComputedStyle(el).visibility !== "hidden";
  const clickables = () => [...document.querySelectorAll("button, a[href], [role=button], input[type=submit], input[type=button]")].filter(visible);

  function emailField() {
    const inputs = [...document.querySelectorAll("input")].filter(i => visible(i) && !i.disabled && !i.readOnly);
    if (inputs.some(i => i.type === "password" && i.value)) return null;     // someone's mid-password: hands off
    return inputs.find(i => i.type === "email")
      || inputs.find(i => (i.type === "text" || i.type === "") && /username|email/.test(i.autocomplete || ""))
      || inputs.find(i => (i.type === "text" || i.type === "") && USERISH.test(`${i.name} ${i.id} ${i.placeholder} ${i.getAttribute("aria-label") || ""}`))
      || null;
  }

  function setValue(input, v) {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set;
    input.focus();
    set.call(input, v);
    input.dispatchEvent(new Event("input", { bubbles: true }));
    input.dispatchEvent(new Event("change", { bubbles: true }));
  }

  async function tap(el) {
    const r = await chrome.runtime.sendMessage({ type: "accounts:tap" }).catch(() => null);
    if (r && r.ok) el.click();
    return !!(r && r.ok);
  }

  async function step() {
    if (Date.now() > stop) return done();
    const passwordShown = [...document.querySelectorAll("input[type=password]")].some(visible);

    // 1. The site offers a passkey / security key: pick it. The key does the rest.
    const pk = clickables().find(b => PASSKEY.test(text(b)));
    // Tapped once only: the browser's own security-key prompt is open now, and tapping again would restart it.
    if (pk && filled) { if (await tap(pk)) return done(); }

    // 2. The email box: fill it once (only if it's empty or already holds this email), then Next.
    if (!filled) {
      const f = emailField();
      if (f && (!f.value || f.value.trim().toLowerCase() === email)) {
        if (f.value.trim().toLowerCase() !== email) setValue(f, email);
        filled = true;
        const form = f.form;
        const next = clickables().find(b => NEXT.test(text(b)) && (!form || form.contains(b) || !b.closest("form")));
        if (next) setTimeout(() => next.click(), 300);
        else if (form && form.requestSubmit) setTimeout(() => form.requestSubmit(), 300);
        return later(1500);
      }
      // Already past the email (the hint in the link filled it): treat it as filled.
      if (passwordShown || pk) filled = true;
    }

    // 3. Asked for a password instead: "Try another way" (tapping only — the password box is yours).
    if (filled && passwordShown && !pk) {
      const other = clickables().find(b => OTHER_WAY.test(text(b)));
      if (other && await tap(other)) return later(2000);
    }
    later(1000);
  }

  function later(ms) { clearTimeout(timer); timer = setTimeout(step, ms); }
  function done() { clearTimeout(timer); observer.disconnect(); }

  const observer = new MutationObserver(() => later(400));

  chrome.runtime.onMessage.addListener(msg => {
    if (msg?.type !== "accounts:fill" || typeof msg.email !== "string") return;
    if (!Array.isArray(msg.hosts) || !msg.hosts.includes(location.hostname) || location.protocol !== "https:") return;
    email = msg.email.trim().toLowerCase();
    stop = Date.now() + 2 * 60_000;
    observer.observe(document.documentElement, { childList: true, subtree: true });
    later(300);
  });
})();
