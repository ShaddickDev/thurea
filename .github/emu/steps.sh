P=com.thurea.guard; D=/data/data/$P
die() { s "kill -9 \$(pidof $P)" 2>/dev/null; }
upd() { s dumpsys package app.morphe.android.youtube | grep -m1 lastUpdateTime | tr -d '\r'; }
watch() { # until the status in $1 (key $2) ends, or $3 x 10 s
old=; for i in $(seq 1 $3); do sleep 10; st=$(s cat $D/shared_prefs/$1.xml | grep "\"$2\""); [ "$st" != "$old" ] && { echo "$i $st"; old=$st; }
  case "$st" in *"! "*|*"✓"*) return;; esac; done; }
# The MicroG of before December 2026, as on phones that have had YouTube for a while.
curl -sL -o $W/old.apk https://github.com/MorpheApp/morphe-microg/releases/download/7.6.2/microg-7.6.2.apk; adb install -g $W/old.apk | tail -1
page 6; shot 01-first
s input swipe 500 1800 500 500 300; sleep 1; shot 02-first-scrolled; s input swipe 500 500 500 1800 300; sleep 1
# The real thing: Morphe's patches on the real YouTube, if this network can get it.
tap "Get YouTube"; sleep 2; shot 03-started
for i in 1 2 3 4; do sleep 6; shot 04-progress-$i; done
s cmd statusbar expand-notifications; sleep 2; shot 05-notification; s cmd statusbar collapse
watch morphe status.youtube 45
sleep 2; shot 06-ended; tap Details; sleep 1; shot 07-details; tap OK
ver; upd; s pm list packages | grep -i "morphe\|gms\|youtube"
if ver | grep -q versionName; then
  s monkey -p app.morphe.android.youtube -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20; shot 08-youtube; s pm grant app.morphe.android.youtube android.permission.POST_NOTIFICATIONS; s input keyevent 3
  echo "crash?"; adb logcat -d -b crash | head -20
  # Newer patches than the ones it was made with: made again while YouTube is open, and installed once it isn't.
  die; s "sed -i 's/Morphe 2.8.0/Morphe 2.7.0/' $D/shared_prefs/pins.xml"; s "sed -i 's/name=.checked. value=.[0-9]*./name=\"checked\" value=\"1\"/' $D/shared_prefs/morphe.xml"; die; sleep 3
  s monkey -p app.morphe.android.youtube -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 5; before=$(upd)
  shot 10-dialog-gone
  s cmd jobscheduler run -f $P 1; watch morphe status.youtube 45; echo "while open: before $before now $(upd)"
  page 4; echo "in Thurea: $(upd)"; shot 12-ready
  s monkey -p app.morphe.android.youtube -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 40; echo "open 40 s: $(upd)"
  s input keyevent 3; for i in $(seq 1 24); do sleep 5; [ "$(upd)" != "$before" ] && { echo "installed $((i*5)) s after leaving: $(upd)"; break; }; done
  s cmd statusbar expand-notifications; sleep 2; shot 13-no-notification; s cmd statusbar collapse; page 4; shot 14-after
fi
s "cat $D/shared_prefs/pins.xml" | grep -v bk
for g in app.revanced.android.gms app.morphe.android.gms; do s dumpsys package $g | grep -m3 "versionName\|installerPackageName\|blockUninstall"; done
s monkey -p app.morphe.android.gms -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10; shot 15-microg
page 3; s input swipe 500 500 500 1900 300
for t in light black expressive; do die; echo "<map><string name=\"theme\">$t</string></map>" > $W/f; adb push $W/f $D/shared_prefs/prefs.xml >/dev/null; U=$(s stat -c %U $D | tr -d '\r'); s chown $U:$U $D/shared_prefs/prefs.xml; s restorecon $D/shared_prefs/prefs.xml 2>/dev/null; die; sleep 1; page 4; shot 20-$t; done
