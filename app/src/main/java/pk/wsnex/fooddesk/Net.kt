package pk.wsnex.fooddesk

import android.os.SystemClock
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class Resp(val status: Int, val headers: List<kotlin.Pair<String, String>>, val body: ByteArray) {
    companion object {
        fun json(status: Int, o: JSONObject) = Resp(status, listOf("Content-Type" to "application/json; charset=utf-8", "Cache-Control" to "no-store"), o.toString().toByteArray(Charsets.UTF_8))
        fun html(status: Int, s: String) = Resp(status, listOf("Content-Type" to "text/html; charset=utf-8", "Cache-Control" to "no-store"), s.toByteArray(Charsets.UTF_8))
    }
}

/**
 * Every request of the app's page goes through here: straight to the shop PC when it answers on the Wi-Fi,
 * otherwise through the internet relay. Login, rights and device approval are done by the PC as usual.
 */
object Net {
    lateinit var store: Store
    @Volatile private var activeLan: String? = null
    @Volatile private var lanOkUntil = 0L
    @Volatile private var lanBadUntil = 0L
    @Volatile private var pairChecked = false
    @Volatile var mode: String = ""   // "wifi" / "internet" / "" (for the little status line)

    private val PASS = setOf("cookie", "x-csrf-token", "content-type", "x-requested-with", "if-none-match", "accept", "user-agent")
    private val KEEP = setOf("content-type", "etag", "cache-control", "content-disposition", "location")

    private fun candidates(): List<String> = (listOfNotNull(store.lan) + (store.pair?.lan ?: emptyList())).map { it.trimEnd('/') }.distinct()

    private fun probe(u: String, ms: Int): Boolean = try {
        val c = URL("$u/api/status").openConnection() as HttpURLConnection
        c.connectTimeout = ms; c.readTimeout = ms; c.useCaches = false
        val ok = c.responseCode == 200
        c.disconnect(); ok
    } catch (e: Exception) { false }

    fun probeOne(u: String): Boolean = probe(u.trimEnd('/'), 3000)

    private fun pickLan(): String? {
        val now = SystemClock.elapsedRealtime()
        activeLan?.let { if (now < lanOkUntil) return it }
        if (now < lanBadUntil) return null
        for (u in candidates()) if (probe(u, 1200)) { activeLan = u; lanOkUntil = now + 20000; return u }
        activeLan = null; lanBadUntil = now + if (store.serverMode) 1500 else 15000
        return null
    }
    private fun lanFailed() { activeLan = null; lanOkUntil = 0; lanBadUntil = SystemClock.elapsedRealtime() + 8000 }

    private fun lanCall(base: String, method: String, path: String, h: Map<String, String>, body: ByteArray?): Resp {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.instanceFollowRedirects = false
            c.connectTimeout = 4000; c.readTimeout = 60000; c.useCaches = false
            for ((k, v) in h) c.setRequestProperty(k, v)
            c.setRequestProperty("Accept-Encoding", "identity")
            if (body != null && method != "GET" && method != "HEAD") {
                c.doOutput = true
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val bytes = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
            val out = mutableListOf<kotlin.Pair<String, String>>()
            for ((k, vs) in c.headerFields) {
                if (k == null) continue
                val lk = k.lowercase()
                if (lk == "set-cookie") vs.forEach { out.add("Set-Cookie" to it) }
                else if (lk in KEEP) out.add(k to vs.joinToString(", "))
            }
            return Resp(code, out, bytes)
        } finally { c.disconnect() }
    }

    private fun relayCall(p: Pairing, method: String, path: String, h: Map<String, String>, body: ByteArray?, timeout: Long): Resp {
        val a = Relay.call(p, store.phoneId, method, path, h, body, timeout)
        val out = mutableListOf<kotlin.Pair<String, String>>()
        for (k in a.headers.keys()) {
            val v = a.headers.get(k)
            if (k == "set-cookie") {
                if (v is org.json.JSONArray) for (i in 0 until v.length()) out.add("Set-Cookie" to v.getString(i)) else out.add("Set-Cookie" to v.toString())
            } else if (k in KEEP) out.add(k to v.toString())
        }
        return Resp(a.status, out, a.body)
    }

    fun request(method: String, path: String, headers: Map<String, String>, body: ByteArray?, timeout: Long = 45000): Resp {
        val h = headers.filterKeys { it in PASS }
        h["cookie"]?.let { if (it.contains("fd_sid=")) store.cookie = it }
        val lan = pickLan()
        if (lan != null) {
            try {
                val r = lanCall(lan, method, path, h, body)
                mode = "wifi"
                if (!pairChecked && path.startsWith("/api/me") && r.status == 200 && h["cookie"] != null) fetchPair(lan, h)
                return r
            } catch (e: IOException) { lanFailed() }
        }
        val p = store.pair ?: return failed(path, "Shop PC tak raasta nahi mila. Dukaan ke Wi-Fi se jur kar dobara koshish karein.")
        return try {
            val r = relayCall(p, method, path, h, body, timeout)
            mode = "internet"
            r
        } catch (e: Exception) {
            failed(path, "Shop PC se raabta nahi ho raha (${e.message}). PC on hai aur internet chal raha hai?")
        }
    }

    /** After a login on the shop Wi-Fi, also save the relay pairing so the app works from outside later. */
    private fun fetchPair(lan: String, h: Map<String, String>) {
        pairChecked = true
        Thread {
            try {
                val r = lanCall(lan, "GET", "/api/mobile/pair-info", h, null)
                if (r.status == 200) Pairing.parse(String(r.body, Charsets.UTF_8))?.let { store.pair = it }
            } catch (e: Exception) { pairChecked = false }
        }.start()
    }

    private fun failed(path: String, msg0: String): Resp {
        if (store.serverMode && !path.startsWith("/api/")) {
            val last = NodeService.lastLine.replace("<", "&lt;").take(160)
            return Resp.html(503, """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="refresh" content="2"><title>FoodDesk</title>
<style>body{font-family:sans-serif;background:#0f1722;color:#e8edf3;padding:28px;line-height:1.5}h2{color:#f5b82e;margin:0 0 8px}small{color:#7c8a9c}</style></head>
<body><h2>FoodDesk Pro shuru ho raha hai…</h2><p>Pehli dafa 20–40 second lag sakte hain.</p><small>$last</small><p><a style="color:#9fc7ff" href="fdapp://setup">Settings</a></p></body></html>""")
        }
        val msg = if (store.serverMode) "FoodDesk abhi shuru ho raha hai – thori der mein dobara koshish karein" else msg0
        return failedPage(path, msg)
    }
    private fun failedPage(path: String, msg: String): Resp =
        if (path.startsWith("/api/")) Resp.json(503, JSONObject().put("error", msg))
        else Resp.html(503, """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>FoodDesk</title>
<style>body{font-family:sans-serif;background:#0f1722;color:#e8edf3;padding:28px;line-height:1.5}h2{color:#f5b82e;margin:0 0 8px}a,button{display:inline-block;margin:10px 8px 0 0;padding:11px 16px;border-radius:9px;border:0;font-size:15px;text-decoration:none}
button{background:#f5b82e;color:#111}a{background:#243244;color:#e8edf3}</style></head><body><h2>FoodDesk Pro</h2><p>${msg.replace("<", "&lt;")}</p>
<button onclick="location.reload()">Dobara koshish</button><a href="fdapp://setup">Connection badlein</a></body></html>""")
}
