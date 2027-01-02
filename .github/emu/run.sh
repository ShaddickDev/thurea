set -uo pipefail
export ANDROID_HOME=${ANDROID_HOME:-/usr/local/lib/android/sdk}; T=$PWD; W=/tmp/w; mkdir -p $W
M=$(ls -d $ANDROID_HOME/cmdline-tools/*/bin/sdkmanager | tail -1)
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules >/dev/null; sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
IMG="system-images;android-34;google_apis;x86_64"
yes | $M --install emulator platform-tools "platforms;android-35" "build-tools;35.0.0" "$IMG" > $W/sdk.log 2>&1 &
ls $ANDROID_HOME/ndk; mkdir -p ~/Android; ln -sfn $ANDROID_HOME ~/Android/Sdk
sudo mkdir -p /usr/lib/jvm; sudo ln -sfn "$JAVA_HOME_17_X64" /usr/lib/jvm/java-17-openjdk
rustup target add x86_64-linux-android aarch64-linux-android armv7-linux-androideabi >/dev/null 2>&1
wait
# only the emulator's processor
sed -i 's/^  --target aarch64-linux-android --target armv7-linux-androideabi --target x86_64-linux-android/  --target x86_64-linux-android/; s/^for pair in .*/for pair in x86_64-linux-android:x86_64; do/' android/build.sh
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
KS=$W/k.p12; echo -n testtest > $W/pw; keytool -genkeypair -noprompt -keystore $KS -storetype PKCS12 -storepass testtest -alias thurea -keyalg RSA -keysize 2048 -validity 9999 -dname CN=t 2>/dev/null
sudo apt-get install -y -qq imagemagick >/dev/null 2>&1 &
sed -i "s/^for abi in arm64-v8a armeabi-v7a x86_64;/for abi in x86_64;/" android/build.sh
THUREA_KEYSTORE=$KS THUREA_KEYSTORE_PASS=$W/pw bash android/build.sh > $W/build.log 2>&1 || { tail -40 $W/build.log; exit 1; }
tail -1 $W/build.log
# Stand-in "patched" apps
BT=$ANDROID_HOME/build-tools/35.0.0; J=$ANDROID_HOME/platforms/android-35/android.jar
mk() { # pkg version code out label
  cat > $W/AndroidManifest.xml <<X
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$1" android:versionCode="$3" android:versionName="$2"><uses-sdk android:minSdkVersion="29" android:targetSdkVersion="35"/><application android:hasCode="false" android:label="$5"><activity android:name="android.app.Activity" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity></application></manifest>
X
  $BT/aapt2 link -o $W/u.apk -I $J --manifest $W/AndroidManifest.xml && $BT/zipalign -f 4 $W/u.apk $W/a.apk && $BT/apksigner sign --ks $KS --ks-pass pass:testtest --out $4 $W/a.apk; }
mk com.pornhub.app 1 1 $W/p1.apk PH; mk com.a.reader 1 1 $W/p2.apk "Hentai Reader"; mk com.a.notes 1 1 $W/ok.apk "My Notes"
F='<activity android:name="android.app.Activity" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/><category android:name="android.intent.category.APP_BROWSER"/></intent-filter></activity>'
sed "s#<activity .*</activity>#$F#; s/com.a.notes/com.a.surf/; s/My Notes/Surf/" $W/AndroidManifest.xml > $W/AM2 && cp $W/AM2 $W/AndroidManifest.xml
$BT/aapt2 link -o $W/u.apk -I $J --manifest $W/AndroidManifest.xml && $BT/zipalign -f 4 $W/u.apk $W/a.apk && $BT/apksigner sign --ks $KS --ks-pass pass:testtest --out $W/surf.apk $W/a.apk
A=$(ls -d $ANDROID_HOME/cmdline-tools/*/bin/avdmanager | tail -1)
export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p $ANDROID_AVD_HOME; ls -d $ANDROID_HOME/system-images/*/*/* || { tr "\\r" "\\n" < $W/sdk.log | grep -v "^\\[" | tail -20; }
echo no | $A create avd -n t -k "$IMG" -d pixel_6 --force 2>&1 | tail -5; ls $ANDROID_AVD_HOME; [ -d $ANDROID_AVD_HOME/t.avd ] || exit 1
printf 'hw.ramSize=4096\ndisk.dataPartition.size=8G\nhw.keyboard=yes\n' >> ~/.android/avd/t.avd/config.ini
(emulator -avd t -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot > $W/emu.log 2>&1 &)
timeout 300 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done' || { tail $W/emu.log; exit 1; }
adb root >/dev/null; sleep 3; adb wait-for-device
s() { adb shell "$@" </dev/null; }
wait; N=0
shot() { adb exec-out screencap -p > $W/s.png; convert $W/s.png -resize 540x -colors 64 PNG8:$W/s8.png; echo "@@SHOT $1 $(base64 -w0 $W/s8.png)"; }
page() { s am start -n com.thurea.guard/.PageActivity --es page pins >/dev/null; sleep ${1:-3}; }
tap() { s uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml > $W/u.xml
  python3 - "$1" $W/u.xml <<'P' > $W/xy
import re,sys
for m in re.finditer(r'<node [^>]*>',open(sys.argv[2]).read()):
    n=m.group(0)
    if f'text="{sys.argv[1]}"' in n:
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
  if [ -s $W/xy ]; then s input tap $(cat $W/xy); echo "tapped $1"; else echo "NO BUTTON $1"; fi; }
ver() { s dumpsys package app.morphe.android.youtube | grep -m1 versionName; }
s settings put system screen_off_timeout 1800000; s svc power stayon true
adb install -r android/Thurea.apk | tail -1
s input keyevent 82; s wm dismiss-keyguard; sleep 3; s am start -n com.thurea.guard/.MainActivity >/dev/null; sleep 6; shot 40-buddy-only
s dpm set-device-owner com.thurea.guard/.AdminReceiver
s settings put secure enabled_accessibility_services com.thurea.guard/com.thurea.guard.HelperService; s settings put secure accessibility_enabled 1
s input keyevent 82; s wm dismiss-keyguard; sleep 5
source $T/.github/emu/steps.sh
echo "== crashes"; adb logcat -d -b crash | tail -40
echo "== log"; adb logcat -d -s Thurea AndroidRuntime | tail -40
