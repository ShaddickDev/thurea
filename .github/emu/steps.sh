page 6; shot 01-first
s input swipe 500 1800 500 500 300; sleep 1; shot 02-first-scrolled; s input swipe 500 500 500 1800 300; sleep 1
# The real thing: Morphe's patches on the real YouTube, if this network can get it.
tap "Get YouTube"; sleep 2; shot 03-started
for i in 1 2 3 4; do sleep 6; shot 04-progress-$i; done
s cmd statusbar expand-notifications; sleep 2; shot 05-notification; s cmd statusbar collapse
for i in $(seq 1 40); do sleep 10; st=$(s cat /data/data/com.thurea.guard/shared_prefs/morphe.xml | grep 'status.youtube'); [ "$st" != "${old:-}" ] && { echo "$i $st"; old=$st; }
  case "$st" in *"! "*|*"✓"*) break;; esac; done
sleep 2; shot 06-ended; tap Details; sleep 1; shot 07-details; tap OK
ver; s pm list packages | grep -i "morphe\|gms\|youtube"
# Stand-ins: an app Thurea made, and an update waiting while it's open.
if ! ver | grep -q versionName; then
adb push $W/gms.apk $W/yt1.apk /data/local/tmp/ >/dev/null
s pm install -i com.thurea.guard /data/local/tmp/gms.apk; s pm install -i com.thurea.guard /data/local/tmp/yt1.apk
s am force-stop com.thurea.guard; D=/data/data/com.thurea.guard; U=$(s stat -c %U $D | tr -d '\r'); now=$(date +%s)000
put() { adb push $W/f $D/shared_prefs/$1.xml >/dev/null; s chown $U:$U $D/shared_prefs/$1.xml; s restorecon $D/shared_prefs/$1.xml; }
cat > $W/f <<X
<map><string name="youtube.package">app.morphe.android.youtube</string><string name="youtube.official">com.google.android.youtube</string><string name="youtube.version">21.30.216</string><string name="youtube.patches">Morphe 2.7.0</string><string name="youtube.source">thurea</string><long name="youtube.since" value="$now"/></map>
X
put pins
morphe() { cat > $W/f <<X
<map><boolean name="auto.youtube" value="true"/><string name="newest">$1</string><long name="checked" value="$(date +%s)000"/><string name="checked.build">$(s dumpsys package com.thurea.guard | grep -m1 -o 'versionCode=[0-9]*' | cut -d= -f2)</string>$2</map>
X
put morphe; }
morphe 2.7.0 ""; page 4; shot 10-uptodate
s am force-stop com.thurea.guard; morphe 2.8.0 '<string name="hold">wifi</string>'; page 4; shot 11-hold
s am force-stop com.thurea.guard; morphe 2.8.0 '<string name="youtube.ready.version">21.50.524</string><string name="youtube.ready.patches">2.8.0</string><string name="youtube.ready.manager">2.13.0</string>'
s mkdir -p $D/files/ready; adb push $W/yt2.apk $D/files/ready/youtube.apk >/dev/null; s chown -R $U:$U $D/files/ready; s restorecon -R $D/files/ready
s settings put secure enabled_accessibility_services '""'; sleep 1; s settings put secure enabled_accessibility_services com.thurea.guard/com.thurea.guard.HelperService
s am start -n app.morphe.android.youtube/android.app.Activity >/dev/null; sleep 5
echo "helper: $(s dumpsys accessibility | grep -c 'Bound services.*Thurea')"
s cmd jobscheduler run -f com.thurea.guard 1; sleep 15; echo "open: $(ver)"
page 4; echo "in Thurea: $(ver)"; shot 12-ready
s am start -n app.morphe.android.youtube/android.app.Activity >/dev/null; sleep 3
s input keyevent 3; for i in $(seq 1 12); do sleep 5; ver | grep -q 21.50 && { echo "installed $((i*5)) s after leaving"; break; }; done; ver
s cmd statusbar expand-notifications; sleep 2; shot 13-no-notification; s cmd statusbar collapse; page 4; shot 14-after
fi
for t in light black expressive; do echo "<map><string name=\"theme\">$t</string></map>" > $W/f; s am force-stop com.thurea.guard; put prefs; page 4; shot 20-$t; done
s settings put system font_scale 1.3; s am force-stop com.thurea.guard; page 4; shot 21-large-text; s settings put system font_scale 1.0
