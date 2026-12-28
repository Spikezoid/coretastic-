#!/bin/bash
# Startet die App, tippt jeden Reiter an und macht Bilder. Bricht bei Absturz ab.
mkdir -p /tmp/shots; adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb logcat -c; adb shell am start -W -n de.coretastic.app/.MainActivity; sleep 5
tap() { # Text antippen
  adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null
  P=$(python3 - "$1" <<'P'
import re,sys
t=open('/tmp/u.xml',encoding='utf8').read()
m=re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(sys.argv[1]),t)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print('')
P
); [ -n "$P" ] && adb shell input tap $P && sleep 2 || echo "NICHT GEFUNDEN: $1" | tee -a /tmp/shots/log.txt; }
shot() { adb exec-out screencap -p > /tmp/shots/$1.png; }
shot 1-nachrichten; tap Pakete; shot 2-pakete; tap Funk; shot 3-funk; tap Flashen; shot 4-flashen; tap Aufspielen; shot 5-aufspielen; tap Nachrichten; tap Verbinden; shot 6-verbinden
tap "Allow"; tap Flashen; tap "Heltec T114"; shot 7-t114; tap ABBRECHEN; tap Abbrechen; tap Funk; tap "Meinen Namen ändern"; shot 8-name
adb logcat -d -b crash > /tmp/shots/crash.txt; adb shell pidof de.coretastic.app >> /tmp/shots/log.txt
! grep -q de.coretastic.app /tmp/shots/crash.txt
