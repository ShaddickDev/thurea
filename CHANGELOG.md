# Changelog

Each release's section below is used as its GitHub release notes (`release/publish.sh`).

## Next

### A new, friendlier look in every app
- **One green tile says "All safe here"**, and turns amber with a "!" when something needs a look. It's
  the first thing in the Thurea window, on Android, in the Windows tray and in Omurea.
- **Each child has a colour and a ring** that shows how much of today is left. Tap it for that child.
- **Children's questions are answered where you see them**: 30 minutes, 2 hours, always or no.
- **Android has a bar at the bottom** (Home, Family, Buddy, Apps, Settings), and a page for each child
  with more time, limits, bedtime and rules in one place.
- **Five places in the Thurea window** instead of a tab for everything. Devices and phone setup are
  inside Family.
- A rounder, larger typeface (Nunito), drawn icons instead of emoji, and a violet shield.
- The System, Light, Dark, Black and Expressive themes all stay, and Omurea still wears your Omarchy theme.
- Nothing about filtering changes.

## 1.1.10

### Phone setup without signing out
- **Scan one code.** On the first Welcome screen, tap the same spot 6 times and scan. Thurea is
  in charge before the home screen. Then sign in, and switch on the helper. Nobody is signed out
  in the middle of setup. Family DNS is locked, and filtering cannot be switched off.
- **A phone that is already set up cannot become device owner until it is factory reset.**
  Factory reset erases the phone. Back up photos first. There is no setup that leaves the app
  removable or family DNS unlocked.
- Updating a phone that already has Thurea still leaves every account signed in.

### Clearer protection, and sexual searches blocked
- **Sexual search words are blocked on their own** (sex, sexy, vagina, penis, bj, joi, cei, cum,
  ejaculation, dildo, and other sexual words such as nude, naked, fuck and dick), including when
  they are spaced out or disguised, on search engines, social sites and in-app search. "sex" as
  its own word always blocks. A bare sexual search stays blocked, with the same lockout.
  A medical search such as sex education, what is a vagina, vagina anatomy or penis anatomy
  opens educational results only: Google AI Mode, SafeSearch on, every image covered, and the
  Images tab is the block page. Names that contain another word (Moby Dick, blue tits, naked
  eye) still pass. Adult-topic searches still open in Google AI Mode, with SafeSearch on and
  every image covered. An image search of an adult topic, of anatomy, or of a sexual word is
  the block page.
- **A blocked search is cleared.** On Android the search box is emptied and the app starts again.
  In the browser the search is removed from history, and the browser window is restarted as far
  as the extension can: a new window opens on the lock page and the old window closes. The
  lockout is unchanged: 5 minutes, then 10, 15…
- **Calmer screens, and setup a beginner can follow.** The control centre, Android, the Windows
  window, Omurea and the extension screens show whether the device is protected, with larger
  status, quieter warnings, obvious primary actions and readable steps. Phone setup is one
  Welcome-screen scan. A phone that is already set up is factory reset first. There is no setup
  that leaves the app removable or family DNS unlocked. Adding a buddy is one path, and nothing
  is reset. Filtering still can't be switched off.

### Adding a buddy is easy
- **Your buddy's phone needs no reset and no setup.** They install Thurea like any app, tap **Paste
  the invite**, and that's it. On a phone that's only someone's buddy, Thurea blocks nothing, changes
  nothing and can be uninstalled.
- **One message to send.** *Copy the message* (or *Share* on Android) says what a buddy is, links the
  app and holds the invite. Pasting the whole message works everywhere, not just the code.
- **The invite's QR code opens Thurea** on a phone that has it, and is big enough to scan on computers
  (it was drawn tiny).
- **A new invite updates the old one**: if your household is set up again or gets its own relay, your
  buddy pastes the new invite and keeps what they heard before.
- Thurea asks a buddy's phone to allow notifications, and says so if they're off.

### Adult apps on Android
- **Porn apps are blocked wherever they come from** (an APK, an app store, a computer), on every
  phone: Thurea knows them by their names and their maker's site, hides them as they are installed
  and tells you. An app that gets a new name or icon later is checked again.
- **New browsers are hidden as soon as they are installed**, before anything that waits on the
  network, and so is any app that calls itself a browser.

### Steadier protection on Android
- **Flight mode no longer unlocks the family DNS.** The lock is let go only on a network that blocks
  it, and Thurea tries again on the next network instead of up to 15 minutes later.
- **One failing part never stops the others.** Each part of the protection runs by itself and says so
  if it fails, and rules that can't be read never replace working ones.
- **After a restart** the protection that needs no network is back first, without waiting for one.
- **The relay** can't be filled up by forged addresses.

