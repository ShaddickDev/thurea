# Thurea browser extension

Ad and tracker blocker, YouTube ad blocking and SponsorBlock, pop-under / redirect / click-hijack
protection, cookie banners, video downloads, and (on Thurea computers) the adult-site block and
the family's rules for a child's account.

## How it gets installed

Nobody installs it by hand on a Thurea computer: Thurea's browser policies force-install it and
keep it updated from Thurea's own update server on `127.0.0.1:8137`.

| Browsers | Build | Policy |
|---|---|---|
| Chrome, Edge, Brave, Vivaldi, Chromium, Helium, Thorium, Yandex | `thurea.crx` (this folder) | `ExtensionInstallForcelist` / `ExtensionSettings` |
| Firefox, LibreWolf, Waterfox, Zen, Floorp | `thurea-firefox-VERSION.xpi` (`release/firefox-ext.py`) | `ExtensionSettings` in `policies.json` |

Firefox and its release-based forks only install add-ons signed by Mozilla: `release/build.sh`
signs the Firefox build as an unlisted add-on when `AMO_JWT_ISSUER` and `AMO_JWT_SECRET` are set.
Thurea's status checks that the extension really is in every browser profile in use
(`extensionInstalled`), and says which profiles lack it.

## What's where

* **The toolbar button (popup)** is for the page you're on: block ads on this site or pause it,
  what was blocked here, hide an element, copy the address, download its video, and the volume of
  every tab that plays sound. With Thurea on the computer it also shows Thurea's status, the verse
  of the day, and the tray's actions (set up a phone, family, re-apply).
* **Settings** (`settings.html`, the extension's options page) has everything that applies
  everywhere: protection, the sites you've made exceptions for, privacy and Panic, YouTube and
  Twitch, accounts, userscripts, the family's rules, appearance, shortcuts, and About (version and
  the last background error).
* **One look everywhere**: every page loads `ui/theme.css` and `ui/theme.js`. The theme is Thurea's
  Settings → Appearance when Thurea is on the computer (changing it in the extension changes it
  there too), else the extension's own; System is the default either way. The design tokens in
  `ui/theme.css` come from `design/generate.py`.
* **A child's account**: a site the family's rules block opens `family-block.html`, which names it
  and has **Ask a parent**. The request goes through Thurea's helper and reaches the parents the
  same way a child's phone asks (`family-rules.js` builds the rules, `family.js` applies them).
  Pausing Thurea on a site never lets a blocked site through.

## Helpers on the computer (native messaging)

* `com.thurea.family` → `thurea family-host`: the family's rules for this account, asking a parent
  for a site (`{"type":"ask","site":…}`, a child's account only), Thurea's status and settings
  (including the theme), and opening Thurea's windows.
* `com.thurea.ytdlp` → `thurea video-host`: video downloads. What a video offers (every
  resolution), downloads in the background, progress, cancel. The same list as Thurea's
  Downloads page and `thurea downloads`.

## Developing

Tests: `node --test extension/tests/*.test.js`.

Load this folder unpacked in Chromium (`chrome://extensions` → Developer mode → Load unpacked),
or build the Firefox version with `release/firefox-ext.py extension /tmp/thurea-ff 0.0.1` and load
`/tmp/thurea-ff/manifest.json` from `about:debugging`. After changing the service worker or a file
it imports, run `./bump-sw.sh` (Chromium caches unpacked service workers by file name).

To add an ad domain, add an entry to `rules.json` with a unique `id`:
```json
{"id": 999, "priority": 1, "action": {"type": "block"},
 "condition": {"requestDomains": ["newadnetwork.com"]}}
```
