#!/usr/bin/env bash
# Läuft im Emulator (reactivecircus/android-emulator-runner). Holt Screenshots und Log auch bei Fehlern.
set +e
mkdir -p ci-output
adb shell rm -rf /sdcard/orb-shots
adb logcat -c
gradle :app:connectedDebugAndroidTest --stacktrace
code=$?
adb shell settings put system font_scale 1.0
adb logcat -d > ci-output/logcat.txt
echo "=== logcat (App, gefiltert) ==="
grep -E "ClipboardWatcher|ClipboardGrab|AndroidRuntime|FATAL EXCEPTION|app\.orbitly.*Exception|WindowManager.*orbitly|ClipboardService|clipboard" ci-output/logcat.txt | grep -v SplashScreen | tail -80
adb pull /sdcard/orb-shots ci-output/shots > /dev/null 2>&1
exit $code