### Bugs fixed: family rules on computers
- **"Ask a parent" from a computer reaches the parents.** When a child asked for a site from their
  account on a shared computer, every other device dropped the request, and a parent using that same
  computer never saw it either.
- **A computer marked as a child's own device follows the child's rules.** Before, that changed
  nothing unless each account was given to the child as well.
- **Windows: screen time, bedtime and "Lock now" work on more PCs**: with account names that have
  spaces, with Windows in another language, and on editions without the "query user" command.
- **"Lock now" locks every account a child has** on a computer, not just the first.
- **Screen time keeps counting when the household connection can't start**, and today's minutes
  aren't lost if the computer stops while they are being saved.
- **A child's account is recognised by the system's own account**, not by a name a program can be
  started with.
- A misspelt child's name is an error in `thurea family` commands, instead of quietly making up a child.

### Bugs fixed: updates and connections
- **Windows updates no longer get stuck on Thurea's own running program** (the household service and
  the browsers' helper), which could stop an update from installing.
- **The relay is found again within 30 seconds** if it couldn't be looked up when Thurea started,
  instead of 5 minutes, and a relay that also has an IPv6 address works.
- **Changes handed to Thurea's service aren't lost** when it looks while one is still being written, and
  nothing put in that folder can make the service hang.
- **Android**: an app store download that was interrupted can be started again.
- Windows: "Set up a phone" scrolls on small screens.
- **Windows: the protection report is right.** It always said the extension was missing from a browser,
  even with every browser in order, and it said "protected" when exactly one check had failed.
- **Android: Repair also installs the new MicroG** when that is all that's missing for signing in to YouTube.
- Windows: the verse of the day changes at your midnight, not at midnight UTC.

### YouTube and Twitch update without getting in your way (Android)
- **An update never closes the app you're watching.** A finished update waits until the app isn't on
  screen (also not in a corner) and nothing is playing, then installs by itself.
- **It saves your mobile data and battery**: updates start by themselves on Wi-Fi, with the battery
  above 30% or charging. "Update now" starts one at any time.
- **A new Pinned apps screen**: a live progress bar with the step and the megabytes, what each app is
  waiting for in plain words, and Check now, Update now and Install now. It no longer flickers or
  jumps while you read. The notification shows the same progress.
- **Quieter**: an update that goes well sends no notification, and you hear about one that doesn't
  only when it keeps failing.
- **YouTube can sign in with the newest patches again.** Morphe moved Google sign-in to a new app,
  MicroG 8, which the patches from 25 December on need. Thurea now installs it next to the old one,
  also on phones where YouTube already lost its sign-in, and MicroG copies your accounts over. This
  also fixes "MicroG-RE's release couldn't be read" when making YouTube for the first time. On a
  child's phone a parent approves the new MicroG once, like any new app.
- An update is never swapped for an older version by itself, which would remove your downloads.
- An update cut off by a restart is picked up again, and Thurea's own update waits until patching is done.

### Porn searches: gone when you open the app again
- **An app where a porn search was blocked starts afresh on Android.** It used to be sent to the
  background with the search still open, so opening it again showed the results. Only the app's name is remembered, never the search.
- **Search boxes are read when an app comes to the front**, not only while you type, and in Chrome
  the address of the open page is read too.

## 1.1.9

### Harder to get around
- **The browser lockout can't be skipped with the clock.** It counts time that really passed while
  the browser is open, so moving the computer's clock doesn't end it, and neither does a restart.
- **Web proxies and Tor gateways are blocked** on every account (CroxyProxy, ProxySite, onion.ws…), and
  a porn site opened through Google Translate, the Wayback Machine, archive.today and similar gets
  the block page. On phones, Google's translated copies of whole sites (translate.goog) are blocked;
  Chrome's own Translate still works.
- **Firefox**: no Troubleshoot Mode (it starts without Thurea), about:config or about:profiles. On
  Windows the rules now reach portable copies too.
- **Chrome, Edge, Brave…**: no remote debugging from outside the browser, and no Internet Explorer mode
  in Edge, where no extension runs.
- **Windows**: browsers that can't take the Thurea extension can't run (Internet Explorer, Arc,
  DuckDuckGo, Maxthon, UC Browser, Pale Moon, SeaMonkey, qutebrowser and a few more).
- **Linux**: Tor Browser, Mullvad Browser and Opera are stopped when they come from Flatpak or are just
  unpacked in a home folder. Masking, replacing or overriding Thurea's services is undone, and the
  update check now also puts the protection back.
