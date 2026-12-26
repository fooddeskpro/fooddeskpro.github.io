#!/bin/bash
# Runs on the CI emulator: installs the app (with the encrypted CHECK program, keyed to this test signature),
# makes the phone the server and checks it answers; screenshots of the app and the server settings screen.
set -x
T=/tmp/out/test; mkdir -p $T
adb root >/dev/null 2>&1; sleep 2
adb shell setprop persist.sys.timezone Asia/Karachi
adb shell service call alarm 3 s16 Asia/Karachi >/dev/null 2>&1
adb install -r /tmp/test.apk > $T/install.txt 2>&1
adb shell pm grant pk.wsnex.fooddesk android.permission.POST_NOTIFICATIONS 2>/dev/null
adb shell pm grant pk.wsnex.fooddesk android.permission.ACCESS_FINE_LOCATION 2>/dev/null
adb shell pm grant pk.wsnex.fooddesk android.permission.ACCESS_COARSE_LOCATION 2>/dev/null
adb shell settings put secure location_mode 3 2>/dev/null
adb shell cmd location set-location-enabled true 2>/dev/null
adb emu geo fix 74.1883 32.1617 2>/dev/null
adb shell am start -n pk.wsnex.fooddesk/.MainActivity --es fd_mode server
sleep 8
adb shell input keyevent 4   # close the battery pop-up if it came
for i in $(seq 1 40); do
  adb forward tcp:18765 tcp:8765 >/dev/null 2>&1
  if curl -s -m 3 http://127.0.0.1:18765/status > $T/status.json && grep -q '"test":true' $T/status.json; then echo "UP after $i"; break; fi
  sleep 3
done
echo "seconds_to_start=$((i*3))" > $T/startup.txt
# the page in the app asks the phone GPS through window.FoodDeskApp.locate()
for i in $(seq 1 6); do adb emu geo fix 74.1883 32.1617 >/dev/null 2>&1; sleep 10; curl -s -m 3 http://127.0.0.1:18765/status > $T/status.json; grep -q '"lat' $T/status.json && break; done
adb exec-out screencap -p > $T/0-gps-page.png
adb shell am start -n pk.wsnex.fooddesk/.MainActivity --es fd_mode setup >/dev/null; sleep 6
adb exec-out screencap -p > $T/1-server-screen.png
adb shell input swipe 500 1500 500 300 300; sleep 2
adb exec-out screencap -p > $T/2-server-screen-scrolled.png
# app files: the readable program must not be on the phone, only the encrypted one
adb shell run-as pk.wsnex.fooddesk ls -la files/server > $T/server-files.txt 2>&1 || adb shell ls -la /data/data/pk.wsnex.fooddesk/files/server > $T/server-files.txt 2>&1
adb logcat -d -s FDNode:* AndroidRuntime:E ActivityManager:W > $T/logcat.txt 2>&1
adb logcat -d | grep -i "fooddesk\|FATAL\|linker" | tail -200 > $T/logcat-all.txt 2>&1
echo done
