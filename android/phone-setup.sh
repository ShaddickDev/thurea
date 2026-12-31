#!/bin/bash
# Guided setup: installs Thurea and makes it the device owner when the phone has no accounts.
# Thurea never signs accounts out and never touches passwords. A phone that is already signed in
# cannot become device owner until it is factory reset. Factory reset erases the phone.
# Then scan the Welcome code from `thurea setup-phone`.
# Runs without keyboard input (progress is printed); stops safely at any problem.
#
#   phone-setup.sh          set up, or update a Thurea that is already device owner or device admin
#   phone-setup.sh check    show what would happen, change nothing
#   phone-setup.sh owner    make a device-admin Thurea the device owner (phone must have no accounts)
#   phone-setup.sh update   only install Thurea over what's on the phone; never signs anything out
#
# Updating never signs anything out: Thurea is installed over itself (same package, same signing
# key), as its own hourly update does. Becoming device owner needs the phone to have no accounts,
# because Android allows `dpm set-device-owner` only then. Thurea does not sign accounts out.
set -uo pipefail
A=$(cd "$(dirname "$0")" && pwd)
LOG=${THUREA_SETUP_LOG:-/dev/null}
say() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$LOG"; }
sh() { adb shell "$@" </dev/null 2>/dev/null | tr -d '\r'; }   # </dev/null: adb must never eat the script's input
# Play Protect's "Verify apps over USB" can hold up (or block) installing Thurea over USB; it's
# switched off for this run only and put back as it was when the script ends.
usb_verify_off() {
  [ -n "${VERIFY_WAS:-}" ] && return
  VERIFY_WAS=$(sh settings get global verifier_verify_adb_installs); [ -n "$VERIFY_WAS" ] || VERIFY_WAS=null
  sh settings put global verifier_verify_adb_installs 0 >/dev/null
  trap 'usb_verify_restore' EXIT
}
usb_verify_restore() {
  [ -n "${VERIFY_WAS:-}" ] || return
  if [ "$VERIFY_WAS" = null ]; then sh settings delete global verifier_verify_adb_installs >/dev/null; else sh settings put global verifier_verify_adb_installs "$VERIFY_WAS" >/dev/null; fi
}
grant() {  # lets Thurea keep its YouTube ad blocker (an accessibility service) switched on
  sh dumpsys deviceidle whitelist +com.thurea.guard >/dev/null   # never put to sleep (Samsung "Sleeping apps" / Doze)
  sh appops set com.thurea.guard ACCESS_RESTRICTED_SETTINGS allow >/dev/null
  sh pm grant com.thurea.guard android.permission.WRITE_SECURE_SETTINGS && say "✓ YouTube ad blocker permission granted." || say "! Couldn't grant the YouTube ad blocker permission."
}
pin_apps() {  # ad-free YouTube + YouTube Music, pinned by Thurea (both at once)
  local a
  for a in youtube music; do
    [ -f "$A/pin/out/$a.properties" ] && continue
    say "Building the ad-free $a on this computer (it opens the download page if the genuine app is needed)…"
    "$A/pin/thurea-pin.sh" build "$a" </dev/null || say "! $a couldn't be built this time — run phone-setup.sh again later."
  done
  [ -f "$A/pin/out/youtube.properties" ] || [ -f "$A/pin/out/music.properties" ] || { say "! Nothing to pin yet."; return; }
  say "Pinning ad-free YouTube and YouTube Music…"
  "$A/pin/thurea-pin.sh" push </dev/null || say "! Pinning didn't finish — run phone-setup.sh again; Thurea keeps what's already pinned."
}
# Signing certificates (SHA-256) the projects publish in their READMEs — anything else is refused.
signer() { ~/Android/Sdk/build-tools/35.0.0/apksigner verify --print-certs "$1" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -1; }
app_stores() {  # Droid-ify and Obtainium: the only apps allowed to install other apps
  local repo pkg cert f url
  usb_verify_off
  for pair in "Droid-ify/client com.looker.droidify ed8859c55af311162658b94af982b9f091dcd27628d4de3486d1217ebf3c9935" \
              "ImranR98/Obtainium dev.imranr.obtainium b353601f6a1d5fd6603ae2f50be80cf301367b86b6ab8b1f66243da96cd57362"; do
    read -r repo pkg cert <<<"$pair"
    if ! sh pm list packages | grep -qx "package:$pkg"; then
      url=$(curl -fsSL --max-time 20 "https://api.github.com/repos/$repo/releases/latest" | grep -oE '"browser_download_url": *"[^"]*/app-release\.apk"' | sed 's/.*"\(https[^"]*\)"/\1/')
      f="$A/pin/tools/$(basename "$repo")-latest.apk"
      if [ -n "$url" ] && curl -fsSL -o "$f" "$url" && [ "$(signer "$f")" != "$cert" ]; then
        say "! $(basename "$repo") download isn't signed by its developer's published key — not installed."; rm -f "$f"; continue; fi
      if [ -n "$url" ] && [ -s "$f" ] && adb install "$f" </dev/null >/dev/null; then say "✓ Installed $(basename "$repo") ($pkg)."
      else say "! Couldn't install $pkg — run phone-setup.sh again later."; continue; fi
    fi
    sh appops set "$pkg" REQUEST_INSTALL_PACKAGES allow && say "✓ $pkg may install apps."
  done
}
accounts() { sh dumpsys account | grep -E '^\s+Account \{name=' | sed -E 's/^\s+Account \{name=([^,]*), type=([^}]*)\}.*/\2 \1/' | sort -u; }