- **Android**: no work profile, private space or cloned apps (a second phone inside the phone), and
  no network reset, on every phone. Safe mode, which starts the phone without Thurea's helper, is now
  off on adults' phones too; factory reset stays available there for recovery.

### Porn searches: blocked everywhere, on every account
- **"porn" inside a word is porn**: "pornstar", "hotporn", "pornvideos", "pornography", "xxxvideos",
  "hentaihaven", and spaced-out or disguised spellings ("p o r n", "p0rn", "pr0n"). These slipped
  through before because only whole words counted.
- **SFW compounds still pass**: foodporn, unixporn, earthporn, cityporn, mapporn and the rest of
  Reddit's SFW Porn Network, as one word or as r/… and #…. Names stay fixed as before (Shaddick,
  Moby Dick, Sussex…).
- **The block page on every site**: a porn search on Google, Bing or DuckDuckGo now gets the
  block page instead of Google AI Mode (adult-health topics still open in AI Mode).
- **Grok and other apps' sites**: Grok, Instagram, Facebook, Threads, Tumblr, Pinterest, Bluesky,
  Twitch, Kick, Discord, ChatGPT, Gemini, Perplexity and more are checked like Reddit and X.
- **Typed into a page**: porn typed into any page's own search or prompt box (Grok's prompt, X's
  and Reddit's search, any site's box) is emptied, blocked and starts the browser lockout. X's
  in-app search is also read from its own requests. Password boxes are never read.
- **In the phone's apps**: porn typed into any app on Android (X, Grok, Reddit, TikTok…) empties
  the box and sends the app home. The text is only checked on the phone, never kept or sent.
- Adult accounts and single adults get the same: only escort and massage searches pass there,
  "escort porn" never does.
- **AdultWork is blocked again on every account**: besides adverts it sells porn clips and webcam
  shows. Vivastreet, Massage Republic, Tryst, Slixa and Eros stay open for adults.

### X and Reddit searches
- **One-word searches count on X and Reddit**: they have no SafeSearch, so "nudes", "tits", "sex",
  "big ass", "naked women", "rule 34" or "gonewild" are blocked there. Longer ordinary searches
  ("sex education", "Moby Dick") and foodporn or unixporn still work.
- **Searches in the address**: X hashtags (x.com/hashtag/…) and Reddit communities and topics
  (reddit.com/r/gonewild) are read like a search.
- **Searches made by tapping**: in X's and Reddit's Android apps the search box above the results
  is read too, so a tapped suggestion, recent search or hashtag is blocked like a typed one. X and
  Reddit in the phone's Chrome count the same words.
- **Hidden spellings**: porn in other alphabets, lookalike letters and invisible characters inside
  the word count everywhere. On Android, text sent before Thurea had read it is now read too.

### Filtering can only get stricter
- **A loosening change can't be built or released**: a new check fails any pull request, push or
  release that takes a site, word or rule off a block list, or adds to anything that lets content
  through (adult-services sites and words, identity-verification sites, safe words and phrases,
  allow rules), on any account. New SFW compounds like foodporn are the only exception.
- **Nobody else's pull request can change Thurea** without the owner's review, and AI coding
  agents working on Thurea are told to refuse any change that loosens filtering.
- The porn-site list update never drops a site that is already blocked.

### YouTube and Twitch stay patched by themselves (Android)
- **Thurea looks for new patches every hour**, and right after Thurea itself is updated, then
  downloads, patches, checks and installs YouTube, YouTube Music and Twitch with nobody stepping in.
- **A change to the patcher rarely needs a new Thurea**: added or dropped options are handled, and
  if that isn't enough it uses the last patcher that worked, or the one this Thurea was tested with.
- **If the app version the patches prefer can't be downloaded**, the next one they support is used.
- **A failed try is repeated by itself**: a download after 1, 3, 6 and 12 hours, then daily; failed
  patching daily; and newer patches at once.
- **Twitch has all of YouTube's protection now**, including Go back.
- **A new build that keeps crashing is undone**: Thurea keeps the build that worked
  before and puts it back, or the official YouTube if there is none, then waits for newer patches.
- **"Go back"** in Pinned apps does the same by hand, for a build that opens but doesn't work well.
- An update Android refuses no longer costs you the app: the version from before is put back, and
  the update is tried again. An install cut off by a restart is picked up again too.

### A child's device stays a child's
- **When something goes wrong on a child's phone, it stays in child mode.** A damaged file, or
  Thurea's 15-minute check starting before the family's rules were read, could make the phone look
  like an adult's: blocked apps opened, factory reset and safe mode came back, and new apps no longer
  waited for a parent. Now only the family's rules can lift child mode. If they can't be read,
  everything that is closed stays closed until another family device sends them again.
