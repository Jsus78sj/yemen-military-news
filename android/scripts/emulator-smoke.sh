#!/usr/bin/env bash
set -euo pipefail
adb install preview/app-debug.apk
adb shell am start -W -n ye.civil.news/.MainActivity
sleep 8
capture() { adb exec-out screencap -p > "preview/$1.png"; }
dump() { adb shell uiautomator dump /sdcard/news-ui.xml; adb pull /sdcard/news-ui.xml "preview/$1.xml"; }
tap() {
  python3 - "$1" "$2" <<'PY'
import re, subprocess, sys, xml.etree.ElementTree as ET
n = next(n for n in ET.parse(sys.argv[1]).iter('node') if sys.argv[2] in (n.get('text'), n.get('content-desc')))
a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
subprocess.run(['adb','shell','input','tap',str((a+c)//2),str((b+d)//2)], check=True)
PY
}
capture home; dump home; grep -q 'أخبار اليمن' preview/home.xml
tap preview/home.xml الخريطة; sleep 2; capture map; dump map; grep -q 'ملخص المحافظات' preview/map.xml
id=$(python3 -c 'import json; print(json.load(open("android/app/src/main/res/raw/seed_feed.json"))["articles"][0]["id"])')
adb shell am start -W -a android.intent.action.VIEW -d "yemencivilnews://article/$id" -n ye.civil.news/.MainActivity
sleep 2
capture details; dump details; grep -q 'افتح المصدر' preview/details.xml
adb logcat -d -s NewsSync:W > preview/news-sync.log
