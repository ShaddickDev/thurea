# Desktop apps (Omurea on Omarchy, Linux tray, Windows tray)

Every desktop has the same Thurea app. On Linux it is one window, `thurea control-center`, with
one launcher entry (**Thurea**, or **Omurea** on Omarchy), one Omarchy menu entry and one key
(SUPER + CTRL + U on Omarchy). Its pages: **Home** (status, verse of the day, re-apply),
**Family** (household and family setup, requests, children, devices), **Phones**, **Downloads**
and **Settings**. The tray icon and the Omarchy bar widget only show status and open the window.

* **Status:** a single protection summary on the home screen. Use the gear to open Settings.
* **Verse of the day:** the New International Version (NIV, used by permission of Biblica), the same verse on every device
  (`policy/verses.json`). It can be switched off in Settings on every platform, Android included.
* **Set up a phone:** a QR code for a new or factory-reset Android phone. Tap the Welcome screen
  6 times, then scan. The phone downloads Thurea from this computer, checks its SHA-256, and makes
  Thurea the device owner. The download exists only while the code is on screen.
* **Keep my phone:** the same, for a phone that's already in use, with nothing erased. The
  computer shows the QR code for Android's *Wireless debugging → Pair device with QR code* (or
  takes a phone plugged in by USB). `thurea adopt-phone` then installs Thurea, signs the
  accounts out for the one moment Android requires, makes Thurea the device owner, and signs
  them back in (you enter passwords on the phone). Needs adb (`android-tools` on Arch).
* **Opening animation:** the Thurea logo draws itself (outline, fill, check), the same 1.4 s
  timeline on Android, Windows and Linux. It can be switched off.

| | Where | Built from |
|---|---|---|
| Omarchy | **Omurea**: shell plugin `thurea.omurea` (bar widget + notification service) on Omarchy 4, a Waybar module on Omarchy 3, menu entries and keybindings; fitted in by the package (`omurea install`), or the widget alone with `omarchy plugin add https://github.com/ShaddickDev/thurea.git` (the repository's root `manifest.json` points at the plugin). See [docs/omurea.md](omurea.md) | `linux/omarchy-plugin/omurea/` (QML) + `linux/files/omurea` + `thurea` (Rust) |
| Other Linux desktops | **Thurea** in the app launcher (the window) and `thurea-tray` (StatusNotifier icon: status; click opens the window) | `crates/thurea-agent/src/control.*` + `crates/thurea-tray/` (Rust) |
| Windows | `ThureaTray.exe`, compiled on the PC by Windows' own C# compiler | `windows/thurea/tray/` |
| Android | the app itself | `android/` |
