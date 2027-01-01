#!/bin/bash
# Installs the app, opens a legal (Creative Commons) magnet link and fails if the app dies.
P=com.example.torrent
M='magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=wss%3A%2F%2Ftracker.openwebtorrent.com&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F'
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb logcat -c
adb shell am start -W -n $P/.MainActivity
sleep 8
PID1=$(adb shell pidof $P); echo "PID after launch: $PID1"
adb shell "am start -a android.intent.action.VIEW -d '$M' $P"
for i in $(seq 1 12); do
  sleep 10
  echo "--- t=$((i*10))s pid=$(adb shell pidof $P)"
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  adb shell cat /sdcard/u.xml | grep -oE 'text="[^"]{12,}"' 
done
PID2=$(adb shell pidof $P)
adb shell ls -lR /sdcard/Download/Torrents
echo "=== CRASH LOG"; adb logcat -d -b crash | tail -120
echo "=== APP LOG"; adb logcat -d | grep -E "AndroidRuntime|libc  |DEBUG  |ActivityManager.*$P" | tail -80
echo "PID1=$PID1 PID2=$PID2"
[ -n "$PID1" ] && [ "$PID1" = "$PID2" ]
