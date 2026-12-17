#!/bin/bash
# Runs on the CI emulator: installs the app, makes the phone the server, uses FoodDesk through its API, takes screenshots.
set -x
T=/tmp/out/test; mkdir -p $T
J=/tmp/jar.txt; rm -f $J
H=(-H 'Content-Type: application/json' -H 'X-Requested-With: FoodDesk')
api() { curl -s -m 20 -c $J -b $J "${H[@]}" "$@"; }
adb install -r /tmp/test.apk > $T/install.txt 2>&1
adb shell pm grant pk.wsnex.fooddesk android.permission.POST_NOTIFICATIONS 2>/dev/null
adb shell am start -n pk.wsnex.fooddesk/.MainActivity --es fd_mode server
sleep 8
adb shell input keyevent 4   # close the battery pop-up if it came
for i in $(seq 1 60); do
  adb forward tcp:18765 tcp:8765 >/dev/null 2>&1
  if curl -s -m 3 http://127.0.0.1:18765/api/status > $T/status.json && grep -q '"version"' $T/status.json; then echo "UP after $i"; break; fi
  sleep 3
done
echo "seconds_to_start=$((i*3))" > $T/startup.txt
adb shell am start -n pk.wsnex.fooddesk/.MainActivity >/dev/null; sleep 6
adb exec-out screencap -p > $T/1-first-screen.png
api -X POST -d '{"shop":"Cheesy Bite","city":"Gujranwala","phone":"03001234567"}' http://127.0.0.1:18765/api/license/trial > $T/trial.json
api -X POST -d '{"username":"admin","password":"Cheesy2026","confirm":"Cheesy2026","shop_name":"Cheesy Bite"}' http://127.0.0.1:18765/api/setup > $T/setup.json
api -X POST -d '{"username":"admin","password":"Cheesy2026"}' http://127.0.0.1:18765/api/login > $T/login.json
CSRF=$(api http://127.0.0.1:18765/api/me | tee $T/me.json | python3 -c 'import sys,json; print(json.load(sys.stdin).get("csrf",""))')
H+=(-H "X-CSRF-Token: $CSRF")
CAT=$(api -X POST -d '{"type":"category","name":"Burgers"}' http://127.0.0.1:18765/api/registration/save | python3 -c 'import sys,json; print(json.load(sys.stdin).get("id",""))')
ITEM=$(api -X POST -d "{\"type\":\"item\",\"name\":\"Zinger Burger\",\"category_id\":$CAT,\"usage\":\"sale\",\"price\":550}" http://127.0.0.1:18765/api/registration/save | python3 -c 'import sys,json; print(json.load(sys.stdin).get("id",""))')
api -X POST -d "{\"order_type\":\"takeaway\",\"lines\":[{\"kind\":\"item\",\"ref_id\":$ITEM,\"qty\":2}],\"pay_now\":{\"method\":\"cash\",\"amount\":1100}}" http://127.0.0.1:18765/api/orders/save > $T/order.json
api http://127.0.0.1:18765/api/dashboard > $T/dashboard.json
api "http://127.0.0.1:18765/api/profit?preset=today" > $T/profit.json
api http://127.0.0.1:18765/api/settings > $T/settings.json
adb shell am start -n pk.wsnex.fooddesk/.MainActivity >/dev/null; sleep 2
adb shell input keyevent 4; sleep 1
adb shell am start -n pk.wsnex.fooddesk/.MainActivity >/dev/null; sleep 6
adb exec-out screencap -p > $T/2-after-setup.png
# Node itself: version, sqlite, https (certificates)
APKDIR=$(adb shell pm path pk.wsnex.fooddesk | head -1 | sed 's/package://; s#/base.apk##' | tr -d '\r')
LIB=$APKDIR/lib/x86_64
adb shell ls -la $LIB > $T/libs.txt 2>&1
unzip -p /tmp/test.apk assets/cert.pem > /tmp/cert.pem && adb push /tmp/cert.pem /data/local/tmp/cert.pem
cat > /tmp/t.js <<'JS'
const { DatabaseSync } = require('node:sqlite');
const db = new DatabaseSync(':memory:'); db.exec('create table t(x)'); db.prepare('insert into t values (?)').run(5);
console.log('node', process.version, process.platform, process.arch, 'sqlite', db.prepare('select x from t').get().x, 'tz', Intl.DateTimeFormat().resolvedOptions().timeZone);
fetch('https://www.google.com/generate_204').then((r) => console.log('https', r.status)).catch((e) => console.log('https ERR', e.message, e.cause && e.cause.code));
JS
adb push /tmp/t.js /data/local/tmp/t.js
adb shell "cd /data/local/tmp && LD_LIBRARY_PATH=$LIB SSL_CERT_FILE=/data/local/tmp/cert.pem TZ=Asia/Karachi $LIB/libfdnode.so t.js" > $T/node.txt 2>&1
adb logcat -d -s FDNode:* AndroidRuntime:E ActivityManager:W > $T/logcat.txt 2>&1
adb logcat -d | grep -i "fooddesk\|FATAL\|linker" | tail -200 > $T/logcat-all.txt 2>&1
echo done
