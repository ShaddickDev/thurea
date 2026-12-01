#!/bin/bash
# shellcheck disable=SC2034  # the checks are strings, run by eval
# Tests for Omurea (linux/files/omurea): install, uninstall and the notifications, against
# throwaway home folders shaped like Omarchy 4 (omarchy-shell) and Omarchy 3 (Waybar), with
# stand-ins for thurea, omarchy-shell and the notification senders. Needs bash, jq and node.
#
#   linux/tests/omurea-test.sh
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
OMUREA=$HERE/../files/omurea
PLUGIN=$HERE/../omarchy-plugin/omurea
ROOT=$HERE/../..
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
PASS=0 FAIL=0
pass() { PASS=$((PASS + 1)); }
fail() { FAIL=$((FAIL + 1)); printf '  ✗ %s\n' "$*"; }
check() { if eval "$2"; then pass; else fail "$1"; fi; }

# ── Stand-ins ──
BIN=$T/bin; mkdir -p "$BIN"
cat > "$BIN/thurea" <<'EOF'
#!/bin/bash
case $1 in
  desktop-status) cat "$FAKE/status.json" ;;
  family) cat "$FAKE/family.json" 2>/dev/null || echo '{}' ;;
  control-center) echo "control-center $*" >> "$FAKE/calls" ;;
  *) exit 1 ;;
esac
EOF
cat > "$BIN/omarchy-shell" <<'EOF'
#!/bin/bash
[ "$1" = -q ] && shift
echo "$*" >> "$FAKE/shell-calls"
echo "${OMARCHY_PATH:-unset}" >> "$FAKE/shell-env"
[ -e "$FAKE/shell-up" ] || exit 1
case "$1 $2" in
  "shell ping") echo ok ;;
  "shell enablePlugin") echo ok ;;
  "thurea.omurea "*) [ -e "$FAKE/widget-up" ] && echo ok || { echo "No target named thurea.omurea" >&2; exit 1; } ;;
  *) echo ok ;;
