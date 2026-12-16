package pk.wsnex.fooddesk

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/** Tiny HTTP server on 127.0.0.1 that the app's WebView talks to; every request is handed to Net. */
class MiniHttp(private val port: Int) {
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(8)

    @Synchronized fun start() {
        if (server != null && !server!!.isClosed) return
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
        server = s
        Thread {
            while (!s.isClosed) {
                try { val c = s.accept(); pool.execute { serve(c) } } catch (e: Exception) { if (s.isClosed) break }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun readLine(ins: InputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val x = ins.read()
            if (x < 0) return if (b.size() == 0) null else b.toString("UTF-8")
            if (x == '\n'.code) break
            if (x != '\r'.code) b.write(x)
            if (b.size() > 16384) return null
        }
        return b.toString("UTF-8")
    }

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 204 -> "No Content"; 301 -> "Moved Permanently"; 302 -> "Found"; 304 -> "Not Modified"
        400 -> "Bad Request"; 401 -> "Unauthorized"; 402 -> "Payment Required"; 403 -> "Forbidden"; 404 -> "Not Found"
        409 -> "Conflict"; 413 -> "Payload Too Large"; 429 -> "Too Many Requests"; 500 -> "Internal Server Error"; 503 -> "Service Unavailable"
        else -> "Status"
    }

    private fun serve(sock: Socket) {
        try {
            sock.use { c ->
                c.soTimeout = 90000
                val ins = BufferedInputStream(c.getInputStream())
                val line = readLine(ins) ?: return
                val parts = line.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1]
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(ins) ?: return
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                val body = if (len > 0) {
                    val b = ByteArray(len); var r = 0
                    while (r < len) { val n = ins.read(b, r, len - r); if (n < 0) break; r += n }
                    b
                } else null
                val resp = try {
                    Net.request(method, path, headers, body, if (path.startsWith("/api/")) 45000 else 90000)
                } catch (e: Exception) {
                    Resp.html(500, "Error: ${e.message}")
                }
                val out = BufferedOutputStream(c.getOutputStream())
                val sb = StringBuilder("HTTP/1.1 ${resp.status} ${reason(resp.status)}\r\n")
                for ((k, v) in resp.headers) sb.append(k).append(": ").append(v.replace("\r", "").replace("\n", "")).append("\r\n")
                val sendBody = method != "HEAD" && resp.status != 304 && resp.status != 204
                sb.append("Content-Length: ").append(if (sendBody) resp.body.size else 0).append("\r\nConnection: close\r\n\r\n")
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
                if (sendBody) out.write(resp.body)
                out.flush()
            }
        } catch (e: Exception) { /* client went away */ }
    }
}
