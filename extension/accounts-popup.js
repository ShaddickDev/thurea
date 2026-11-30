// Accounts (see accounts-catalog.js and accounts-bg.js). The popup lists them with Sign in;
// Settings → Accounts also adds, forgets and links to adding a key.
(() => {
  const $ = id => document.getElementById(id);
  const list = $("acctList"), svc = $("acctService"), url = $("acctUrl"), email = $("acctEmail"), note = $("acctNote");
  if (!list) return;
  const A = globalThis.thureaAccounts;
  const manage = !!svc;                      // Settings (the popup only signs in)
  const inPopup = document.body.dataset.page === "popup";

  if (manage) {
    for (const s of A.SERVICES) svc.add(new Option(s.name, s.id));
    svc.add(new Option("Another site…", "other"));
    svc.onchange = () => { url.hidden = svc.value !== "other"; };
  }

  function button(label, primary, onclick) {
    const b = document.createElement("button");
    b.textContent = label;
    if (primary) b.className = "primary";
    b.onclick = onclick;
    return b;
  }

  function draw(accounts) {
    list.replaceChildren();
    if ($("acctBox")) $("acctBox").hidden = !accounts.length;
    if (!accounts.length) {
      const e = document.createElement("div");
      e.className = "empty"; e.textContent = "No accounts yet.";
      list.append(e);
      return;
    }
    accounts.forEach((a, i) => {
      const row = document.createElement("div");
      row.className = "acct";
      const who = document.createElement("span");
      who.className = "who";
      who.title = a.email;
      who.textContent = `${A.label(a)} · ${a.email}`;
      row.append(who);
      row.append(button("Sign in", true, async () => {
        const r = await chrome.runtime.sendMessage({ type: "accounts:signin", index: i }).catch(() => null);
        if (r && r.ok) { if (inPopup) window.close(); return; }
        note.textContent = (r && r.error) || "Couldn't open the sign-in page.";
        if ($("acctAddBox")) $("acctAddBox").open = true;
      }));
      if (!manage) { list.append(row); return; }
      const s = A.byId(a.service);
      if (s && s.addKey) {
        const k = button("Add key", false, () => chrome.tabs.create({ url: s.addKey }));
        k.title = `Add your YubiKey to this ${s.name} account as a passkey`;
        row.append(k);
      }
      // Two taps: "✕" then "Forget?". Only Thurea's list changes; the account itself stays as it is.
      const x = button("✕", false, async () => {
        if (x.textContent === "✕") { x.textContent = "Forget?"; setTimeout(() => { x.textContent = "✕"; }, 3000); return; }
        const r = await chrome.runtime.sendMessage({ type: "accounts:remove", index: i }).catch(() => null);
        if (r) draw(r.list);
      });
      x.title = "Forget this account";
      row.append(x);
      list.append(row);
    });
  }

  if (manage) $("acctAdd").onclick = async () => {
    const account = A.clean({ service: svc.value, email: email.value, url: url.value });
    if (!account) {
      note.textContent = svc.value === "other" && !A.httpsUrl(url.value)
        ? "Give the site's sign-in page (https://…)." : "That doesn't look like an email address.";
      return;
    }
    const r = await chrome.runtime.sendMessage({ type: "accounts:add", account }).catch(() => null);
    if (!r) { note.textContent = "Couldn't save it."; return; }
    email.value = ""; url.value = ""; note.textContent = "";
    $("acctAddBox").open = false;
    draw(r.list);
  };

  chrome.runtime.sendMessage({ type: "accounts:list" }).then(r => r && draw(r.list)).catch(() => {});
})();