- The family's rules and this device's household identity are saved in two copies, and a flat battery
  or crash can't leave half a file.
- **In the browser**, a child's rules stay on when Thurea's helper doesn't answer. Before, one missed
  answer removed them until the next check.
- An app paused for installing other apps and an app closed for a child no longer reopen each other.
- **Linux**: a line in /etc/hosts that sends a blocked site somewhere else is switched off, and the
  status check notices any change to the file, not only a missing block list.

## 1.1.8

### Maintenance
- Fixes and small improvements.

## 1.1.7

### Maintenance
- Fixes and small improvements.

### Omarea is now Omurea
- Thurea's Omarchy app has a new name: **Omurea**. The command is `omurea`, the bar widget is
  `thurea.omurea`, and the menu entry, key (SUPER + CTRL + U), launcher entry and notifications
  say Omurea.
- Updating carries everything over: the widget keeps its place in the bar, Omarea's menu entry,
  key, launcher entry and Waybar module are replaced by Omurea's, and your choices (notifications
  off, taken out of the bar, Omarea uninstalled) stay as they were. An `omarchy plugin add`
  checkout of Thurea is swapped for the package's copy as before.
- `omarea` still works, as another name for `omurea`.

## 1.1.6

### The browser extension, overhauled
- **A short toolbar button** about the page you're on: block ads here or pause them, what was
  blocked, hide an element, copy the address, its video and the sound of every tab. Settings that
  apply everywhere moved to Settings.
- **A full Settings page** (the extension's options): Protection, Sites (every paused site, every
  site allowed pop-ups, everything you've hidden, each with a way to undo it), Privacy and Panic,
  YouTube and Twitch, Accounts, Userscripts, Family, Appearance, Shortcuts, and About (version and
  the last problem, if any).
- **One look on every page**: the block, lock, VPN, redirect, downloader and userscripts pages now
  follow Appearance like the popup, with System as the default. With Thurea on the computer the
  extension's Appearance is Thurea's own setting: change it in either place.
- **Ask a parent from the browser**: on a child's account, a blocked site shows a page that names it
  with **Ask a parent**, the same request a child's phone sends. Once a parent allows it, the page
  opens the site. The browser checks the family's rules every minute instead of every two.
- **Fixed**: pausing Thurea on a site could let that site past the harmful-site blocker and a
  child's family rules. Pausing now pauses ad blocking only.
- **Fixed in Firefox**: the lock screen, block page and Panic left tabs on a page Firefox can't
  open; they now open a fresh tab (Panic: a blank page).
- The "Auto-confirm age prompts" switch is gone: Thurea never clicks through age prompts, so it did
  nothing.

### Porn searches: JOI, CEI and countdown videos
- Searches for JOI, CEI and gooning are blocked on every search engine and on Reddit, X, YouTube
  and TikTok (searches made inside those pages too), and start the browser lockout.
- Countdown-style videos are blocked by their combinations: "asmr countdown", "cum countdown",
  "asmr edging", "jerk off instructions". ASMR, countdowns and edging on their own still search
  normally ("asmr sleep", "countdown timer", "lawn edging").

## 1.1.5

### Updates: every device, minutes after a release
- Every Thurea checks GitHub for a new release every 15 minutes instead of every hour: Windows,
  Linux, Omarea and Android. Each check fetches only the small signed manifest.
- One updated device updates the rest: each device's household heartbeat now says which Thurea it
  runs, and a device that hears of a newer one checks at once (Linux starts
  `thurea-update.service`, Windows the "Thurea Update" task, Android its update check).
  `thurea status` shows every device's version.
- The browser extension asks the browser for its own update every 15 minutes and restarts into it
  straight away, instead of waiting for Chromium's check every few hours.
- Omarea updates with Thurea as before, now every 15 minutes, and `omarea update` checks at once.

### Buddy: someone you trust, never surveillance (opt-in)
- An adult can choose a buddy: a friend, a spouse, a pastor. Thurea never adds one by itself.
  Thurea window → **Buddy** → *Add a buddy* (or Thurea → Buddy on Android, or
  `thurea buddy add NAME`) makes an invite to send them, as a code or a QR code.
- The buddy hears only *that* something happened: the browser locked after a porn search (and
  for how long), protection stopped on one of the adult's devices for 5 minutes (and when it came
  back), a rule was loosened (a buddy removed, a site unblocked, SafeSearch off), or the
  adult's devices went quiet for a day. Never a site, a search, a page title, a screenshot or an
  app list. The adult sees everything their buddy was told, on the same page.
- Removing a buddy tells them, so it's never a surprise. With a family, only a parent can add or
  remove one; without a family it asks for admin, like any other rule.
