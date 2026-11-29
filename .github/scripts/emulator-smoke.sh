#!/usr/bin/env bash
# Runs inside reactivecircus/android-emulator-runner once the emulator has booted.
# Installs and runs the instrumented smoke test, then prints the app's log lines from
# logcat (tags WeSmoke and WeSearch, plus crashes) so they show up in the CI log.
set -u
adb logcat -c || true
./gradlew --no-daemon :app:connectedDebugAndroidTest
code=$?
adb logcat -d -v time > emulator-logcat.txt || true
echo "----- logcat: WeSmoke / WeSearch / crashes -----"
grep -E ' (I|W|E)/(WeSmoke|WeSearch)|E/AndroidRuntime' emulator-logcat.txt | tail -n 400 || true
exit $code
