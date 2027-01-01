#!/usr/bin/env bash
# Chạy trên máy ảo đã bật: bài thử đường ghép ảnh, rồi mở app thật và chụp màn hình.
mkdir -p emu
./gradlew :app:connectedDebugAndroidTest; test_rc=$?
# Mở đúng bản phát hành (đã qua R8): có lỗi chỉ xuất hiện ở bản này.
./gradlew :app:assembleRelease -PemulatorAbi || exit 1
adb uninstall vn.auracam.s24 >/dev/null 2>&1
adb install -r app/build/outputs/apk/release/app-release.apk || exit 1
adb shell pm grant vn.auracam.s24 android.permission.CAMERA
adb logcat -c
adb shell am start -W -n vn.auracam.s24/.MainActivity
sleep 25
adb exec-out screencap -p > emu/app.png
adb logcat -d > emu/logcat.txt
adb shell pidof vn.auracam.s24 || { echo "App không còn chạy"; grep -A30 "FATAL EXCEPTION" emu/logcat.txt; exit 1; }
exit $test_rc
