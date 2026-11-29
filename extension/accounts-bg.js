// Account manager, service-worker side (see accounts-catalog.js).
//
// "Sign in" in the popup opens the account's sign-in page in a new tab and remembers, for that
// tab only and for 5 minutes, which email to fill in. Whenever that tab finishes loading a page
// on the account's own sign-in host, accounts-fill.js is put into it (top frame only) and given
// the email. Nothing is put into any other tab or site, and no password is ever stored or typed.

const SIGNIN_MINUTES = 5;
const MAX_PASSKEY_TAPS = 3;

const pendingKey = tabId => `signin:${tabId}`;

async function accountsList() {
  const { accounts } = await chrome.storage.local.get("accounts");
  return (Array.isArray(accounts) ? accounts : []).map(thureaAccounts.clean).filter(Boolean);
}

async function accountsSave(list) {
  const seen = new Set(), out = [];
  for (const a of list.map(thureaAccounts.clean).filter(Boolean)) {
    const k = `${a.service}\t${a.email}\t${a.url || ""}`;
    if (!seen.has(k)) { seen.add(k); out.push(a); }
  }
  await chrome.storage.local.set({ accounts: out });
  return out;
}

async function accountsSignIn(acct) {
  acct = thureaAccounts.clean(acct);
  if (!acct) return { error: "That account can't be signed in" };
  const url = thureaAccounts.signInUrl(acct), hosts = thureaAccounts.hostsFor(acct);
  if (!url || !hosts.length) return { error: "No sign-in page for that account" };
  const tab = await chrome.tabs.create({ url });
  await chrome.storage.session.set({
    [pendingKey(tab.id)]: { email: acct.email, hosts, until: Date.now() + SIGNIN_MINUTES * 60_000, taps: 0 },
  });
  return { ok: true };
}

async function pendingFor(tabId) {
  const k = pendingKey(tabId);
  const p = (await chrome.storage.session.get(k))[k];
  if (!p) return null;
  if (Date.now() > p.until) { await chrome.storage.session.remove(k); return null; }
  return p;
}

function hostAllowed(url, hosts) {
  try {
    const u = new URL(url);
    return u.protocol === "https:" && hosts.includes(u.hostname);
  } catch { return false; }
}

chrome.tabs.onUpdated.addListener(async (tabId, info, tab) => {
  if (info.status !== "complete") return;
  const p = await pendingFor(tabId).catch(() => null);
  if (!p || !hostAllowed(tab.url, p.hosts)) return;
  try {
    await chrome.scripting.executeScript({ target: { tabId, frameIds: [0] }, files: ["accounts-fill.js"] });
    await chrome.tabs.sendMessage(tabId, { type: "accounts:fill", email: p.email, hosts: p.hosts }, { frameId: 0 });
  } catch (e) { console.debug("[Thurea] sign-in helper:", e && e.message); }
});

chrome.tabs.onRemoved.addListener(tabId => { chrome.storage.session.remove(pendingKey(tabId)).catch(() => {}); });

chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (typeof msg?.type !== "string" || !msg.type.startsWith("accounts:")) return;
  if (msg.type === "accounts:tap") {
    // accounts-fill.js asks before each passkey-button tap, so it can't loop on a page.
    const tabId = sender.tab && sender.tab.id;
    if (tabId == null || sender.frameId !== 0) { reply({ ok: false }); return; }
    (async () => {
      const p = await pendingFor(tabId);
      if (!p || !hostAllowed(sender.url || sender.tab.url, p.hosts) || p.taps >= MAX_PASSKEY_TAPS) return reply({ ok: false });
      p.taps++;
      await chrome.storage.session.set({ [pendingKey(tabId)]: p });
      reply({ ok: true });
    })();
    return true;
  }
  // The rest come from Thurea's own popup only.
  if (sender.tab || sender.id !== chrome.runtime.id) return;
  if (msg.type === "accounts:list") { accountsList().then(list => reply({ list, services: thureaAccounts.SERVICES })); return true; }
  if (msg.type === "accounts:add") { accountsList().then(l => accountsSave([...l, msg.account])).then(list => reply({ list })); return true; }
  if (msg.type === "accounts:remove") {
    accountsList().then(l => accountsSave(l.filter((_, i) => i !== msg.index))).then(list => reply({ list }));
    return true;
  }
  if (msg.type === "accounts:signin") {
    accountsList().then(l => l[msg.index] ? accountsSignIn(l[msg.index]) : { error: "No such account" }).then(reply);
    return true;
  }
});
