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
shot() { echo "SHOT $1 $(adb exec-out screencap -p | base64 -w0)"; }
for i in $(seq 1 12); do
  sleep 5; echo "--- t=$((i*5))s pid=$(adb shell pidof $P)"
  case $i in 1|4|12) shot $i;; esac
done
PID2=$(adb shell pidof $P)
adb shell ls -lR /sdcard/Download/Torrents
echo "=== RESTART"
adb shell am force-stop $P; sleep 2
adb shell am start -W -n $P/.MainActivity; sleep 20
PID3=$(adb shell pidof $P); sleep 10; PID4=$(adb shell pidof $P); shot restart
echo "=== REMOVE, THEN PASTE LINK AND TAP ADD"
adb shell input tap 160 300; sleep 2; shot menu
adb shell input keyevent DPAD_DOWN DPAD_DOWN DPAD_DOWN; sleep 1; shot menu2
adb shell input keyevent ENTER; sleep 4; shot removed
adb shell input tap 160 104; sleep 2
adb shell "input text '$M'"; sleep 2
adb shell input tap 160 150; sleep 15
adb shell input keyevent BACK; sleep 3; shot pasted
PID4=$(adb shell pidof $P)
echo "=== CRASH LOG"; adb logcat -d -b crash | head -40
echo "PID1=$PID1 PID2=$PID2 PID3=$PID3 PID4=$PID4"
[ -n "$PID1" ] && [ "$PID1" = "$PID2" ] && [ -n "$PID3" ] && [ "$PID3" = "$PID4" ]