- Anyone can be a buddy: paste the invite under Buddy → *I'm someone's buddy* on any Thurea
  (computer or phone). It needs no household of its own.
- Free forever, nothing to host: alerts are end-to-end encrypted (XChaCha20-Poly1305, a key per
  buddy) and travel through ntfy.sh, a free, open-source public message service, under a random
  topic it can't link to anyone. It only ever holds scrambled data, for a few hours. A household
  with its own relay uses that instead. Each device resends until the buddy's device confirms,
  so a buddy whose phone was off still hears everything.
- New `thurea buddy` commands: `add`, `invite`, `remove`, `accept`, `leave`.

### Every app has what the others have
- Settings → Updates in the Thurea window (Windows and Linux) and in Omarea's bar panel, as on
  Android: the version, the last check's result and **Check now**. On Linux any signed-in user may
  start a check (a polkit rule allows starting `thurea-update.service` and nothing else); Windows
  asks for admin. New `thurea update-now` command.
- The Windows tray app's own window has them too: Settings → Updates (version, last check, **Check
  now**) and Settings → Appearance, and the tray menu has *Check for updates now*.

### Appearance: drop-downs
- The theme is one drop-down (System, Light, Dark, Black, Material You Expressive) instead of five
  large buttons, in the Thurea window, the Windows tray app, Omarea and on Android. **System** (once
  called Auto) is the default: it follows Windows', Android's or your Omarchy theme. Expressive's colour is a second drop-down
  beside it, and a small preview shows the chosen look.
- The Windows tray app's window wears the theme too (it was always dark): the same drop-downs and
  preview, shared with the Thurea window. Auto and Expressive follow Windows' light or dark mode,
  and the window changes with it.
- Omarea has the picker too, in its bar panel's settings. System wears the Omarchy theme as before;
  the others colour the panel with Thurea's own palettes (Expressive is light or dark as the Omarchy
  theme is). The bar icon keeps the bar's colours.

### Lab
- The test lab always runs this checkout's Thurea: `lab/build-image.sh` rebuilds the binary (only
  what changed), refuses one whose version isn't `release/VERSION`, and repacks the VM image only
  when it's out of date. Phone setup by QR uses the same release build.
- `lab/scenario.sh` checks that every device runs and announces this release, and that none of
  them asks for an update; `--no-phone` runs the two computers without the Android SDK.
  `lab/lab.sh versions` shows which Thurea each device runs.

### README
- A new front page: the shield, what Thurea does at a glance, how updates reach every device, and
  install steps per platform.

## 1.1.4

### Appearance: five themes, on every app
- Settings → Appearance in the Thurea window (Linux and Windows) and on Android: **Auto** (follows
  your desktop's Omarchy theme, or the system's light or dark mode), **Light**, **Dark**, **Black**
  (true black for OLED screens) and **Material You Expressive**.
- Material You Expressive: tonal colours grown from one accent (blue, green, purple, rose or amber
  on a computer; your wallpaper's colours on Android 12 and later), rounder cards and buttons,
  bolder headings and springier motion.
- The browser extension's popup wears the theme chosen in the Thurea window, light ones included.
- One hierarchy for every app: the type scale, weights, spacing and corner sizes are computed by
  a Bend program (`bend/design.bend`) and generated into the window, the extension and Android
  (`design/generate.py`), so they can't drift apart. A Bend test checks the saved tokens.

### Cleaner window
- No "Connected" badge in the top corner. A short confirmation with a tick appears when a change
  applies (settings included); the corner only speaks up if Thurea can't be reached.
- Buttons and cards respond to presses, and the theme changes smoothly.
- The household setup page reads more clearly (*Start a new household* / *Join an existing
  household*), and Settings → *Preview the Family setup* shows the setup screens on a computer
  that's already set up, without changing anything.

### Android
- Fixed: patching Twitch failed with "Attempt to invoke virtual method 'int
  java.lang.String.length()' on a null object reference". Thurea handed ReVanced's patcher its
  aapt2 path and its framework folder the wrong way round, so the patcher couldn't read Twitch's
  resources. A failed patch now also writes its full error to the phone's log.
- The YubiKey guide is no longer a shortcut on the home screen (it still opens by itself when a
  key is plugged in or tapped, and from Accounts).

## 1.1.3

### Android: Twitch patches itself
- Fixed: patching Twitch always failed on Android 14 and later with "Writable dex file
  '…/patches-6.2.1.rvp' is not allowed". The patcher loads ReVanced's patches as code, and Android
  refuses code files an app can still change; Thurea now makes the patches file read-only first,
  as it already did for YouTube's. Twitch is then downloaded, patched, signed and installed quietly.
- The daily check for new Twitch, YouTube and YouTube Music patches no longer waits a whole day
  when it can't reach the patches server (no network, or the phone asleep): it tries again with the
  next check, 15 minutes later.
- If ReVanced's patches ever name only an older Twitch, Thurea finds it on APKMirror too (older
  releases are listed there under other names).

