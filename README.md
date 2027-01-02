<p align="center">
  <img src="extension/icons/thurea.svg" alt="Thurea's shield" width="112" height="112">
</p>

<h1 align="center">Thurea</h1>

<p align="center">
  <b>A shield over every device in the house.</b><br>
  Ads, trackers and adult sites blocked on Windows, Linux and Android, kept in step across the
  household, and hard to switch off.
</p>

<p align="center">
  <a href="https://github.com/ShaddickDev/thurea/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/ShaddickDev/thurea?style=for-the-badge&color=4F86E0&label=release"></a>
  <img alt="Windows, Linux, Android" src="https://img.shields.io/badge/Windows%20%C2%B7%20Linux%20%C2%B7%20Android-one%20release-A9D8FF?style=for-the-badge">
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-2f3440?style=for-the-badge"></a>
</p>

<p align="center">
  <a href="#install"><b>Install</b></a> ·
  <a href="#what-it-does"><b>What it does</b></a> ·
  <a href="#always-up-to-date"><b>Updates</b></a> ·
  <a href="docs/install.md"><b>Full guide</b></a> ·
  <a href="docs/platforms.md"><b>Platforms</b></a>
</p>

| Omurea on Omarchy (Tokyo Night) | Thurea on Windows |
|---|---|
| ![The Omurea window on Omarchy: protection status, the verse of the day and everything in Thurea](docs/images/omurea-window.png) | ![The Thurea window on Windows: requests waiting, children's screen time and the household](docs/images/windows-window.png) |

<p align="center"><sub>The real Thurea window, rendered from <code>thurea control-center</code> with a sample family.</sub></p>

> *Thurea* comes from the Ancient Greek *thureos* (θυρεός), the large door-shaped shield that
> covered the whole body. It's the word behind "the shield of faith" in Ephesians 6:16.

## What it does

<table>
<tr>
<td width="50%" valign="top">

### 🛡️ Blocks what shouldn't get in
Family DNS on Linux and Android, with other DNS and DNS-over-HTTPS shut off, and 64,000+ blocked
domains on Linux. Porn searches are read in context, not word by word, and lock the browser for a
while.

</td>
<td width="50%" valign="top">

### 🧩 One extension in every browser
Force-installed in every Chrome-family and Firefox-family browser: ads, trackers, cookie banners,
YouTube ads and SponsorBlock, video downloads at any resolution. SafeSearch on, no incognito.

</td>
</tr>
<tr>
<td valign="top">

### 👨‍👩‍👧 Parents decide, children ask
Approvals, screen time, bedtime and *Lock now*, from a phone or the Family window. One household
mesh keeps every device on the same rules within a minute.

</td>
<td valign="top">

### 📱 Phones in one scan
A phone scans one QR code on its Welcome screen. Thurea is in charge before the home screen.
A phone that is already set up is factory reset first. Twitch and YouTube are patched ad-free on the phone itself.

</td>
</tr>
<tr>
<td valign="top">

### 🤝 A buddy, if you want one
Opt-in accountability without surveillance: someone you trust hears when your browser locks or
protection stops, never what you looked at. Free, end-to-end encrypted, nothing to host.
[How it works](docs/buddy.md).

</td>
<td valign="top">

### 🛡️ Private by design
No account, no company server, no tracking. Everything is worked out on your own devices; what
they tell each other is encrypted. Open source (MIT), so anyone can check.

</td>
</tr>
<tr>
<td valign="top">

### 🔑 Sign in with your YubiKey
An account list with emails only, never passwords. *Sign in* picks the site's passkey option, and
you touch the key.

</td>
<td valign="top">

### 🎨 Yours to look at
One app on every desktop (Omurea on Omarchy). Themes: System (the default: your desktop's or phone's own), Light,
Dark, true Black and Material You Expressive. A verse of the day (NIV) on the home screen.

</td>
</tr>
</table>

## Always up to date

**Publish a release, and every device has it in about 15 minutes.** No app store, no clicking.

* Every Thurea checks GitHub every 15 minutes: Windows, Linux, Omurea, Android and the browser
  extension.
* **One updated device updates the rest.** Devices say which version they run in their household
  heartbeat. As soon as one has the new release, the others check at once.
* Only releases signed with Thurea's key are installed, and only files that match the signed
  checksum. Settings → Updates shows the last check on every app, with **Check now**.

## Install

Get the files from the [latest release](https://github.com/ShaddickDev/thurea/releases/latest).
Thurea can't be removed once installed: that's the point. Every install uses the same files; a
family is something you add afterwards.

<details open>
<summary><b>🐧 Linux: Arch / Omarchy, Debian / Ubuntu, Fedora</b></summary>

```sh
# Arch / Omarchy
curl -LO https://github.com/ShaddickDev/thurea/releases/latest/download/thurea-linux.pkg.tar.zst
sudo pacman -U thurea-linux.pkg.tar.zst
omurea doctor      # on Omarchy: check that Omurea is fitted in

# Debian / Ubuntu
curl -LO https://github.com/ShaddickDev/thurea/releases/latest/download/thurea-linux.deb
sudo apt install ./thurea-linux.deb

# Fedora
sudo dnf install https://github.com/ShaddickDev/thurea/releases/latest/download/thurea-linux.rpm
```

</details>

<details>
<summary><b>🪟 Windows 10 / 11</b></summary>

Double-click `thurea-windows.msix` → *Install* → *Launch*. (Or extract `thurea-windows.zip` and
right-click `Thurea\Install Thurea.cmd` → *Run as administrator*.)

</details>

<details>
<summary><b>🤖 Android</b></summary>

On a computer with Thurea, open Thurea (Omurea on Omarchy) → **Phones**.
A phone that is already set up is factory reset first. That erases the phone.
On the Welcome screen, tap the same spot 6 times, scan, then sign in.

</details>

<details>
<summary><b>🌐 Browser extension</b></summary>

Nothing to do. Every desktop install puts it in every Chrome-family and Firefox-family browser.

</details>

### Add a family

Parents manage their children's devices. Install as above on every device, parents' included, then:

1. Open Thurea → **Family** → *Start our household* on the first computer, and
   *We already have one* (paste the pairing code from Settings) on the rest. No terminal.
2. **Family** → *Start a family* on a parent's device.
3. Set up each child's phone in **Phones**, then mark it *A child's device*.

Every option and the full family setup: [docs/install.md](docs/install.md).

## More

| | |
|---|---|
| 📦 [Install in detail](docs/install.md) | Every platform, Omurea commands, family setup |
| 🗺️ [What each platform does](docs/platforms.md) | Windows, Linux, Android, the extension |
| 👨‍👩‍👧 [Parents and children](docs/parents-and-children.md) | Rules, screen time, children's accounts, your own relay |
| 🏠 [Family control centre](docs/family.md) | The parents' window on every device |
| 🤝 [Buddy](docs/buddy.md) | An opt-in buddy: what they hear, and what they never do |
| 🖥️ [Desktop apps](docs/desktop-apps.md) | Omurea, the Linux tray, the Windows tray |
| ⚡ [Omurea](docs/omurea.md) | Thurea made for Omarchy |
| 🪟 [Windows](docs/windows.md) | How it protects, games and anti-cheat, recovery |
| 🚀 [Releasing](docs/releasing.md) | Updates, push to release, building, repository layout |
| 🙏 [Credits](CREDITS.md) | Everything Thurea ships and its licences |

## Licence

Thurea is free and open source under the [MIT License](LICENSE). Copyright © 2026 Luke Shaddick (ShaddickDev).
Third-party parts keep their own licences: see [Credits](CREDITS.md).
