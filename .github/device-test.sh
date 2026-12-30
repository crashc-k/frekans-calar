#!/usr/bin/env bash
# Emülatörde: tüm cihaz testleri (telefon), sonra geniş ekranda görüntü testi.
set -euo pipefail
mkdir -p screenshots

collect() { find app/build/outputs/connected_android_test_additional_output -name '*.png' -exec cp {} screenshots/ \; 2>/dev/null || true; }

./gradlew connectedDebugAndroidTest
collect

adb shell wm size 1440x900
adb shell wm density 160
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.frekanscalar.ScreenshotTest \
  -Pandroid.testInstrumentationRunnerArguments.screen=genis
collect
adb shell wm size reset
adb shell wm density reset
ls screenshots