## 1.1.2

### Thurea window: one shield and a clearer layout
- One Thurea shield everywhere: the header, the Re-apply button and the window's taskbar icon all
  use the Thurea logo.
- Home leads with a large protection card that says when it was last checked, with Re-apply (or
  *Fix it now* when something is wrong) inside it. Every page has its own title, and section
  labels are smaller so they group the page instead of competing with it.
- The same layout on the other apps: the Omarea bar panel, the browser extension's popup and
  Android's home screen now lead with whether the device is protected, in large type, with when
  it was last checked underneath.
- The Downloads page's address box follows the light and dark theme (it stayed grey on Omarea).

### Omarea
- After Thurea updates itself, the bar picks up the new version at once, and laptops check for
  updates hourly on the real clock, including after sleep.

### Block and lock screens: a verse or a quote
- The browser's lock screen and the porn-block page show a motivational NIV verse or a short
  quote, chosen at random each time.
- The verse of the day switches from the WEB to the NIV on every platform. Biblica's copyright
  notice is in CREDITS.md and in each app's credits.

### README
- Real screenshots of the Thurea window in place of the drawn previews.

## 1.1.1

### Linux and Omarea: one app
- Everything Thurea does on a Linux computer is in one window: Home (protection, verse of the
  day, re-apply), Family, Phones, Downloads and Settings. It opens from one launcher entry
  (**Thurea**, or **Omarea** on Omarchy), one Omarchy menu entry, one key (SUPER + CTRL + U), the
  tray icon and the bar. The separate Omarea Family and Set up a phone launchers, the Omarea
  submenu and the SUPER + SHIFT + CTRL + U key are gone, and the tray no longer has its own page.
- The household is set up in the app: *Start our household* on the first computer, *We already
  have one* with the pairing code (Settings → Household → Show the code) on the others. Each asks
  for admin once in a window; `sudo thurea init` / `join` are no longer needed.
- Phone setup (new or in use) moved into the window's Phones page; the browser extension's phone
  and Thurea buttons open it too.

### Accounts: sign in with your YubiKey
- Thurea has an account manager on the phone (Accounts, which replaces Google sign-in) and in the
  browser extension (Thurea → 🔑 Accounts) on every desktop. Save Google, Microsoft, GitHub or any
  site's sign-in page with your email; *Sign in* fills in the email and picks the site's passkey /
  security-key option, and you touch or tap the YubiKey. *Add key* opens the site's page for
  adding the key as a passkey.
- Only emails are kept, never passwords or PINs: the passkeys live on the YubiKey.
- *Keep my phone* now remembers each Google account it signs back in, for one-tap sign-in later.

### Browser: porn blocker
- Searches are read as a whole, not one word at a time. Porn-only words (porn, pornhub, hentai…)
  still block on their own. Words that are also names or ordinary words (dick, cum, tits, escort,
  naked…) count only next to another adult word or a hint word (big, pics, video…), so "Luke
  Shaddick", "Moby Dick", "magna cum laude" and "Ford Escort" are no longer blocked.
- Disguised spellings such as "d1ck", "fuuuck" and "p0rn" are caught with the obscenity word list
  (MIT, credited in CREDITS.md). Swear words that aren't sexual are ignored.
- A porn search locks the browser: 5 minutes for the first one of the day, and 5 more for each
  further one (10, 15, 20…). The count starts again at midnight. Educational searches (sexual
  health and similar) don't count, and restarting the browser doesn't end the lock.

### Android
- VPNs are free on every phone but a child's (a Single adult install, a parent's phone): Thurea
  no longer disconnects a VPN that uses its own DNS. On a child's phone, every VPN must still use
  family DNS (1.1.1.3), or Thurea disconnects it for 90 seconds. Chrome keeps its family DNS and
  filters either way.
