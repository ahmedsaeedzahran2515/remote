#!/usr/bin/env bash
# يشغل اختبارات الواجهة على emulator، ثم يثبت نسخة release (بعد R8) ويفتحها ويتنقل فيها فعلًا.
set -euo pipefail
apks=$1
out=emulator-out
mkdir -p "$out"
pkg=app.irremote.control

echo "== اختبارات الواجهة"
adb install -r "$(find "$apks" -name app-debug.apk)"
adb install -r "$(find "$apks" -name app-debug-androidTest.apk)"
adb shell am instrument -w -r "$pkg.debug.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrumentation.txt"
grep -q '^OK (' "$out/instrumentation.txt"

echo "== نسخة release"
adb uninstall "$pkg" >/dev/null 2>&1 || true
adb install -r "$(find "$apks/apk" -name '*.apk')"
adb logcat -c
adb shell am start -W -n "$pkg/app.matrixremote.MainActivity"

# مقاس الشاشة الفعلي، حتى لا يخرج التمرير بره الشاشة الصغيرة.
read -r width height < <(adb shell wm size | tail -1 | tr -d '\r' | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')
echo "screen: ${width}x${height}"

dump() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/ui.xml 2>/dev/null || true
}
# ينتظر عنصرًا بالـ testTag. مع "tap" يضغطه، ويمرر الشاشة لو العنصر تحت.
find_tag() {
  local tag=$1 action=${2:-wait} xml bounds
  for i in $(seq 1 25); do
    xml=$(dump)
    bounds=$(grep -oE "resource-id=\"$tag\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" <<<"$xml" | grep -oE '\[[0-9,]+\]\[[0-9,]+\]"$' | tr -c '0-9\n' ' ' | head -1 || true)
    if [ -n "$bounds" ]; then
      read -r x1 y1 x2 y2 <<<"$bounds"
      if [ "$action" = tap ]; then adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); fi
      echo "ok: $tag"
      return 0
    fi
    if [ $((i % 4)) = 0 ]; then adb shell input swipe $((width / 2)) $((height * 3 / 4)) $((width / 2)) $((height / 3)) 400; fi
    sleep 1
  done
  echo "لم يظهر: $tag"
  dump > "$out/missing_$tag.xml"
  grep -oE '(text|resource-id)="[^"]+"' "$out/missing_$tag.xml" || true
  return 1
}
# && ضرورية: داخل شرط يتعطل set -e، فخطوة فاشلة في النص كانت ستمر بصمت.
# سبب فشل الاتصال، من غير تخمين.
server_why() {
  adb shell date
  adb shell 'getprop | grep -iE "dns|net.eth|dhcp"; ip addr; ip route; ip -6 route' || true
  for a in 1.1.1.1 10.0.2.2; do adb shell "echo | nc -w 5 $a 443 >/dev/null 2>&1; echo tcp $a: \$?" || true; done
  adb logcat -d | grep -iE 'RemoteContent|ssl|certif|conscrypt|UnknownHost|NetworkSecurity' | tail -20 || true
}
# النت في المحاكي قد يتأخر بعد الإقلاع، فنعيد المحاولة من الزر كما يفعل المستخدم.
synced() {
  local i
  for i in 1 2 3 4; do
    if dump | grep -q 'resource-id="content_synced"'; then echo "ok: content_synced"; return 0; fi
    find_tag content_sync tap || true
    sleep 12
  done
  find_tag content_synced
}
# النسخة التجريبية (بعد R8) تكلم السيرفر المنشور فعلًا وتقرأ رده.
check_server() {
  find "$apks/apk" -name '*-TEST.apk' | grep -q . || return 0
  if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 24 ]; then
    # أندرويد 7.0 يعمل بلا سيرفر (شوف serverBase)، فالمطلوب إن التطبيق يفضل مفتوح ومن غير صف التحديث.
    find_tag open_settings tap && find_tag open_licenses && ! dump | grep -q 'content_sync' && adb shell input keyevent KEYCODE_BACK
    return
  fi
  find_tag open_settings tap &&
    { synced || { server_why; false; }; } &&
    adb exec-out screencap -p > "$out/release_server.png" &&
    adb shell input keyevent KEYCODE_BACK
}
check() {
  find_tag no_ir &&           # الـ emulator بلا IR، فلازم تظهر الشاشة المخصصة
    find_tag skip tap &&
    check_server &&
    find_tag home_scan tap &&
    find_tag kind_RECEIVER tap &&
    find_tag brand_Matrix tap &&
    find_tag model_unknown tap &&
    find_tag scan_advanced tap &&
    find_tag level_6 &&       # يثبت أن ملفات JSON والخطة تعمل بعد R8
    adb exec-out screencap -p > "$out/release_scan.png"
}
status=0
check || status=1
adb logcat -d > "$out/logcat.txt"
if grep -A20 'FATAL EXCEPTION' "$out/logcat.txt" | grep -q "$pkg"; then
  grep -A30 'FATAL EXCEPTION' "$out/logcat.txt"
  status=1
fi
adb shell pidof "$pkg" || status=1
exit $status
