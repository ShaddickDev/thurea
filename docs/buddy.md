# Buddy

A buddy is someone you trust who hears when something happens on your devices, so you can talk.
They never see what you looked at. It's opt-in: Thurea has no buddy until you add one.

![The Buddy page in the Thurea window](images/buddy-window.png)

## What a buddy hears, and what they never do

| Your buddy hears | They never get |
|---|---|
| Your browser locked after a search Thurea blocks, and for how long | The search, the site, the page title |
| Protection stopped on one of your devices for 5 minutes (Thurea's own short reason, like "DNS is 8.8.8.8"), and when it came back | Screenshots, anything on your screen |
| You loosened a rule: removed a buddy, unblocked sites, opened escort sites, turned SafeSearch off | Which apps you use, or for how long |
| Your devices were quiet for a day (Thurea off or removed, or just switched off) | Your location, your messages |

Your own Thurea shows everything your buddy was told, under **Buddy → What *name* has been told**.
Removing a buddy tells them you did, so it's never a surprise.

## Add a buddy

* **Computer:** Thurea → **Buddy** → *Add a buddy*. Type their name and what they should call you;
  Thurea shows an invite (a code and a QR code). Without a family it asks for admin once, as any rule
  change does; with a family, only a parent can add one.
* **Android:** Thurea → **Buddy** → *Add a buddy*, then *Share* sends the invite in any app.
* **Terminal:** `sudo thurea buddy add Sam --me Luke`; `sudo thurea buddy invite Sam` shows it again.

Your buddy pastes the invite in their Thurea, on any computer or phone: **Buddy → I'm someone's
buddy** (or `thurea buddy accept CODE`). They don't need a household of their own.

## Escort and hook-up advert sites

Blocked on every account by default. An adult can open them for adults (Buddy → *Your rules*, or
`thurea buddy sites open`); a buddy is told. Children's accounts and phones always block them.

## How it works (and why it costs nothing)

* Each buddy has their own key, made from your household's key. Alerts are sealed with it
  (XChaCha20-Poly1305) on your device before they leave.
* With no relay of your own, alerts travel through **ntfy.sh**, a free, open-source public message
  service that needs no account. It sees only scrambled text under a random topic name, and keeps it
  for a few hours. Thurea sends very little: about two dozen small messages a day per device, well
  under ntfy.sh's 250 a day.
* If your household runs its own relay (Family → Settings → Away from home), alerts use that instead.
* Each of your devices keeps an alert until your buddy's device confirms it (for up to 14 days), so
  a buddy whose phone was off still hears everything when it comes back on.
* A children's device never sends anything to a buddy. Children are their parents' business.

Everything is in [`crates/thurea-core/src/buddy.rs`](../crates/thurea-core/src/buddy.rs) and
[`buddynet.rs`](../crates/thurea-core/src/buddynet.rs).
