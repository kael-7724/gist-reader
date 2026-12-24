#!/bin/bash
# Runs the tests on the emulator that is already up, and brings the pictures back.
cd "$(dirname "$0")"
adb wait-for-device; adb shell settings put global window_animation_scale 1; adb shell settings put secure show_ime_with_hard_keyboard ${KEYBOARD:-1}; adb shell settings put global hide_error_dialogs 1; adb logcat -c
adb install -r -t app/build/outputs/apk/debug/app-debug.apk; adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w fun.kkpcenluv.gist.test/androidx.test.runner.AndroidJUnitRunner | tee importer.log
adb uninstall fun.kkpcenluv.gist; adb install -r -t app/build/outputs/apk/trial/app-trial.apk; adb install -r -t journey/build/outputs/apk/trial/journey-trial.apk
adb shell am instrument -w gist.journey/androidx.test.runner.AndroidJUnitRunner | tee journey.log
adb pull /sdcard/Android/data/gist.journey/files/shots . >/dev/null || adb shell "run-as gist.journey ls files"
adb pull /sdcard/reveal.mp4 shots/ >/dev/null
adb logcat -d > logcat.log; grep -E "FATAL EXCEPTION|PDF →|JOURNEY|ANR in" -A12 logcat.log | head -80
grep -q "^OK (4" importer.log && grep -q "^OK (3" journey.log
