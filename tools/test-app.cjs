// Emulator check program (the real FoodDesk is added to the release APK on the release PC, never on GitHub).
// Proves on the device: encrypted program opened with the signature key, sqlite, https, time zone, http server.
const http = require('node:http');
const { DatabaseSync } = require('node:sqlite');
const port = Number((process.argv.find((a) => a.startsWith('--port=')) || '--port=8765').split('=')[1]);
const db = new DatabaseSync(':memory:'); db.exec('create table t(x)'); db.prepare('insert into t values (5)').run();
const d = new Date();
const info = { ok: true, test: true, node: process.version, sqlite: db.prepare('select x from t').get().x, tz: process.env.TZ, local_h: d.getHours(), utc_h: d.getUTCHours(), offset_min: -d.getTimezoneOffset(), key_env_cleared: !process.env.FD_K };
fetch('https://www.gstatic.com/generate_204').then((r) => { info.https = r.status; }).catch((e) => { info.https = String(e.message); });
http.createServer((req, res) => { res.setHeader('content-type', 'application/json'); res.end(JSON.stringify(info)); }).listen(port, () => console.log('test app on', port));
