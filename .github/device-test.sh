#!/usr/bin/env bash
# Emülatörde: tüm cihaz testleri (telefon), sonra geniş ekranda görüntü testi.
set -euo pipefail
mkdir -p screenshots

collect() { find app/build/outputs/connected_android_test_additional_output -name '*.png' -exec cp {} screenshots/ \; 2>/dev/null || true; }

collect_all() { find app/build/outputs/connected_android_test_additional_output -type f -exec cp {} screenshots/ \; 2>/dev/null || true; }

adb logcat -G 16M
if ! ./gradlew connectedDebugAndroidTest; then
  collect_all
  adb logcat -d -b crash,main | grep -E -A30 "FATAL EXCEPTION|Fatal signal|Abort message|SONUC" > screenshots/logcat.txt || true
  exit 1
fi
collect_all

adb shell wm size 1440x900
adb shell wm density 160
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.frekanscalar.ScreenshotTest \
  -Pandroid.testInstrumentationRunnerArguments.screen=genis
collect
adb shell wm size reset
adb shell wm density reset
ls screenshots
