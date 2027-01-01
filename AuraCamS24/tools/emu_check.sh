#!/usr/bin/env bash
# Chạy trên máy ảo đã bật: bài thử đường ghép ảnh, rồi mở app thật và chụp màn hình.
mkdir -p emu
# Bấm vào nút theo chữ hoặc mô tả của nó.
tap() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml emu/ui.xml >/dev/null
  xy=$(python3 - "$1" <<'P'
import re,sys
import xml.etree.ElementTree as E
for n in E.parse('emu/ui.xml').iter('node'):
    if sys.argv[1] in (n.get('text'), n.get('content-desc')):
        x,y,z,w = map(int, re.findall(r'\d+', n.get('bounds'))); print((x+z)//2, (y+w)//2); break
P
)
  [ -n "$xy" ] && adb shell input tap $xy || echo "Không thấy nút $1"
}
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
tap "Chỉnh"; sleep 3; adb exec-out screencap -p > emu/chinh.png
tap "Chụp"; sleep 30; adb exec-out screencap -p > emu/chup.png
adb shell ls -l /sdcard/DCIM/AuraCam; adb pull /sdcard/DCIM/AuraCam emu/anh
adb logcat -d > emu/logcat.txt
adb shell pidof vn.auracam.s24 || { echo "App không còn chạy"; grep -A30 "FATAL EXCEPTION" emu/logcat.txt; exit 1; }
exit $test_rc
