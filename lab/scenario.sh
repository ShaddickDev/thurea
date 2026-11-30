#!/bin/bash
# The household scenario, start to finish, inside the sealed lab (see lab.sh):
#  1. Laptop + Desktop VMs and the Android phone join one household
#  2. every device runs this checkout's Thurea (release/VERSION) and says so in its heartbeat,
#     which is how a new release spreads: a device that hears of a newer one updates at once
#  3. every device enforces the family policy
#  4. the Laptop blocks a site at 60 s → the Desktop and the phone enforce it too
#  5. the Desktop is powered off → the Laptop and the phone both raise the alarm
#
#   lab/scenario.sh             the whole household (needs the Android SDK and android/Thurea.apk)
#   lab/scenario.sh --no-phone  the two computers only (needs just qemu)
set -uo pipefail
L=$(cd "$(dirname "$0")" && pwd); O=$L/out
VER=$(cat "$L/../release/VERSION")
PHONE=1; [ "${1:-}" = --no-phone ] && PHONE=
ADB="$L/lab.sh ns $HOME/Android/Sdk/platform-tools/adb"
# The Laptop's latest status block (its view of itself and the household).
laptop() { awk '/=== Laptop /{b=""} {b=b"\n"$0} END{print b}' "$O/Laptop.log"; }
export -f laptop; export O
pass=0; fail=0
ok() { echo "PASS  $1"; pass=$((pass+1)); }
bad() { echo "FAIL  $1"; fail=$((fail+1)); }
wait_for() { # seconds description command...
  local t=$1 d=$2; shift 2
  for _ in $(seq $((t / 3))); do "$@" >/dev/null 2>&1 && { ok "$d"; return 0; }; sleep 3; done
  bad "$d"; return 1
}
phone_notes() { $ADB shell dumpsys notification --noredact 2>/dev/null | grep -oE 'android.text=String \(.*\)' ; }

"$L/lab.sh" down >/dev/null 2>&1
rm -f "$O/key" "$O"/*.log
"$L/lab.sh" up ${PHONE:+--phone} || exit 1
if [ -n "$PHONE" ]; then
  for _ in $(seq 60); do grep -q 'Boot completed' "$O/phone-emulator.log" 2>/dev/null && break; sleep 3; done
  "$L/lab.sh" phone-pair >/dev/null
  wait_for 150 "Laptop sees Desktop and Phone" bash -c "laptop | grep -q '✓ Desktop' && laptop | grep -q '✓ Phone'"
else
  wait_for 150 "Laptop sees Desktop" bash -c "laptop | grep -q '✓ Desktop'"
fi
wait_for 30 "Laptop runs Thurea $VER" bash -c "laptop | grep -q '^Laptop — Thurea $VER — '"
wait_for 60 "Desktop reports Thurea $VER in its heartbeat" bash -c "laptop | grep -q 'Desktop (linux, policy v[0-9]*, Thurea $VER)'"
[ -n "$PHONE" ] && wait_for 60 "Phone reports Thurea $VER in its heartbeat" bash -c "laptop | grep -q 'Phone (android, policy v[0-9]*, Thurea $VER)'"
# Same version everywhere: nobody is told to update.
if grep -aq 'checking for an update now' "$O/Laptop.log" "$O/Desktop.log"; then bad "no device asks for an update (all on $VER)"; else ok "no device asks for an update (all on $VER)"; fi
wait_for 60 "Laptop enforces everything" bash -c "laptop | grep -q 'Thurea is run by' && ! laptop | grep -qE '^[!?] '"
wait_for 120 "Desktop adopted the Laptop's block (policy v2, hosts file)" bash -c "grep -q 'Family policy updated to version 2' $O/Desktop.log && tail -5 $O/Desktop.log | grep -q 'lab-test-site: [1-9]'"
[ -n "$PHONE" ] && wait_for 150 "Phone adopted policy v2" bash -c "$ADB shell dumpsys notification --noredact | grep -q 'Family policy updated to version 2'"
[ -n "$PHONE" ] && wait_for 90 "Phone sees all 3 devices protected" bash -c "$ADB shell dumpsys notification --noredact | grep -q '3 of 3 devices protected'"

"$L/lab.sh" kill Desktop >/dev/null; echo "....  Desktop powered off at $(date +%T)"
wait_for 200 "Laptop warns the Desktop went quiet" grep -q 'Desktop has not checked in' "$O/Laptop.log"
[ -n "$PHONE" ] && wait_for 60 "Phone warns the Desktop went quiet" bash -c "$ADB shell dumpsys notification --noredact | grep -q 'Desktop has not checked in'"

"$L/lab.sh" check
echo; echo "$pass passed, $fail failed"
[ $fail -eq 0 ]