# ── 1. Checks (nothing is changed if any fail) ──
[ -s "$A/Thurea.apk" ] || { say "STOP: $A/Thurea.apk is missing — run build.sh first."; exit 1; }
install_thurea() {
  usb_verify_off
  local o; o=$(adb install -r "$A/Thurea.apk" </dev/null 2>&1) && return 0
  say "Installing Thurea failed: $(echo "$o" | tr -d '\r' | tail -1)"
  say "On a Samsung, check Settings → Security and privacy → Auto Blocker is OFF (it blocks installs over USB)."
  return 1
}
n=$(adb devices | grep -c "device$")
[ "$n" = 1 ] || { say "STOP: connect exactly one phone with USB debugging on, and tap Allow on the phone. Found: $n"; exit 1; }
say "Phone: $(sh getprop ro.product.manufacturer) $(sh getprop ro.product.model), Android $(sh getprop ro.build.version.release)"
[ "$(sh getprop ro.build.version.sdk)" -ge 29 ] || { say "STOP: Android 10 or newer is needed."; exit 1; }
if [ "${1:-}" = update ]; then
  say "Updating Thurea only — your accounts stay signed in."
  install_thurea || exit 1; grant; sh am start -n com.thurea.guard/.MainActivity >/dev/null
  say "Done: Thurea $(sh dumpsys package com.thurea.guard | grep -m1 versionName= | sed 's/.*versionName=//') is on the phone."
  exit 0
fi
if [ "${1:-}" != check ] && sh dpm list-owners | grep -q "Device Owner"; then
  if sh dpm list-owners | grep -q com.thurea.guard; then say "Thurea is already the device owner — updating it."; install_thurea || exit 1; grant; sh am start -n com.thurea.guard/.MainActivity >/dev/null; pin_apps; app_stores; say "Done."; exit 0; fi
  say "STOP: another app already manages this phone:"; sh dpm list-owners; exit 1
fi
# Already a device admin (not owner): update in place, accounts stay signed in.
if [ "${1:-}" != check ] && [ "${1:-}" != owner ] && sh dumpsys device_policy | grep -q 'com.thurea.guard/.AdminReceiver'; then
  say "Thurea is already a device admin on this phone — updating it. Your accounts (WhatsApp included) stay signed in."
  install_thurea || exit 1; grant; sh am start -n com.thurea.guard/.MainActivity >/dev/null
  say "Done. (To make Thurea the device owner as well, the phone must have no accounts. Thurea will not sign them out. Start the phone over and scan the Welcome code, or run: phone-setup.sh owner)"
  exit 0
