# Omurea: Thurea, made for Omarchy

Omurea (Omarchy + Thurea) is Thurea's app on [Omarchy](https://omarchy.org). It isn't a separate
program bolted onto the desktop: it fits into the places Omarchy already has, looks like the rest
of Omarchy, and follows every theme switch. Thurea's protection itself doesn't depend on Omurea,
so taking Omurea out never weakens anything.

Omurea was called **Omarea** until Thurea 1.1.6. Updating renames everything it put on your
desktop (the bar widget keeps its place, the menu entry, key and launcher are rewritten, and your
choices such as notifications off or Omurea taken out are kept), and the old `omarea` command
still works as another name for `omurea`.

Installing Thurea's package (`sudo pacman -U thurea-linux.pkg.tar.zst`) fits Omurea into the
desktop of every Omarchy user on the computer, with nothing to set up. Users added later, and a
reinstalled Omarchy, get it on Thurea's next check (every 5 minutes).

## Where it shows up

| | Omarchy 4 (omarchy-shell) | Omarchy 3 (Waybar, Walker, mako) |
|---|---|---|
| **The app** | **Omurea**, one window for everything: Home (protection, the verse of the day), Family (setting up the household and the family, requests, each child, devices), Phones (scan with the camera; a phone you already use keeps its apps and accounts), Downloads and Settings. It is `thurea control-center`, in the theme's colours | The same |
| **Bar** | The Omurea widget, first on the right: Thurea's shield, with a dot in the theme's accent colour while a family request waits. Click for a quick look (the panel), with buttons into the app | An Omurea module first in Waybar's right side; click opens the app |
| **Menu** | One **Omurea** entry in the Omarchy menu (SUPER + SPACE) that opens the app. Searchable: try "parental", "screen time" or "phone" | — (the launcher entry below) |
| **Launcher** | One entry, **Omurea**, in the app launcher (it takes the place of Thurea's own entry, so there is never two) | The same in Walker |
| **Keys** | **SUPER + CTRL + U** opens Omurea, listed with its name in SUPER + K | The same |
| **Notifications** | Omarchy's own, with buttons: a child asks for an app or a site (*Open Family*), protection stopped for more than a moment (*Re-apply now*) and is back, a child has 10 minutes of screen time left | The same through mako, without buttons |
| **Theme** | With Settings → Theme on **System** (the default), colours, fonts, spacing and motion are the shell's (`qs.Commons`), so the widget changes with the theme. Light, Dark, Black or Material You Expressive (picked in the panel's settings, the Thurea window or `thurea prefs set theme`) colour the panel with Thurea's own palettes instead; the bar icon keeps the bar's colours. The family centre (`thurea control-center`) reads the current theme's `colors.toml` and recolours itself within seconds of a theme switch, with secondary text and button labels kept readable (4.5:1 and 3:1 contrast) on every theme | The same for the family centre; the Waybar module uses Waybar's theme colours |

Family notifications go only to parents (the computer's user holds a parent key of the family),
and an old request isn't announced again after a restart.

## Commands

```sh
omurea                  # open Omurea, the app (the one window)
omurea family           # … on Family
omurea downloads        # … on video downloads
omurea phone            # … on Phones: scan with the camera. Apps and accounts stay
omurea keep-phone       # … on Phones: the same setup. Nothing is erased
omurea settings         # … on Settings
omurea toggle           # the bar panel, a quick look (Omarchy 4)
omurea reapply          # re-apply Thurea's protection now
omurea status           # one line; --json for Thurea's report; --waybar for Waybar
omurea notifications on | off | toggle
omurea doctor           # checks every piece and says how to fix what's missing
omurea install          # fit Omurea in again (after taking it out of the bar, for example)
omurea uninstall        # take Omurea out of this desktop
```

On Omarchy 4 the panel also answers the shell's IPC:
`omarchy-shell thurea.omurea toggle | open | close | setupPhone | keepPhone | settings | family |
downloads | reapply | refresh | status`.

## What it changes in your files

Omurea follows Omarchy's conventions for third-party additions and keeps out of Omarchy's own
files (everything under `$OMARCHY_PATH` stays untouched, so Omarchy's updates never conflict):

| File | What | Omarchy |
|---|---|---|
| `~/.config/omarchy/plugins/thurea.omurea` | a link to the plugin Thurea's package keeps up to date (`/usr/share/thurea/omarchy-plugin`) | 4 |
| `~/.config/omarchy/shell.json` | Omurea's place in the bar, through the running shell's own `enablePlugin` when it's running | 4 |
| `~/.config/omarchy/extensions/omarchy-menu.jsonc` | the Omurea entry | 4 |
| `~/.config/hypr/bindings.lua` (4) or `bindings.conf` (3) | the keybinding | both |
| `~/.local/share/applications/thurea.desktop` | the launcher entry, named Omurea (removed by `omurea uninstall`) | both |
| `~/.config/waybar/config.jsonc`, `style.css` | the Omurea module and its style | 3 |
| `~/.config/thurea/` | Omurea's own marks (installed, placed in the bar once, uninstalled) and `omurea.conf` | both |

Every addition to a file of yours sits between `Omurea (Thurea) begin` and `Omurea (Thurea) end`
lines, and `omurea uninstall` takes out exactly those lines: the file is left byte for byte as it
was (the tests check this). If you already use SUPER + CTRL + U, Omurea leaves your binding alone,
skips its own and says so.

Taking Omurea out of the bar (Setup › Plugins, or the bar's own settings) is respected: Thurea's
updates won't put it back; `omurea install` will. `omurea uninstall` takes all of Omurea out, and
that is respected too until you run `omurea install`.

## Updates

Omurea ships in Thurea's package, so it updates with Thurea: `thurea-update.timer` checks GitHub
every 15 minutes on the clock (a check that came due while the laptop slept runs when it wakes),
and at once when another device in the household already runs a newer Thurea. `omurea update`, or
Settings → Check now in the bar panel, checks straight away and shows the result. After
an update the package runs `omurea install --auto` for each Omarchy user, which tells the running
shell to reload its plugins, so the bar shows the new Omurea straight away, without logging out.
`omurea doctor` shows whether updates are on and whether a newer Thurea is out.

## Coming from the Thurea bar plugin

The bar plugin was called `thurea.omarchy` before. The first `omurea install` (which Thurea's
update runs by itself) moves its place in the bar over to `thurea.omurea`, settings included, and
removes the old link, so nothing jumps around.

## Without Thurea's package

`omarchy plugin add https://github.com/ShaddickDev/thurea.git --enable` installs the widget alone
from Omarchy's plugin manager (the repository's root `manifest.json` points at the plugin). Until
Thurea itself is installed, it says how to install it.

## For developers

* The plugin: `linux/omarchy-plugin/omurea/` (`Panel.qml` the bar widget and panel,
  `Service.qml` the notification clock, `ThureaMark.qml` the logo). It holds no logic of its own:
  every answer comes from the `thurea` command.
* Everything else: `linux/files/omurea` (bash; one file for both Omarchy versions), started for
  every user by `linux/files/thurea-omarchy`.
* Tests: `linux/tests/omurea-test.sh` (install, upgrade from the old plugin, uninstall, Omarchy 3,
  keys already taken, the notifications, doctor) and `cargo test -p thurea-agent` (the theme
  reader). On an Omarchy machine, `omarchy plugin validate linux/omarchy-plugin/omurea` and
  `qs log -p "$OMARCHY_PATH/shell" --tail 100` after `omurea install`.