- The YubiKey guide is always open, even when the phone hasn't detected a key. Some phones never
  report one (NFC off, or the key's NFC switched off), which used to leave the guide closed. It
  still says when the key is connected and tailors the "touch / hold the key" steps to it.

## 1.1.0

### Android: ad-free apps made on the phone
- Thurea patches Twitch itself with ReVanced's patches: no computer and no ReVanced Manager. It
  downloads Twitch from APKMirror, merges its split APKs, patches, signs with a key that stays on
  the phone, and pins it (backup, restored if missing, can't be uninstalled). Pinned apps →
  Patch Twitch.
- Thurea patches YouTube and YouTube Music the same way with Morphe's patches, and installs
  MicroG-RE for Google sign-in. Pinned apps → Patch YouTube / Patch YouTube Music.
- Each app is patched again when new patches come out, which also moves it to the app version
  those patches support.
- Only downloads that can be checked are used: ReVanced's patches and patcher must carry
  ReVanced's OpenPGP signature, Morphe's patches Morphe's Ed25519 signature, Morphe's patcher
  Morphe Manager's signing certificate, and Twitch, YouTube and YouTube Music their makers'
  signing certificates.
- MicroG-RE updates install the build for the phone's processor.

### Releases
- Version numbers carry at ten: after 1.0.9 comes 1.1.0.

## 1.0.9

### Updates (every platform)
- Android: Thurea's own update check always runs, even if another background check fails, and a
  check made while offline is tried again within 15 minutes instead of an hour later.
- Android: Settings → Updates shows the last update check and checks at once when tapped.
- Android: a release signed with a different Android key is reported plainly instead of failing
  silently. The APK is downloaded straight to a file, and only over HTTPS.
- Windows and Linux: a signed release whose version or file name isn't plain is refused, as on
  Android. Fedora installs the checksum-verified package without asking for a GPG signature.

## 1.0.8

### Android
- The update check and the verse of the day now run in Thurea's Rust core, shared with Windows and
  Linux. A signed update whose version or file name isn't plain is refused.
- MicroG-RE and Morphe release info is read with a proper JSON parser instead of regular
  expressions, and only accepts a plain version and an `.apk` from MicroG-RE's own GitHub address.
- Chrome's managed settings (secure DNS, safe sites, SafeSearch, YouTube Restricted, no incognito,
  the blocklist) and the choice of family DNS now come from the Rust core. A child's plan with no
  DNS host now uses the household's instead of locking Private DNS to nothing.
- Today's screen time tally and what a child's screens say ("Today: 30 min · 30 min left", "Time's
  up for Games") now come from the Rust core. Today's count carries over the update.

## 1.0.7

### Windows
- The Windows download no longer carries any DNS setting: the Chromium policy file that locked
  the browsers' secure DNS to family DNS is gone, and the Firefox policy has no DNS over HTTPS lock.
  1.0.6 didn't apply them, and now they can't come back.
- Every release build now fails if anything shipped for Windows would change DNS (adapter DNS
  servers, Windows DNS over HTTPS, DNS rules, DNS firewall rules or browser secure-DNS policies).

## 1.0.6

### Android
- `thurea update-phone` (and `android/phone-setup.sh update`): updates Thurea on a phone over adb
  and never signs any account out, whether Thurea is device owner, device admin, or was taken off.
- Fixed: Chrome (and every other app) could lose the internet on networks that block DNS over TLS
  or intercept 1.1.1.x, because Private DNS was locked to family DNS regardless. Thurea now locks it
  only where family DNS answers, and Chrome's own secure DNS falls back where it can't reach it.
- Chrome on children's phones now uses CleanBrowsing's documented DNS-over-HTTPS address
  (`doh.cleanbrowsing.org/doh/family-filter/`) instead of its DNS-over-TLS host name.

### Windows
- **Install-Thurea.cmd**: one file that trusts Thurea's certificate and installs the MSIX.
  Double-click it and approve one Administrator prompt.
- Thurea's shield icon on the tray app, Thurea Setup, the Start menu and the MSIX tiles.
- Fixed: Thurea could break the PC's internet (some sites such as YouTube and Twitch first, then
  everything) by switching DNS to Cloudflare for Families. Thurea for Windows now never changes
  DNS: no adapter DNS servers, no Windows DNS over HTTPS, no browser secure-DNS policy and no
  firewall rules on DNS traffic. Filtering is done by the Thurea extension, SafeSearch and the
  blocked browsers.
- Updating puts back what older versions changed, once: adapters still set to Cloudflare for
  Families go back to the network's own DNS, and Thurea's DNS firewall rules, `DoHPolicy` and the
  browsers' DNS-over-HTTPS policies are removed. The Thurea task no longer runs on every network
  change (that was only for DNS); it still re-applies every 5 minutes and at startup.

## 1.0.5

### Windows
- Fixed: `thurea-windows.msix` from 1.0.4 failed to open with "Error in parsing the app package".
  The signing certificate is now included in the MSIX signature, so Windows can open it (after
  `Trust-Thurea.cmd` has been run once on the PC).

## 1.0.4

### Updates
- Android 12 and later install Thurea's own updates silently, even without device owner. When
  Android still wants a tap (Android 10/11), a "Thurea update ready" notification appears. Before,
  those phones never updated.
- Updating Thurea on Android never signs accounts out: `phone-setup.sh` on a phone where Thurea is
  already device admin now updates in place and keeps every account (WhatsApp included).
- The Linux tray restarts into the new version after an update.
- The family control centre no longer reuses a window still running an older version.
- Omarea installed with `omarchy plugin add` now follows Thurea's updates instead of staying on
  the version it was cloned at.

## 1.0.3

### Browser extension (every platform)
- Twitch ad blocking (vaft) and channel-point auto-claim are built in: they run on twitch.tv as
  soon as the extension is installed, in every Chromium and Firefox-family browser, with no
  "Allow User Scripts" switch to turn on. Copies in the userscript list are switched off once.
- Copy URL (Alt+Shift+L) and Download Video (Alt+Shift+D) work on Windows and every Linux, not
  only on Omarchy: the page copies the address itself, and videos go to Thurea's own downloader.

## 1.0.2

### Windows
- A new MSIX installer, `thurea-windows.msix` ("Thurea Setup"), next to the zip. It installs
  Thurea into Program Files the same way `Install Thurea.cmd` does, and removing "Thurea Setup"
  leaves Thurea in place.
- `Trust-Thurea.cmd`: run it once per PC as an Administrator so Windows trusts the certificate the
  MSIX is signed with. Then the MSIX installs.
- Tray: the gear menu now holds Re-apply protection, About (version, copyright, licence) and the
  credits; the home window shows Set up a phone, Another device and Family.

### Everything else
- Thurea is now MIT licensed (`LICENSE`, shipped with every package).
- Downloads are split into Single adult and Family in the README, the install guide and the
  release notes.

## 1.0.1

**Install this release by hand once.** 1.0.1 is signed with a new release key, so a device on
1.0.0 won't take it as an automatic update. After this, updates are automatic again. On Android,
if the phone won't install it over 1.0.0, uninstall 1.0.0 first.

### Windows
- Release-ready without a kernel driver: `Thurea.ps1` is the only enforcer, and `thurea install` /
  `apply` now go through it instead of applying their own, conflicting rules.
- Anti-cheat (Vanguard, Easy Anti-Cheat, BattlEye, FACEIT, ESEA, GameGuard, XIGNCODE) is never
  closed. Screen-time limits can still close the game itself.
- PCs enrolled in Intune or a work account keep their real enrollment; Thurea no longer writes its
  managed marker there.
- Authenticode signing of `thurea.exe`, `ThureaTray.exe` and `Thurea.ps1` in the release build
  (`THUREA_SIGN_CMD`), and a Windows release checklist in `docs/windows.md`.

### Family control centre
- Reopens reliably on every desktop, quick changes in a row are no longer lost, and a stalled
  connection or a UAC / polkit prompt no longer holds up the page.
- Finds a browser on every distro, with fallbacks down to printing the address.
- Redesigned for parents: an overview with a card per child, a page per child (right now, screen
  time, apps and sites, always allowed, approved, devices), devices and settings. Light and dark
  mode, works at phone width.
- Offline codes on desktop. Android gets the same limit choices and a confirmation before Lock now.

### Browser extension and video downloads
- The Thurea extension on Firefox-family browsers (Firefox, LibreWolf, Waterfox, Zen, Floorp) on
  Windows and Linux, force-installed by policy.
- Video downloads in the desktop app: `thurea download`, `thurea downloads` and a Downloads page,
  in sync with the extension's downloader. Every resolution and frame rate, or audio only.
- SponsorBlock on Shorts, embeds, m.youtube.com and music.youtube.com; more YouTube ad pruning.
- A new check that the extension is really installed in every browser profile in use, shown in
  the tray and `status.json`. Flatpak and snap browsers get their policies.

### Omarea, Thurea for Omarchy
- The Omarchy plugin becomes Omarea: bar widget, an Omarea submenu in the Omarchy menu, keys
  (SUPER + CTRL + U, SUPER + SHIFT + CTRL + U), notifications with buttons, and the current
  Omarchy theme in the family control centre. Omarchy 3 gets a Waybar module.
- New `omarea` command (`install`, `uninstall`, `doctor`, `status`, …); uninstall restores
  every file byte for byte.
- Fix: on Omarchy 3 the tray quit at start, so nothing showed Thurea.

### Tests and docs
- Bend (HVM) property tests for bedtime windows and the blocklist audit (`bend/test.sh`).
- The README is now a short tl;dr; the details moved into `docs/`.
