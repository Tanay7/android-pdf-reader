#!/usr/bin/env bash
# On-device test, run by CI inside an Android emulator:
#   1. upgrade test: install the previous release, open a file with it, then install the new APK over it
#   2. smoke test: open every fixture through each entry point (VIEW, SEND, launcher)
#   3. GUI exploration: monkey with several seeds
# Fails if the app crashes or stops responding (ANR) at any point.
set -u
APK=$1; OLD=${2:-}; PKG=io.github.tanay7.reader; DL=/sdcard/Download
adb wait-for-device
echo "SDK $(adb shell getprop ro.build.version.sdk | tr -d '\r'), ABIs $(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
# shared storage can lag behind sys.boot_completed (and was not writable for adb on the Android 17 image):
# wait for it, else fall back to the app's own external files folder (adb can write it, the app needs no permission)
storage_ok() { adb shell "touch $1/.probe && rm $1/.probe" >/dev/null 2>&1; }
for i in $(seq 1 60); do storage_ok $DL && break; sleep 2; done
if ! storage_ok $DL; then
  echo "note: $DL not writable for adb shell ($(adb shell id | tr -d '\r')); using the app's external files folder"
  DL=/sdcard/Android/data/$PKG/files; adb shell mkdir -p $DL
fi
echo "fixtures go to $DL"
for f in testdata/*; do                                       # one file at a time, with retries
  for t in 1 2 3; do adb push "$f" "$DL/" >/dev/null 2>&1 && break; echo "retry push $f"; sleep 2; done
done
adb shell ls $DL | tr -d '\r' | tr '\n' ' '; echo
for f in testdata/*; do adb shell ls "$DL/$(basename "$f")" >/dev/null 2>&1 || { echo "FAIL: $f is missing on the device"; exit 1; }; done
view() { adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/$1" -n $PKG/.ViewerActivity >/dev/null; sleep "${2:-4}"; }
if [ -n "$OLD" ] && [ -f "$OLD" ]; then
  adb install "$OLD" >/dev/null && echo "installed previous release"
  adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
  view sample.pdf; adb shell input keyevent KEYCODE_BACK; sleep 2      # leaves a v2.2 sidecar + recents entry
fi
adb install -r "$APK" || { echo "FAIL: new APK did not install over the previous one"; exit 1; }
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
adb logcat -v threadtime > logcat.txt 2>/dev/null &   # stream: the 2 MB ring buffer could drop early crashes
LOGPID=$!
for f in sample.pdf notes.md latin1.txt long.log locked.pdf; do view "$f"; done
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "Shared text check" -n $PKG/.ViewerActivity >/dev/null; sleep 3
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3
for seed in 11 22 33 44 55; do
  adb shell monkey -p $PKG -s $seed --throttle 40 --pct-syskeys 2 -v 2000 > monkey-$seed.txt 2>&1
  grep -h "Events injected" monkey-$seed.txt || true
  view sample.pdf 2                                                      # restart from a PDF for the next seed
done
adb shell am force-stop $PKG
sleep 2; kill $LOGPID 2>/dev/null
crash=$(grep -A3 "FATAL EXCEPTION" logcat.txt | grep -c "Process: $PKG")
anr=$(grep -c "ANR in $PKG" logcat.txt)
mon=$(grep -l "CRASH: $PKG\|NOT RESPONDING: $PKG" monkey-*.txt | wc -l)
echo "crashes=$crash anrs=$anr monkey-reports=$mon"
if [ "$crash" -gt 0 ] || [ "$anr" -gt 0 ] || [ "$mon" -gt 0 ]; then
  grep -B2 -A40 "FATAL EXCEPTION" logcat.txt | grep -A40 "Process: $PKG" | head -120
  grep -h -A30 "CRASH: $PKG" monkey-*.txt | head -80
  exit 1
fi
echo "DEVICE TEST PASSED"
