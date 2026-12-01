#!/usr/bin/env bash
# Runs inside reactivecircus/android-emulator-runner once the emulator has booted.
# Installs and runs the instrumented smoke test, then prints the app's log lines from
# logcat (tags WeSmoke and WeSearch, plus crashes) so they show up in the CI log.
set -u
adb logcat -c || true
./gradlew --no-daemon :app:connectedQaAndroidTest
code=$?
# BrowseSmokeTest leaves a real screenshot of the Browse grid (live anonymous data) here.
adb pull /data/local/tmp/emu-browse.png emu-browse.png || echo "no Browse screenshot (test skipped or failed before it)"
adb pull /data/local/tmp/emu-browse-list.png emu-browse-list.png || echo "no list-layout screenshot (test skipped or failed before it)"
for f in emu-detail emu-detail-description emu-favorites emu-downloads-queue emu-downloads-library \
  emu-gif-1 emu-gif-2 emu-offline emu-online-again emu-settings emu-convert-sheet emu-convert-downloads emu-size-filter; do
  adb pull /data/local/tmp/$f.png $f.png || echo "no $f screenshot (test skipped or failed before it)"
done
adb logcat -d -v time > emulator-logcat.txt || true
echo "----- logcat: WeSmoke / WeSearch / crashes -----"
grep -E ' (I|W|E)/(WeSmoke|WeSearch)|E/AndroidRuntime' emulator-logcat.txt | tail -n 400 || true
echo "----- smoke summary -----"
grep -E 'WeSmoke.*(convert:|browse:|detail:|favorites:|filters:|layout:|downloads:|gif:|offline:|minified:|size:|BROWSE SMOKE|SIZE SMOKE|anonymous queryFiles|anonymous logon)' emulator-logcat.txt || true
exit $code
