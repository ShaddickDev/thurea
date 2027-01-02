P=com.thurea.guard; D=/data/data/$P
hid() { s dumpsys package $1 | grep -m1 "User 0:" | grep -o "hidden=[a-z]*"; }
s am start -n $P/.MainActivity >/dev/null; sleep 6; shot 41-home; s input swipe 500 1900 500 400 300; sleep 1; shot 42-home-down
for a in p1:com.pornhub.app p2:com.a.reader surf:com.a.surf ok:com.a.notes; do adb install $W/${a%%:*}.apk | tail -1; t0=$(date +%s%N); for k in $(seq 40); do case "$(hid ${a##*:})" in *true) break;; esac; sleep 0.5; done; echo "${a##*:} $(hid ${a##*:}) after $((($(date +%s%N)-t0)/1000000)) ms"; done
s cmd statusbar expand-notifications; sleep 2; shot 43-blocked-apps; s cmd statusbar collapse
for g in family buddy login setup pins; do s am start -n $P/.PageActivity --es page $g >/dev/null; sleep 4; shot 44-$g; done
s "am start -a android.intent.action.VIEW -d 'thurea://buddy/THUREA-BUDDY-abc'" >/dev/null; sleep 3; shot 45-bad-invite; s input keyevent 4; s input keyevent 4
# A porn search in an app: emptied, sent home, and the app starts afresh when it's opened again.
front() { s dumpsys activity activities | grep -m1 -i "topResumedActivity" | grep -o "u0 [^ ]*"; }
s am start -a android.settings.SETTINGS >/dev/null; sleep 3; s am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 4; front; s input text "hotporn"; sleep 3; echo "after typing: $(front)"; shot 46-after-search
s "cat $D/shared_prefs/blocked_in.xml"; s am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 5; echo "opened again: $(front)"; shot 47-opened-again; s "cat $D/shared_prefs/blocked_in.xml"
s input keyevent 3; s am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null; sleep 3; s input text "battery"; sleep 4; echo "ordinary search: $(front)"
# A porn search opened in Chrome's own tab, with nothing to go back to: it must be gone, and not come back again and again.
echo "chrome: $(s pm path com.android.chrome | head -1)"
s am set-debug-app --persistent com.android.chrome; s "echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line"
s "chmod 644 /data/local/tmp/chrome-command-line"; s am force-stop com.android.chrome; s am start -a android.intent.action.VIEW -d https://www.google.com/ com.android.chrome >/dev/null; sleep 12; tap "No thanks"; sleep 2; shot 48-chrome-start
adb logcat -c; s "am start -a android.intent.action.VIEW -d 'https://www.google.com/search?q=hotporn' com.android.chrome" >/dev/null
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 4; s uiautomator dump /sdcard/c.xml >/dev/null 2>&1; echo "chrome +$((i*4))s: $(front) $(s cat /sdcard/c.xml | grep -o "text=\"[^\"]*\"[^>]*url_bar" | cut -c1-90)"; [ $i = 3 ] && shot 49-chrome; done; shot 50-chrome-end
adb logcat -d | grep -i "ActivityTaskManager: START.*chrome" | cut -c1-220 | tail -20
# Flight mode doesn't let the DNS lock go.
s cmd jobscheduler run -f $P 1; sleep 25; echo "dns: $(s settings get global private_dns_mode) $(s settings get global private_dns_specifier)"
s cmd connectivity airplane-mode enable; sleep 4; s cmd jobscheduler run -f $P 1; sleep 25; echo "dns offline: $(s settings get global private_dns_mode)"; s cmd connectivity airplane-mode disable; sleep 5
s "cat $D/shared_prefs/*.xml" | grep "✓\|^! \|\!" | head -40
adb reboot; adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done'; adb root >/dev/null; sleep 25; adb wait-for-device; echo "after restart: helper $(s settings get secure enabled_accessibility_services)"; hid com.a.surf; s dumpsys user | grep -A12 "Device policy.*restrictions" | head -24
