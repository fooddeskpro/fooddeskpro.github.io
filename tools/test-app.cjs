// Emulator check program (the real FoodDesk is added to the release APK on the release PC, never on GitHub).
// Proves on the device: encrypted program opened with the signature key, sqlite, https, time zone, http server,
// and the app's GPS bridge (window.FoodDeskApp.locate) used for attendance.
const http = require('node:http');
const { DatabaseSync } = require('node:sqlite');
const port = Number((process.argv.find((a) => a.startsWith('--port=')) || '--port=8765').split('=')[1]);
const db = new DatabaseSync(':memory:'); db.exec('create table t(x)'); db.prepare('insert into t values (5)').run();
const d = new Date();
const info = { ok: true, test: true, node: process.version, sqlite: db.prepare('select x from t').get().x, tz: process.env.TZ, local_h: d.getHours(), utc_h: d.getUTCHours(), offset_min: -d.getTimezoneOffset(), key_env_cleared: !process.env.FD_K, loc: [] };
fetch('https://www.gstatic.com/generate_204').then((r) => { info.https = r.status; }).catch((e) => { info.https = String(e.message); });
const PAGE = `<!doctype html><meta name="viewport" content="width=device-width"><body style="font:20px sans-serif;padding:20px"><h2>FoodDesk test</h2><div id="o">GPS…</div><script>
function go(){ if(window.FoodDeskApp&&FoodDeskApp.locate){ window.__fdLoc=function(r){ document.getElementById('o').textContent=JSON.stringify(r); fetch('/loc?d='+encodeURIComponent(JSON.stringify(r))); }; FoodDeskApp.locate(); } else fetch('/loc?d=nobridge'); }
setTimeout(go,2500); setInterval(go,12000);
</script></body>`;
http.createServer((req, res) => {
  if (req.url.startsWith('/loc')) { try { info.loc.push(decodeURIComponent(req.url.split('d=')[1] || '')); } catch { info.loc.push('bad'); } info.loc = info.loc.slice(-5); res.end('ok'); return; }
  if (req.url.startsWith('/status')) { res.setHeader('content-type', 'application/json'); res.end(JSON.stringify(info)); return; }
  res.setHeader('content-type', 'text/html'); res.end(PAGE);
}).listen(port, () => console.log('test app on', port));
