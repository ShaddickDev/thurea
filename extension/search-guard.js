// Porn typed into a page, on every site: Grok's and other AI chats' prompts, X's and Reddit's own
// search boxes, any site's search or text box. Searches made inside a page often never change the
// address (or send it as JSON), so the address rules can't see them; this reads what you type.
// Needs lib/obscenity.min.js and adult-words.js loaded first (manifest.json).
//  - As you type: each finished word is read with everything before it ("free sex " counts,
//    "free sexual" doesn't, "join" never stops at "joi").
//  - On Enter, a form being sent or a click on a button: the whole text is read.
// Porn (thureaAdult.classify, the same as the search rules): the box is emptied, nothing is sent,
// the tab goes to the block page and the browser lockout starts. Password boxes are never read,
// and nothing typed leaves the browser.
(() => {
  if (globalThis.thureaSearchGuard || !globalThis.thureaAdult) return;
  globalThis.thureaSearchGuard = true;
  const alive = () => { try { return !!(chrome.runtime && chrome.runtime.id); } catch { return false; } };
  // An adult's account lets escort and massage searches through (adult-services.js); anything
  // else, or no answer yet: they count.
  let services = false;
  try {
    chrome.runtime.sendMessage({ type: "adult:services" }).then(r => { services = !!(r && r.services === true); }, () => {});
  } catch {}

  const field = el => {
    if (!el || el.nodeType !== 1) return null;
    if (el.isContentEditable) {
      let top = el;
      while (top.parentElement && top.parentElement.isContentEditable) top = top.parentElement;
      return top;
    }
    if (el.tagName === "TEXTAREA") return el;
    if (el.tagName === "INPUT" && /^(|text|search|url|email)$/i.test(el.type || "")) return el;
    return null;
  };
  const textOf = el => el.isContentEditable ? el.innerText || el.textContent || "" : el.value || "";
  // X and Reddit have no SafeSearch, so more counts there (opts.feed in adult-words.js).
  const onFeed = thureaAdult.isFeed(location.hostname);
  const isPorn = (text, feed = true) => {
    const t = String(text || "").slice(0, 2000);
    if (!t.trim()) return false;
    // A medical search on a site with SafeSearch is left for the educational page.
    if (!onFeed && thureaAdult.education(t)) return false;
    return thureaAdult.classify(t, { services, feed: onFeed && feed }) === "porn";
  };

  const empty = el => {
    try {
      if (el.isContentEditable) {
        el.focus();
        document.execCommand("selectAll", false);
        document.execCommand("delete", false);
        if (textOf(el).trim()) el.textContent = "";
      } else {
        const set = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value")?.set;
        set ? set.call(el, "") : (el.value = "");
      }
      el.dispatchEvent(new Event("input", { bubbles: true }));
    } catch {}
  };
  let blocked = false;
  const block = el => {
    if (el) empty(el);
    if (blocked || !alive()) return;
    blocked = true;
    try { chrome.runtime.sendMessage({ type: "porn:typed" }).catch(() => {}); } catch {}
  };

  let last = null;     // the box typed in last (for a click on its send button)
  // As you type: only finished words (the text up to the last space or punctuation).
  document.addEventListener("input", e => {
    const el = field(e.composedPath ? e.composedPath()[0] : e.target) || field(e.target);
    if (!el) return;
    last = el;
    const text = textOf(el);
    const done = text.replace(/[\p{L}\p{N}*]+$/u, "");
    // "sex " may still become "sex education". A bare word is blocked when the search is sent.
    if (!onFeed && thureaAdult.educationPending(text)) return;
    if (isPorn(done, "typing")) block(el);
  }, true);

  const stop = e => { e.preventDefault(); e.stopImmediatePropagation(); };
  // Enter sends the search or the prompt.
  document.addEventListener("keydown", e => {
    if (e.key !== "Enter" || e.isComposing) return;
    const el = field(e.composedPath ? e.composedPath()[0] : e.target) || field(e.target);
    if (el && isPorn(textOf(el))) { stop(e); block(el); }
  }, true);
  // A form being sent: every box in it.
  document.addEventListener("submit", e => {
    const boxes = [...(e.target.querySelectorAll ? e.target.querySelectorAll("input, textarea, [contenteditable]") : [])]
      .map(field).filter(Boolean);
    const hit = boxes.find(el => isPorn(textOf(el)));
    if (hit) { stop(e); block(hit); }
  }, true);
  // A send or search button (Grok, ChatGPT and X send with a button, not a form).
  const press = e => {
    if (!last || !last.isConnected) return;
    const btn = e.target && e.target.closest && e.target.closest("button, [role=button], input[type=submit], input[type=button]");
    if (btn && isPorn(textOf(last))) { stop(e); block(last); }
  };
  document.addEventListener("pointerdown", press, true);
  document.addEventListener("click", press, true);
  // Text pasted or dropped in whole.
  document.addEventListener("paste", e => {
    const el = field(e.target);
    const text = e.clipboardData ? e.clipboardData.getData("text") : "";
    if (el && isPorn(textOf(el) + " " + text)) { stop(e); block(el); }
  }, true);

  // Pages that change address without loading (X, Reddit, YouTube, Grok): the search in the
  // new address, including X's /search?q= and /hashtag/… and Reddit's /search/?q= and /r/….
  const KEYS = ["q", "p", "query", "text", "search_query", "keyword", "term", "search"];
  let seen = "";
  const checkAddress = () => {
    if (location.href === seen) return;
    seen = location.href;
    const p = new URLSearchParams(location.search);
    const query = KEYS.map(k => p.get(k)).filter(Boolean).join(" ");
    // X's hashtags and Reddit's communities are searches in the path (/hashtag/porn, /r/gonewild).
    const path = thureaAdult.feedPath(location.href);
    if (isPorn(query) || (path && isPorn(path.text, path.feed))) block(null);
  };
  checkAddress();
  setInterval(checkAddress, 500);
})();