esac
EOF
cat > "$BIN/omarchy-notification-send" <<'EOF'
#!/bin/bash
printf '%s\n' "$*" >> "$FAKE/notes"
EOF
printf '#!/bin/bash\nexit 0\n' > "$BIN/hyprctl"
chmod +x "$BIN"/*
NODE_DIR=$(dirname "$(command -v node || echo /usr/bin/node)")
export PATH="$BIN:$NODE_DIR:/usr/bin:/bin"
export OMUREA_PLUGIN_SRC=$PLUGIN

newhome() {   # newhome NAME: a fresh HOME and FAKE
  export HOME=$T/$1 FAKE=$T/$1-fake XDG_CONFIG_HOME="" XDG_STATE_HOME="" XDG_RUNTIME_DIR=$T/$1-run
  unset XDG_CONFIG_HOME XDG_STATE_HOME
  mkdir -p "$HOME" "$FAKE" "$XDG_RUNTIME_DIR"
  echo '{"state":"ok","line":"This computer is protected","version":"1.0.0"}' > "$FAKE/status.json"
}
om() { bash "$OMUREA" "$@"; }

# Omarchy's own menu parser (shell/plugins/menu/MenuModel.js stripJsonc), then JSON.parse.
menu_keys() {
  node -e '
    const raw = require("fs").readFileSync(process.argv[1], "utf8");
    const s = raw.replace(/^\s*\/\/[^\n]*(\n|$)/gm, "").replace(/,(\s*[}\]])/g, "$1");
    console.log(Object.keys(JSON.parse(s)).join(" "));' "$1"
}
# Waybar reads JSONC: whole-line // comments and trailing commas.
jsonc_ok() {
  node -e '
    const raw = require("fs").readFileSync(process.argv[1], "utf8");
    JSON.parse(raw.replace(/^\s*\/\/[^\n]*(\n|$)/gm, "").replace(/,(\s*[}\]])/g, "$1"));' "$1" 2>/dev/null
}

echo "== plugin manifest (the checks omarchy plugin validate makes)"
for dir in "$PLUGIN" "$ROOT"; do
  out=$(python3 -I - "$dir" <<'PY'
import json, os, re, sys
d = sys.argv[1]; m = json.load(open(os.path.join(d, "manifest.json")))
err = []
if m.get("schemaVersion") != 1: err.append("schemaVersion")
for f in ("id", "name", "version", "kinds", "entryPoints"):
    if f not in m: err.append("missing " + f)
i = m.get("id", "")
if not re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]*$", i) or ".." in i or i.startswith("omarchy."): err.append("id " + i)
for k, ep in {"bar": "bar", "bar-widget": "barWidget", "menu": "menu", "overlay": "overlay", "panel": "panel", "service": "service"}.items():
    if k in m.get("kinds", []) and ep not in m.get("entryPoints", {}): err.append("kind %s needs %s" % (k, ep))
for ep in m.get("entryPoints", {}).values():
    if ep.startswith("/") or ".." in ep or not os.path.isfile(os.path.join(d, ep)): err.append("entry point " + ep)
if m.get("barWidget", {}).get("defaultSection", "right") not in ("left", "centerBegin", "center", "centerEnd", "tray", "right"): err.append("section")
for root, dirs, files in os.walk(d):
    dirs[:] = [x for x in dirs if x not in (".git", "target", "node_modules")]
    for x in dirs + files:
        if os.path.islink(os.path.join(root, x)): err.append("symlink " + os.path.join(root, x))
print("; ".join(err))
PY
)
  check "manifest in $dir: $out" '[ -z "$out" ]'
done
check "plugin and root manifest agree on the id" '[ "$(jq -r .id "$PLUGIN/manifest.json")" = "$(jq -r .id "$ROOT/manifest.json")" ]'
check "plugin id is thurea.omurea" '[ "$(jq -r .id "$PLUGIN/manifest.json")" = thurea.omurea ]'
check "Panel.qml answers on the thurea.omurea IPC target" 'grep -q "ipcTarget: \"thurea.omurea\"" "$PLUGIN/Panel.qml"'
check "en.json is valid JSON" 'jq -e . "$PLUGIN/i18n/en.json" >/dev/null'

echo "== which Omarchy"
newhome detect
check "not Omarchy: 0" '[ "$(OMARCHY_PATH= bash -c ". /dev/null; HOME=$HOME bash $OMUREA install" | grep -c "This isn" )" = 1 ]'
mkdir -p "$HOME/.config/omarchy" "$HOME/.local/share/omarchy"
check "Omarchy 3: no shell" 'OMARCHY_PATH=$HOME/.local/share/omarchy om install | grep -q "for Omarchy 3"'
mkdir -p "$HOME/.local/share/omarchy/shell"; : > "$HOME/.local/share/omarchy/shell/shell.qml"
check "Omarchy 4: omarchy-shell" 'OMARCHY_PATH=$HOME/.local/share/omarchy om install | grep -q "for Omarchy 4"'

echo "== Omarchy 4: install"
export OMUREA_OMARCHY=4
newhome o4
C=$HOME/.config
mkdir -p "$C/omarchy/extensions" "$C/hypr"
cat > "$C/omarchy/shell.json" <<'EOF'
{
  "version": 1,
  "bar": { "layout": { "left": [{ "id": "omarchy.menu" }], "right": [{ "id": "omarchy.network" }, { "id": "omarchy.audio" }] } }
}
EOF
cat > "$C/omarchy/extensions/omarchy-menu.jsonc" <<'EOF'
{
  // Extend the Quickshell Omarchy menu with JSONC.
  // "personal": {"icon":"","label":"Personal"},
  "personal": {"icon":"x","label":"Personal"},
  "personal.notes": {"icon":"y","label":"Notes","action":"omarchy-launch-editor ~/notes"}
}
EOF
cat > "$C/hypr/bindings.lua" <<'EOF'
-- Keep only your personal keybinding overrides here.
-- o.bind("SUPER + SHIFT + R", "SSH", "xdg-terminal-exec -e ssh your-server")
o.bind("SUPER + SHIFT + R", "SSH", "xdg-terminal-exec -e ssh box")
EOF
cp -a "$C" "$T/o4-before"
om install > "$T/out" 2>&1
check "install says it's done" 'grep -q "Done." "$T/out"'
check "plugin linked to the package's copy" '[ "$(readlink "$C/omarchy/plugins/thurea.omurea")" = "$PLUGIN" ]'
check "in the bar, first on the right (shell not running: shell.json)" '[ "$(jq -r ".bar.layout.right[0].id" "$C/omarchy/shell.json")" = thurea.omurea ]'
check "the rest of the bar kept" '[ "$(jq -c "[.bar.layout.right[].id]" "$C/omarchy/shell.json")" = "[\"thurea.omurea\",\"omarchy.network\",\"omarchy.audio\"]" ]'
keys=$(menu_keys "$C/omarchy/extensions/omarchy-menu.jsonc")
check "menu still parses, user's entries kept ($keys)" '[[ " $keys " == *" personal "* && " $keys " == *" personal.notes "* ]]'
check "one Omurea entry in the menu, no submenu of shortcuts" '[[ " $keys " == *" omurea "* && " $keys " != *" omurea."* ]]'
check "the menu entry opens the app" 'grep -q "\"omurea\": {.*\"action\":\"omurea open\"" "$C/omarchy/extensions/omarchy-menu.jsonc"'
L=$HOME/.local/share/applications/thurea.desktop
check "one launcher entry, Omurea, in place of Thurea's" 'grep -qx "Name=Omurea" "$L" && grep -qx "Exec=omurea open" "$L"'
# Every menu action is a real omurea command.
bad_actions=$(node -e '
  const raw = require("fs").readFileSync(process.argv[1], "utf8");
  const m = JSON.parse(raw.replace(/^\s*\/\/[^\n]*(\n|$)/gm, "").replace(/,(\s*[}\]])/g, "$1"));
  for (const k in m) if (k.startsWith("omurea") && m[k].action) console.log(m[k].action);' "$C/omarchy/extensions/omarchy-menu.jsonc" |
  while read -r _ sub _; do grep -qE "^  ($sub|$sub\|[a-z|-]+|[a-z|-]+\|$sub)\)" "$OMUREA" || echo "$sub"; done)
check "menu actions are omurea commands (${bad_actions:-})" '[ -z "$bad_actions" ]'
check "keybindings added once" '[ "$(grep -c "o.bind(\"SUPER + CTRL + U\", \"Omurea\"" "$C/hypr/bindings.lua")" = 1 ]'
check "user's own binding kept" 'grep -q "ssh box" "$C/hypr/bindings.lua"'
cp -a "$C" "$T/o4-once"
om install >/dev/null 2>&1
check "install twice changes nothing" 'diff -r "$T/o4-once" "$C" >/dev/null'

echo "== Omarchy 4: with the shell running"
newhome o4up
C=$HOME/.config; mkdir -p "$C/omarchy"; touch "$FAKE/shell-up"
om install >/dev/null 2>&1
check "asks the running shell to put it in the bar" 'grep -q "shell enablePlugin thurea.omurea {\"section\":\"right\",\"index\":0}" "$FAKE/shell-calls"'
check "a new Omurea: the running shell reloads its plugins" 'grep -qx "shell reloadPlugins" "$FAKE/shell-calls"'
: > "$FAKE/shell-calls"; om install --auto >/dev/null 2>&1
check "same version again: only a rescan, no reload" '! grep -qx "shell reloadPlugins" "$FAKE/shell-calls" && grep -qx "shell rescanPlugins" "$FAKE/shell-calls"'
echo 1.0.0 > "$C/thurea/.omurea-installed"; : > "$FAKE/shell-calls"; om install --auto >/dev/null 2>&1
check "after an update (--auto, as the package runs it): reload" 'grep -qx "shell reloadPlugins" "$FAKE/shell-calls"'
mkdir -p "$HOME/.local/share/omarchy"; : > "$FAKE/shell-env"; echo 1.0.0 > "$C/thurea/.omurea-installed"
(unset OMARCHY_PATH; om install --auto >/dev/null 2>&1)
check "run from the package (no OMARCHY_PATH): omarchy-shell still gets one" '! grep -qx unset "$FAKE/shell-env" && grep -qx "$HOME/.local/share/omarchy" "$FAKE/shell-env"'
check "no widget yet: the bar panel falls back to the app" 'om toggle && grep -q "^control-center control-center$" "$FAKE/calls"'
check "omurea opens the app" ': > "$FAKE/calls"; om && grep -q "^control-center control-center$" "$FAKE/calls"'
touch "$FAKE/widget-up"
check "open goes to the widget" 'om toggle && grep -q "thurea.omurea toggle" "$FAKE/shell-calls"'
check "phone opens the app on Phones (new phone)" 'om phone && grep -q -- "--page newphone" "$FAKE/calls"'
check "keep-phone opens the app on Phones" 'om keep-phone && grep -q -- "--page phone$" "$FAKE/calls"'
check "family opens the app on Family" 'om family && grep -q -- "--page family" "$FAKE/calls"'
check "downloads opens its page" 'om downloads && grep -q "control-center --page downloads" "$FAKE/calls"'

echo "== Omarchy 4: from the old Thurea bar plugin"
newhome o4old
C=$HOME/.config; mkdir -p "$C/omarchy/plugins"
ln -s /usr/share/thurea/omarchy-plugin "$C/omarchy/plugins/thurea.omarchy"
cat > "$C/omarchy/shell.json" <<'EOF'
{"version":1,"bar":{"layout":{"right":[{"id":"omarchy.network"},{"id":"omarchy.audio"},{"id":"thurea.omarchy","x":1}]}}}
EOF
om install --auto >/dev/null 2>&1
check "old plugin link gone" '[ ! -e "$C/omarchy/plugins/thurea.omarchy" ] && [ ! -L "$C/omarchy/plugins/thurea.omarchy" ]'
check "Omurea takes the old widget's place" '[ "$(jq -c ".bar.layout.right[2]" "$C/omarchy/shell.json")" = "{\"id\":\"thurea.omurea\",\"x\":1}" ]'
check "and isn't added twice" '[ "$(jq "[.. | objects | select(.id? == \"thurea.omurea\")] | length" "$C/omarchy/shell.json")" = 1 ]'

echo "== Omarchy 4: added with omarchy plugin add (a git checkout)"
newhome o4git
C=$HOME/.config; mkdir -p "$C/omarchy/plugins/thurea.omurea/.git"
printf '[remote "origin"]\n\turl = https://github.com/ShaddickDev/thurea.git\n' > "$C/omarchy/plugins/thurea.omurea/.git/config"
om install --auto >/dev/null 2>&1
check "Thurea's checkout swapped for the package's self-updating copy" '[ "$(readlink "$C/omarchy/plugins/thurea.omurea")" = "$PLUGIN" ]'
check "and kept outside Omarchy's plugins folder" '[ -f "$HOME/.local/state/omurea/git-checkout/.git/config" ]'
newhome o4own
C=$HOME/.config; mkdir -p "$C/omarchy/plugins/thurea.omurea/.git"
printf '[remote "origin"]\n\turl = https://example.org/me/fork.git\n' > "$C/omarchy/plugins/thurea.omurea/.git/config"
om install --auto >/dev/null 2>&1
check "someone else's checkout is left alone" '[ -d "$C/omarchy/plugins/thurea.omurea" ] && [ ! -L "$C/omarchy/plugins/thurea.omurea" ]'

newhome o4gone
C=$HOME/.config; mkdir -p "$C/omarchy" "$C/thurea"; touch "$C/thurea/.omarchy-bar"
echo '{"version":1,"bar":{"layout":{"right":[{"id":"omarchy.network"}]}}}' > "$C/omarchy/shell.json"
om install --auto >/dev/null 2>&1
check "took the old plugin out of the bar: Omurea stays out too" '[ "$(jq -c "[.bar.layout.right[].id]" "$C/omarchy/shell.json")" = "[\"omarchy.network\"]" ]'

echo "== Omarchy 4: keys already taken"
newhome o4keys
C=$HOME/.config; mkdir -p "$C/omarchy" "$C/hypr"
echo 'o.bind("SUPER + CTRL + U", "Mine", "my-thing")' > "$C/hypr/bindings.lua"
om install > "$T/out" 2>&1
check "says the keys are yours" 'grep -q "already yours" "$T/out"'
check "leaves your binding alone" '[ "$(cat "$C/hypr/bindings.lua")" = "o.bind(\"SUPER + CTRL + U\", \"Mine\", \"my-thing\")" ]'

echo "== Omarchy 4: uninstall"
export HOME=$T/o4 FAKE=$T/o4-fake
C=$HOME/.config
om uninstall > "$T/out" 2>&1
check "says protection is unchanged" 'grep -q "protection is unchanged" "$T/out"'
check "menu back to exactly what it was" 'cmp -s "$T/o4-before/omarchy/extensions/omarchy-menu.jsonc" "$C/omarchy/extensions/omarchy-menu.jsonc"'
check "bindings back to exactly what they were" 'cmp -s "$T/o4-before/hypr/bindings.lua" "$C/hypr/bindings.lua"'
check "out of the bar" '[ "$(jq -c "[.bar.layout.right[].id]" "$C/omarchy/shell.json")" = "[\"omarchy.network\",\"omarchy.audio\"]" ]'
check "plugin link gone" '[ ! -e "$C/omarchy/plugins/thurea.omurea" ]'
check "launcher entry gone (the system's Thurea shows again)" '[ ! -e "$HOME/.local/share/applications/thurea.desktop" ]'
om install --auto >/dev/null 2>&1
check "Thurea's updates respect it (install --auto does nothing)" '[ ! -e "$C/omarchy/plugins/thurea.omurea" ]'
om install >/dev/null 2>&1
check "omurea install brings it back" '[ -L "$C/omarchy/plugins/thurea.omurea" ] && [ "$(jq -r ".bar.layout.right[0].id" "$C/omarchy/shell.json")" = thurea.omurea ]'

echo "== Omarchy 3: Waybar"
export OMUREA_OMARCHY=3
newhome o3
C=$HOME/.config; mkdir -p "$C/omarchy" "$C/waybar" "$C/hypr"
cat > "$C/waybar/config.jsonc" <<'EOF'
{
  "reload_style_on_change": true,
  "layer": "top",
  "modules-left": ["custom/omarchy", "hyprland/workspaces"],
  "modules-right": [
    "group/tray-expander",
    "bluetooth",
    "battery"
  ],
  "battery": {
    "format": "{capacity}% {icon}"
  }
}
EOF
printf '@import "../omarchy/current/theme/waybar.css";\n\n* {\n  font-size: 12px;\n}\n' > "$C/waybar/style.css"
printf '# Application bindings\nbindd = SUPER, RETURN, Terminal, exec, uwsm-app -- xdg-terminal-exec\n' > "$C/hypr/bindings.conf"
cp -a "$C" "$T/o3-before"
om install > "$T/out" 2>&1
check "Waybar module added" 'grep -q "Waybar module" "$T/out"'
check "config still parses" 'jsonc_ok "$C/waybar/config.jsonc"'
check "first in modules-right" '[ "$(node -e "const r=require(\"fs\").readFileSync(process.argv[1],\"utf8\");const j=JSON.parse(r.replace(/^\s*\/\/[^\n]*(\n|\$)/gm,\"\").replace(/,(\s*[}\]])/g,\"\$1\"));console.log(j[\"modules-right\"][0], j[\"custom/omurea\"].exec)" "$C/waybar/config.jsonc")" = "custom/omurea omurea status --waybar" ]'
check "style for the module" 'grep -q "#custom-omurea.attention" "$C/waybar/style.css"'
check "Hyprland binding (bindd)" 'grep -q "^bindd = SUPER CTRL, U, Omurea, exec, omurea open" "$C/hypr/bindings.conf"'
check "no Omarchy 4 menu file on Omarchy 3" '[ ! -e "$C/omarchy/extensions/omarchy-menu.jsonc" ]'
cp -a "$C" "$T/o3-once"; om install >/dev/null 2>&1
check "install twice changes nothing" 'diff -r "$T/o3-once" "$C" >/dev/null'
# One-line modules-right too.
sed -i -e ':a;N;$!ba;s/"modules-right": \[\n *"group\/tray-expander",\n *"bluetooth",\n *"battery"\n *\]/"modules-right": ["bluetooth", "battery"]/' "$T/o3-before/waybar/config.jsonc"
om uninstall >/dev/null 2>&1
check "uninstall: Waybar config back to what it was" 'cmp -s "$T/o3-once/../o3-before/waybar/style.css" "$C/waybar/style.css"'
check "uninstall: bindings back to what they were" 'cmp -s "$T/o3-before/hypr/bindings.conf" "$C/hypr/bindings.conf"'
check "uninstall: no custom/omurea left" '! grep -q omurea "$C/waybar/config.jsonc" && jsonc_ok "$C/waybar/config.jsonc"'
cp "$T/o3-before/waybar/config.jsonc" "$C/waybar/config.jsonc"; rm -f "$C/thurea/.omurea-off"
om install >/dev/null 2>&1
check "one-line modules-right: added and parses" 'grep -q "\"modules-right\": \[\"custom/omurea\", \"bluetooth\"" "$C/waybar/config.jsonc" && jsonc_ok "$C/waybar/config.jsonc"'
om uninstall >/dev/null 2>&1
check "one-line modules-right: removed exactly" 'cmp -s "$T/o3-before/waybar/config.jsonc" "$C/waybar/config.jsonc"'

echo "== Waybar status"
newhome bar
w=$(om status --waybar)
check "Waybar JSON: protected" '[ "$(jq -r ".class[0] + \" \" + .alt" <<<"$w")" = "protected ok" ]'
echo '{"state":"degraded","line":"Not fully protected"}' > "$FAKE/status.json"
echo '{"parent":true,"inbox":[{"id":"a","child":"Mia","label":"Instagram"}]}' > "$FAKE/family.json"
w=$(om status --waybar)
check "Waybar JSON: attention, waiting" '[ "$(jq -c .class <<<"$w")" = "[\"attention\",\"waiting\"]" ] && jq -r .tooltip <<<"$w" | grep -q "1 family request waiting"'

echo "== notifications"
newhome notes
notes() { cat "$FAKE/notes" 2>/dev/null | wc -l; }
echo '{"parent":true,"day":"2026-11-26","inbox":[{"id":"old","child":"Sam","label":"TikTok"}],"children":{}}' > "$FAKE/family.json"
om check
check "first look: nothing old is announced" '[ "$(notes)" = 0 ]'
echo '{"parent":true,"day":"2026-11-26","inbox":[{"id":"old","child":"Sam","label":"TikTok"},{"id":"n1","child":"Mia","label":"Instagram"}],"children":{}}' > "$FAKE/family.json"
om check
check "a new request: one notification" '[ "$(notes)" = 1 ] && grep -q "Mia is asking For Instagram" "$FAKE/notes" && grep -q -- "--action Open Family omurea family" "$FAKE/notes"'
om check
check "the same request: not again" '[ "$(notes)" = 1 ]'
echo '{"parent":true,"day":"2026-11-26","inbox":[{"id":"n2","child":"Mia","label":"A"},{"id":"n3","child":"Sam","label":"B"}],"children":{}}' > "$FAKE/family.json"
om check
check "two new: one notification for both" '[ "$(notes)" = 2 ] && tail -n1 "$FAKE/notes" | grep -q "2 family requests"'
echo '{"state":"degraded","line":"Not fully protected: Thurea is putting it back"}' > "$FAKE/status.json"
om check
check "protection off for one look: no alarm yet (Thurea is putting it back)" '[ "$(notes)" = 2 ]'
om check
check "still off: one critical notification" '[ "$(notes)" = 3 ] && tail -n1 "$FAKE/notes" | grep -q -- "-u critical Protection needs attention"'
om check
check "and only one" '[ "$(notes)" = 3 ]'
echo '{"state":"ok","line":"This computer is protected"}' > "$FAKE/status.json"
om check
check "protected again: says so" '[ "$(notes)" = 4 ] && tail -n1 "$FAKE/notes" | grep -q "Protected again"'
echo '{"parent":true,"day":"2026-11-26","inbox":[],"children":{"Mia":{"today":{"used":52,"allowed":60}},"Sam":{"today":{"used":10,"allowed":60}}}}' > "$FAKE/family.json"
om check
check "8 minutes left: once" '[ "$(notes)" = 5 ] && tail -n1 "$FAKE/notes" | grep -q "Mia: 8 min left"'
om check
check "not again the same day" '[ "$(notes)" = 5 ]'
echo '{"parent":false,"inbox":[{"id":"x","child":"Mia","label":"Z"}]}' > "$FAKE/family.json"
om check
check "not a parent: no family notifications" '[ "$(notes)" = 5 ]'
om notifications off >/dev/null
echo '{"state":"unknown","line":"x"}' > "$FAKE/status.json"
check "notifications off: status says so" '! om notifications status'
om notifications on >/dev/null
check "notifications on again" 'om notifications status'

echo "== updated from Omarea (Omurea's name until 1.1.6)"
# What Omarea left in a home is what Omurea leaves, under the old names: install Omurea, then
# rename everything it put there back to Omarea's names, then let the update run.
to_omarea() {
  find "$HOME" -type f -exec sed -i 's/Omurea/Omarea/g; s/omurea/omarea/g' {} +
  local p
  find "$HOME" -depth -name '*omurea*' | while read -r p; do
    mv "$p" "$(dirname "$p")/$(basename "$p" | sed 's/omurea/omarea/g')"
  done
}
for gen in 4 3; do
  export OMUREA_OMARCHY=$gen
  newhome "mig$gen"
  C=$HOME/.config
  if [ $gen = 4 ]; then cp -a "$T/o4-before/." "$C/"; rm -rf "$C/thurea" "$C/omarchy/plugins"
  else cp -a "$T/o3-before/." "$C/"; rm -rf "$C/thurea"; fi
  om install >/dev/null 2>&1
  cp -a "$HOME" "$T/mig$gen-omurea"
  om check   # Omarea's notification state too
  to_omarea
  check "Omarchy $gen: the Omarea install looks like Omarea's" '! grep -rqi omurea "$HOME" && [ -e "$C/thurea/.omarea-installed" ] && [ -d "$HOME/.local/state/omarea" ]'
  [ $gen = 4 ] && check "Omarchy 4: Omarea in the bar" '[ "$(jq -r ".bar.layout.right[0].id" "$C/omarchy/shell.json")" = thurea.omarea ] && [ -L "$C/omarchy/plugins/thurea.omarea" ]'
  echo 0.9.0 > "$C/thurea/.omarea-installed"     # the version before the update
  om install --auto >/dev/null 2>&1
  check "Omarchy $gen: after the update, exactly what a new Omurea install leaves ($(diff -r -x state "$T/mig$gen-omurea" "$HOME" 2>&1 | head -n3))" 'diff -r -x state "$T/mig$gen-omurea" "$HOME" >/dev/null'
  # (the state folder is set aside: Omarea's, emptied by the update, now sits under Omurea's name)
  check "Omarchy $gen: nothing named Omarea left" '! grep -rqi omarea "$HOME" && [ -z "$(find "$HOME" -name "*omarea*")" ]'
done
newhome migoff
C=$HOME/.config; mkdir -p "$C/omarchy" "$C/thurea"; touch "$C/thurea/.omarea-off"
export OMUREA_OMARCHY=4
om install --auto >/dev/null 2>&1
check "took Omarea out: Omurea stays out after the update" '[ ! -e "$C/omarchy/plugins/thurea.omurea" ] && [ -e "$C/thurea/.omurea-off" ] && [ ! -e "$C/thurea/.omarea-off" ]'
newhome mignotes
mkdir -p "$HOME/.config/thurea"; echo notifications=off > "$HOME/.config/thurea/omarea.conf"
check "Omarea's notifications off: still off" '! om notifications status && [ -e "$HOME/.config/thurea/omurea.conf" ]'
newhome miggit
C=$HOME/.config; mkdir -p "$C/omarchy/plugins/thurea.omarea/.git"
printf '[remote "origin"]\n\turl = https://github.com/ShaddickDev/thurea.git\n' > "$C/omarchy/plugins/thurea.omarea/.git/config"
echo '{"version":1,"bar":{"layout":{"right":[{"id":"thurea.omarea"},{"id":"omarchy.network"}]}},"plugins":["thurea.omarea"]}' > "$C/omarchy/shell.json"
om install --auto >/dev/null 2>&1
check "Omarea added with omarchy plugin add: checkout aside, package copy linked" '[ ! -e "$C/omarchy/plugins/thurea.omarea" ] && [ "$(readlink "$C/omarchy/plugins/thurea.omurea")" = "$PLUGIN" ] && [ -f "$HOME/.local/state/omurea/git-checkout/.git/config" ]'
check "and its place in the bar and plugin list are Omurea's" '[ "$(jq -c "[.bar.layout.right[].id], .plugins" "$C/omarchy/shell.json" | tr -d "\n")" = "[\"thurea.omurea\",\"omarchy.network\"][\"thurea.omurea\"]" ]'
ln -s "$(cd "$(dirname "$OMUREA")" && pwd)/omurea" "$BIN/omarea"   # what the package installs
: > "$FAKE/calls"
check "the omarea command still works (Omarea's menus, keys and scripts)" 'omarea family && grep -q -- "--page family" "$FAKE/calls"'

echo "== doctor"
export OMUREA_OMARCHY=4
newhome doc
mkdir -p "$HOME/.config/omarchy"
check "doctor fails before install" '! om doctor >/dev/null 2>&1'
om install >/dev/null 2>&1
out=$(om doctor 2>&1)
check "doctor after install: all good ($out)" '! grep -q "✗" <<<"$(sed "s/\x1b\[[0-9;]*m//g" <<<"$out")"'

echo
echo "$PASS passed, $FAIL failed"
[ "$FAIL" = 0 ]
