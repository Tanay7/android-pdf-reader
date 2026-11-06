#!/usr/bin/env bash
# On-device test, run by CI inside an Android emulator:
#   1. upgrade test: install the previous release, open a file with it, then install the new APK over it
#   2. smoke test: open every fixture through each entry point (VIEW, SEND, launcher)
#   3. GUI exploration: monkey with several seeds
# Fails if the app crashes or stops responding (ANR) at any point.
set -u
APK=$1; OLD=${2:-}; PKG=io.github.tanay7.reader; DL=/sdcard/Download
timeout 60 adb wait-for-device
for i in $(seq 1 60); do                                     # boot_completed can precede a responsive system_server
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && adb shell pm path android >/dev/null 2>&1 && break; sleep 3
done
sleep 10
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  for t in 1 2 3; do adb shell settings put global $k 0 >/dev/null 2>&1 && break; sleep 3; done
done
echo "SDK $(adb shell getprop ro.build.version.sdk | tr -d '\r'), ABIs $(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
view() { adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/$1" -n $PKG/.ViewerActivity >/dev/null; sleep "${2:-4}"; }
# install the previous release first (upgrade test); its data folder also serves the private-folder fallback below
OLDOK=0
if [ -n "$OLD" ] && [ -f "$OLD" ]; then adb install "$OLD" >/dev/null && OLDOK=1 && echo "installed previous release"; else adb install "$APK" >/dev/null; fi
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
# shared storage can lag behind boot: wait for it. The Android 17 image never offered it to adb (not even as root:
# /data/media/0 did not exist), so then copy the fixtures as root into the app's own private files folder.
storage_ok() { adb shell "touch $1/.probe && rm $1/.probe" >/dev/null 2>&1; }
for i in $(seq 1 40); do storage_ok $DL && break; sleep 3; done
if storage_ok $DL; then
  for f in testdata/*; do                                     # one file at a time, with retries
    for t in 1 2 3; do adb push "$f" "$DL/" >/dev/null 2>&1 && break; echo "retry push $f"; sleep 2; done
  done
else
  echo "note: shared storage unusable for adb; using the app's private files folder"
  adb root >/dev/null 2>&1; sleep 3; timeout 60 adb wait-for-device
  DL=/data/data/$PKG/files
  adb shell mkdir -p /data/local/tmp/fx $DL
  adb push testdata/. /data/local/tmp/fx/ >/dev/null
  adb shell "cp /data/local/tmp/fx/* $DL/ && chown -R \$(stat -c %u:%g /data/data/$PKG) $DL && restorecon -R $DL"
fi
echo "fixtures in $DL: $(adb shell ls $DL | tr -d '\r' | tr '\n' ' ')"
for f in testdata/*; do adb shell ls "$DL/$(basename "$f")" >/dev/null 2>&1 || { echo "FAIL: $f is missing on the device"; exit 1; }; done
if [ $OLDOK = 1 ]; then view sample.pdf; adb shell input keyevent KEYCODE_BACK; sleep 2; fi   # leaves v2.2 data behind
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
  if [ "$anr" -gt 0 ]; then                                   # what blocked the main thread
    grep -A14 "ANR in $PKG" logcat.txt | head -45
    adb root >/dev/null 2>&1; sleep 3; timeout 60 adb wait-for-device
    adb shell 'f=$(ls -t /data/anr/anr_* 2>/dev/null | head -1); echo "trace: $f"; [ -n "$f" ] && grep -A40 "^\"main\"" "$f" | head -45'
  fi
  exit 1
fi
echo "DEVICE TEST PASSED"
