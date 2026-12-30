# Buddy

A buddy is someone you trust who hears when something happens on your devices, so you can talk.
They never see what you looked at. It's opt-in: Thurea has no buddy until you add one.

![The Buddy page in the Thurea window](images/buddy-window.png)

## What a buddy hears, and what they never do

| Your buddy hears | They never get |
|---|---|
| Your browser locked after a search Thurea blocks, and for how long | The search, the site, the page title |
| Protection stopped on one of your devices for 5 minutes (Thurea's own short reason, like "DNS is 8.8.8.8"), and when it came back | Screenshots, anything on your screen |
| You loosened a rule: removed a buddy, unblocked sites, turned SafeSearch off | Which apps you use, or for how long |
| Your devices were quiet for a day (Thurea off or removed, or just switched off) | Your location, your messages |

Your own Thurea shows everything your buddy was told, under **Buddy → What *name* has been told**.
Removing a buddy tells them you did, so it's never a surprise.

## Add a buddy

* **Computer:** Thurea → **Buddy** → *Add a buddy*. Type their name and what they should call you;
  Thurea shows a ready-made message to send them (and a QR code). Without a family it asks for admin once, as any rule
  change does; with a family, only a parent can add one.
* **Android:** Thurea → **Buddy** → *Add a buddy*, then *Share* sends the message in any app.
* **Terminal:** `sudo thurea buddy add Sam --me Luke`; `sudo thurea buddy invite Sam` shows it again.

## Be someone's buddy

**Nothing on your phone is reset, blocked or signed out.** On an Android phone:

1. Install [Thurea for Android](https://github.com/ShaddickDev/thurea/releases/latest/download/thurea-android.apk)
   like any app (the link is in the message you were sent).
2. Copy the whole message, open Thurea, tap **Paste the invite**, then **Accept**, and allow
   notifications.

There it's an ordinary app that only listens for the person who asked you. It keeps itself up to
date, and you can uninstall it. It doesn't protect that phone; that's a separate setup
([install.md](install.md)).

Already have Thurea? Paste the message under **Buddy → I'm someone's buddy** on any computer or
phone, scan the QR code with that phone's camera, or run `thurea buddy accept CODE`. You don't
need a household of your own. There's no app for iPhone.

If the person's household is set up again or gets its own relay, they send the invite again
(**Buddy → Invite**) and you paste it: it updates the link, and what you heard before stays.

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
