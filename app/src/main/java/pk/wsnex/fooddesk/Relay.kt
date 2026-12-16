package pk.wsnex.fooddesk

import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The phone side of the FoodDesk relay (same format as the PC, src/server/relay.js):
 * message = { f: sender, n: iv, c: AES-256-GCM(rawDeflate(json)) + tag, t: time }, AAD = "box|id|sender",
 * stored at <relay>/m/<box>/<id>.json. Requests go to the PC's mobile mailbox, answers come back
 * (possibly in several parts) to "<box>r<phoneId>".
 */
object Relay {
    private val rnd = SecureRandom()

    fun b64u(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    fun unb64u(s: String): ByteArray {
        var t = s.trim()
        while (t.length % 4 != 0) t += "="
        return Base64.decode(t, Base64.URL_SAFE or Base64.NO_WRAP)
    }
    private fun hex(b: ByteArray) = b.joinToString("") { String.format("%02x", it) }
    fun msgId(): String {
        val t = java.lang.Long.toString(System.currentTimeMillis(), 36).padStart(9, '0')
        val r = ByteArray(6).also { rnd.nextBytes(it) }
        return "$t-${hex(r)}"
    }

    private fun deflateRaw(b: ByteArray): ByteArray {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        d.setInput(b); d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (!d.finished()) { val n = d.deflate(buf); out.write(buf, 0, n) }
        d.end()
        return out.toByteArray()
    }
    private fun inflateRaw(b: ByteArray): ByteArray {
        val i = Inflater(true)
        i.setInput(b + byteArrayOf(0)) // "nowrap" needs one extra dummy byte
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (!i.finished()) {
            val n = i.inflate(buf)
            if (n == 0 && (i.needsInput() || i.needsDictionary())) break
            out.write(buf, 0, n)
        }
        i.end()
        return out.toByteArray()
    }

    fun seal(keyB64: String, box: String, id: String, from: String, payload: JSONObject): JSONObject {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(unb64u(keyB64), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD("$box|$id|$from".toByteArray(Charsets.UTF_8))
        val body = c.doFinal(deflateRaw(payload.toString().toByteArray(Charsets.UTF_8)))
        return JSONObject().put("f", from).put("n", b64u(iv)).put("c", b64u(body)).put("t", System.currentTimeMillis())
    }
    fun open(keyB64: String, box: String, id: String, env: JSONObject): JSONObject {
        val raw = unb64u(env.getString("c"))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(unb64u(keyB64), "AES"), GCMParameterSpec(128, unb64u(env.getString("n"))))
        c.updateAAD("$box|$id|${env.getString("f")}".toByteArray(Charsets.UTF_8))
        return JSONObject(String(inflateRaw(c.doFinal(raw)), Charsets.UTF_8))
    }

    private fun http(method: String, url: String, body: String? = null, timeout: Int = 15000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeout; c.readTimeout = timeout
            c.useCaches = false
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            if (code >= 400) throw IOException("relay $code")
            return text
        } finally { c.disconnect() }
    }

    // ---- answers: one reader per reply mailbox hands each part to the request waiting for it
    private class Waiter { val parts = ConcurrentHashMap<Int, String>(); @Volatile var head: JSONObject? = null; @Volatile var total = 0; val done = CountDownLatch(1) }
    private val waiting = ConcurrentHashMap<String, Waiter>()
    @Volatile private var reader: Thread? = null

    private fun startReader(pair: Pairing, phoneId: String) {
        synchronized(this) {
            if (reader?.isAlive == true) return
            val rbox = "${pair.box}r$phoneId"
            reader = Thread {
                var idle = 0
                var round = 0
                while (idle < 40) {
                    if (waiting.isEmpty()) { idle++; Thread.sleep(250); continue }
                    idle = 0; round++
                    val urls = if (round % 4 == 0) pair.relays else pair.relays.take(1)
                    for (u in urls) {
                        try {
                            val text = http("GET", "$u/m/$rbox.json?orderBy=%22\$key%22&limitToFirst=50")
                            if (text == "null" || text.isBlank()) continue
                            val all = JSONObject(text)
                            for (id in all.keys()) {
                                val env = all.optJSONObject(id) ?: continue
                                try { http("DELETE", "$u/m/$rbox/$id.json") } catch (e: Exception) { }
                                val m = try { open(pair.key, rbox, id, env) } catch (e: Exception) { continue }
                                val w = waiting[m.optString("rid")] ?: continue
                                val i = m.optInt("i", 0)
                                w.parts[i] = m.optString("b", "")
                                if (i == 0) w.head = m
                                w.total = m.optInt("n", 1)
                                if (w.head != null && w.parts.size >= w.total) w.done.countDown()
                            }
                        } catch (e: Exception) { /* try again */ }
                    }
                    Thread.sleep(250)
                }
                synchronized(this) { reader = null }
            }.apply { isDaemon = true; start() }
        }
    }

    class Answer(val status: Int, val headers: JSONObject, val body: ByteArray)

    /** One HTTP request to the shop PC through the relay. */
    fun call(pair: Pairing, phoneId: String, method: String, path: String, headers: Map<String, String>, body: ByteArray?, timeoutMs: Long): Answer {
        if (pair.relays.isEmpty()) throw IOException("no relay")
        val rid = hex(ByteArray(8).also { rnd.nextBytes(it) })
        val h = JSONObject()
        for ((k, v) in headers) h.put(k, v)
        val payload = JSONObject().put("rid", rid).put("p", phoneId).put("t", System.currentTimeMillis())
            .put("m", method).put("u", path).put("h", h)
            .put("b", if (body != null && body.isNotEmpty()) Base64.encodeToString(body, Base64.NO_WRAP) else "")
        val w = Waiter()
        waiting[rid] = w
        try {
            var sent = false
            var last: Exception? = null
            for (u in pair.relays) {
                val id = msgId()
                try { http("PUT", "$u/m/${pair.box}/$id.json", seal(pair.key, pair.box, id, phoneId, payload).toString()); sent = true; break } catch (e: Exception) { last = e }
            }
            if (!sent) throw IOException(last?.message ?: "relay")
            startReader(pair, phoneId)
            if (!w.done.await(timeoutMs, TimeUnit.MILLISECONDS)) throw IOException("PC ne jawab nahi diya (PC band ya internet nahi)")
            val head = w.head!!
            val b64 = (0 until w.total).joinToString("") { w.parts[it] ?: "" }
            return Answer(head.optInt("s", 502), head.optJSONObject("h") ?: JSONObject(), Base64.decode(b64, Base64.DEFAULT))
        } finally { waiting.remove(rid) }
    }
}
