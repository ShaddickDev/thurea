# What Thurea does on each platform

One project, one version, one release, on every platform:

| Platform | What it does | Installs from |
|---|---|---|
| **Windows** | Family DNS (Cloudflare for Families) on every network, other DNS servers and public DNS-over-HTTPS blocked in the firewall, every Chromium browser locked (Thurea extension force-installed, SafeSearch, no incognito/guest), Firefox policies, Tor/Mullvad/Opera blocked, can't be uninstalled (tasks restore each other, no Uninstall in Settings), tray app (status, verse of the day, phone setup by QR) | `thurea-windows.zip` → `Thurea\Install Thurea.cmd`, or the Thurea Windows 11 ISO (`windows/`) |
| **Linux** (Arch / Omarchy, Debian / Ubuntu, Fedora) | The same, plus a hosts block of 64,000+ domains, nftables DNS lockdown, and a package that can't be removed (pacman hook / apt `Protected` / dnf protected packages). **Omarchy first:** [Omurea](omurea.md), Thurea made for Omarchy, fits itself in: bar widget, notifications, Omarchy menu, keybindings, the theme's colours (status, verse of the day, family, phone setup by QR); other desktops get `thurea-tray` | `thurea-linux.pkg.tar.zst` · `thurea-linux.deb` · `thurea-linux.rpm` |
| **Android** | A new phone: device owner, family DNS, locked apps, YouTube ad blocker. A phone already in use: camera install, helper blocks porn searches with the same word lists; Android will not grant the owner lock without finishing setup again | `thurea-android.apk` |
| **Browser extension** | Ads, trackers, pop-unders, cookie banners, YouTube ads and SponsorBlock, video downloads at every resolution (through Thurea's downloader, shared with its Downloads page); adult sites blocked when the `pornBlock` policy is set (the desktop platforms set it). Force-installed in every Chromium browser (Chrome, Edge, Brave, Vivaldi…) and every Firefox-family one (Firefox, LibreWolf, Waterfox, Zen, Floorp), snap and Flatpak copies included | inside every desktop package; `thurea-extension.crx`, `thurea-extension-firefox.xpi` |

## The same features everywhere

Everything the browser extension does is the same on Windows and every Linux (Omurea included),
because it is one extension, force-installed by policy when Thurea is set up:

| Feature | Windows | Linux / Omurea | Android |
|---|---|---|---|
| Word-based blocking (porn searches, NSFW titles on YouTube, Reddit and X, adult addresses) | extension | extension | no (family DNS instead) |
| YouTube ad blocking and SponsorBlock | extension | extension | Thurea helper |
| Video downloads, every resolution (`com.thurea.ytdlp` → `thurea video-host`) | yes | yes | no (no browser extensions) |
| Twitch ad blocking and channel-point auto-claim | built in | built in | patched Twitch app |
| Copy URL / Download Video shortcuts | yes | yes | no |
| Accounts: sign in with your YubiKey, no passwords | extension (Thurea → 🔑 Accounts) | extension | Accounts page |

**Accounts:** Thurea keeps a list of your accounts (Google, Microsoft, GitHub, or any site by its
sign-in page) with the email only. *Sign in* opens the site's own sign-in page, fills in the email,
presses Next and picks the site's "passkey / security key" option (via "Try another way" if it asks
for a password first), so all that's left is touching or tapping your YubiKey. *Add key* opens the
site's page for adding the YubiKey as a passkey. Thurea never stores, reads or types a password or
PIN: the passkeys live on the key. In the browser it acts only in the tab it opened, only on that
site's sign-in hosts, for 5 minutes, and picks the passkey option once. On the phone, Google
accounts sign in through Android's own account screen. Phone setup does not sign accounts out.

**Firefox family:** Firefox and Zen install only add-ons signed by Mozilla. A release built without
`AMO_JWT_ISSUER` / `AMO_JWT_SECRET` ships an unsigned `thurea-extension-firefox.xpi`, which those
two refuse (LibreWolf, Waterfox, Floorp, ESR and Developer Edition take it). Set both secrets so the
release signs it.