fi
users=$(sh pm list users | grep -c "UserInfo{")
if [ "$users" -gt 1 ] && [ "${1:-}" != check ]; then
  say "STOP: the phone has $users users/profiles (Secure Folder, Dual Messenger, a work profile or a guest)."
  sh pm list users | grep "UserInfo{" | sed 's/^/        /'
  say "Remove the extra ones (Settings → Security and privacy → Secure Folder → Uninstall, or Advanced features → Dual Messenger), then run this again."
  exit 1
fi

if sh dumpsys connectivity | grep -q 'VPN CONNECTED\|type: VPN\[.*CONNECTED'; then
  say "Note: a VPN is connected. On a child's phone, Thurea pauses any VPN that doesn't use family DNS (1.1.1.3)"
  say "      for 90 seconds (other phones may run any VPN) —"
  say "      disconnect it for setup, or set ProtonVPN's Custom DNS to 1.1.1.3 and 1.0.0.3 first."
fi

# Apps Thurea will hide as browsers (anything that opens every web address, minus the kept ones).
web_apps() {
  for s in http https; do sh cmd package query-activities --brief -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "$s://example.com/"; done \
    | grep -oE '^ *[a-zA-Z0-9_.]+/' | tr -d ' /' | sort -u \
    | grep -vxE 'com\.android\.chrome|com\.google\.android\.(googlequicksearchbox|youtube|webview|gms)|tv\.twitch\.android\.app|ch\.protonvpn\.android|com\.android\.vending|com\.thurea\.guard|app\.revanced\.android\.gms|app\.morphe\.android\..*|com\.looker\.droidify|dev\.imranr\.obtainium(\.fdroid)?'
}

# ── Dry run: "phone-setup.sh check" shows what would happen and changes nothing ──
if [ "${1:-}" = check ]; then
  say "Users/profiles: $users (must be 1)"
  say "Accounts signed in now (Thurea will not sign these out):"; accounts | sed 's/^/        /'
  [ -z "$(accounts)" ] || say "Android needs no accounts before Thurea can take charge. Start the phone over and scan the Welcome code."
  say "Apps Thurea would hide (browsers):"; web_apps | sed 's/^/        /'
  say "VPN apps installed:"; sh pm list packages | sed 's/package://' | grep -iE 'vpn|wireguard|tunnel|proton' | sed 's/^/        /'
  say "Check only — nothing was changed."
  exit 0
fi

# ── 2. Stop if anyone is signed in. Thurea does not sign accounts out. ──
before=$(accounts)
if [ -n "$before" ]; then
  say "STOP: this phone still has accounts signed in. Android will not let Thurea take charge while they are there."
  echo "$before" | while read -r type name; do say "   • $name   ($type)"; done
  say "Thurea will not sign them out. Start the phone over, then scan the Welcome code from Thurea → Phones."
  say "Back up photos first. After Thurea is on, you can sign in as usual."
  exit 1
fi

# ── 3. Install Thurea ──
install_thurea || { say "STOP: nothing was changed."; exit 1; }
say "Thurea installed."
grant

# ── 4. Device owner, right away ──
say "No accounts on the phone — making Thurea the device owner…"
if out=$(adb shell dpm set-device-owner com.thurea.guard/.AdminReceiver </dev/null 2>&1); then
  say "✓ Thurea is the device owner."
else
  say "STOP: Device owner failed: $(echo "$out" | tr -d '\r' | tail -1)"
  say "Nothing is locked. Your accounts were not touched."
  exit 1
fi
sh am start -n com.thurea.guard/.MainActivity >/dev/null

# ── 5. Ad-free YouTube and YouTube Music, pinned (Thurea keeps a backup on the phone for repairs) ──
pin_apps; app_stores
say "Done. Thurea is in charge. You can sign in now. Nothing was signed out. Pinned YouTube signs in separately inside MicroG-RE (email + YubiKey)."
