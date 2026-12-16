package pk.wsnex.fooddesk

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Bluetooth (classic SPP) receipt printer, used by the page through window.FoodDeskApp. */
class BtBridge(private val activity: MainActivity, private val web: WebView) {
    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val lock = Any()
    }

    private fun adapter(): BluetoothAdapter? =
        (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @JavascriptInterface fun isApp(): Boolean = true
    @JavascriptInterface fun version(): String = "1.11"

    /** Excel / PDF from the page: saved in Downloads, then opened. */
    @JavascriptInterface
    fun saveFile(name: String, b64: String, mime: String) {
        Thread {
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "FoodDesk" }
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val uri: android.net.Uri
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                        put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/FoodDesk")
                    }
                    uri = activity.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IOException("save")
                    activity.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                } else {
                    val dir = activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir
                    val f = java.io.File(dir, safe)
                    f.writeBytes(bytes)
                    uri = android.net.Uri.fromFile(f)
                }
                activity.runOnUiThread {
                    android.widget.Toast.makeText(activity, "Downloads/FoodDesk mein save: $safe", android.widget.Toast.LENGTH_LONG).show()
                    if (Build.VERSION.SDK_INT >= 29) {
                        try {
                            activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) { }
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread { android.widget.Toast.makeText(activity, "File save nahi hui: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    @JavascriptInterface
    fun btList(): String {
        if (!hasPermission()) {
            activity.runOnUiThread { activity.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 8) }
            return JSONObject().put("error", "Bluetooth ki ijazat dein (abhi pop-up aaya hai), phir dobara dabayein").toString()
        }
        val a = adapter() ?: return JSONObject().put("error", "Is phone mein Bluetooth nahi").toString()
        if (!a.isEnabled) return JSONObject().put("error", "Bluetooth band hai – ON karein").toString()
        val list = JSONArray()
        try {
            for (d in a.bondedDevices ?: emptySet<BluetoothDevice>()) {
                val major = d.bluetoothClass?.majorDeviceClass ?: 0
                list.put(JSONObject().put("name", d.name ?: "").put("address", d.address).put("printer", major == BluetoothClass.Device.Major.IMAGING))
            }
        } catch (e: SecurityException) {
            return JSONObject().put("error", "Bluetooth ki ijazat nahi").toString()
        }
        return JSONObject().put("devices", list).toString()
    }

    /** Sends raw ESC/POS bytes; answers later through window.__fdBt(id, ok, message). */
    @JavascriptInterface
    fun btPrint(address: String, b64: String, cbId: String) {
        Thread {
            var ok = false
            var msg = ""
            try {
                if (!hasPermission()) throw IOException("Bluetooth ki ijazat nahi")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                synchronized(lock) { send(address, bytes) }
                ok = true; msg = "ok"
            } catch (e: Exception) {
                msg = "Printer: ${e.message ?: "nahi chala"}"
            }
            val js = "window.__fdBt && window.__fdBt(${JSONObject.quote(cbId)}, $ok, ${JSONObject.quote(msg)})"
            activity.runOnUiThread { web.evaluateJavascript(js, null) }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun send(address: String, bytes: ByteArray) {
        val a = adapter() ?: throw IOException("Bluetooth nahi")
        if (!a.isEnabled) throw IOException("Bluetooth band hai")
        val dev = a.getRemoteDevice(address)
        try { a.cancelDiscovery() } catch (e: Exception) { }
        var sock: BluetoothSocket? = null
        try {
            var first: BluetoothSocket? = null
            try {
                val s1: BluetoothSocket = dev.createRfcommSocketToServiceRecord(SPP)
                first = s1
                s1.connect()
                sock = s1
            } catch (e: IOException) {
                try { first?.close() } catch (x: Exception) { }
                // some cheap printers only answer on channel 1
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                val second = m.invoke(dev, 1) as BluetoothSocket
                sock = second
                second.connect()
            }
            val out = sock!!.outputStream
            var i = 0
            while (i < bytes.size) {
                val n = minOf(512, bytes.size - i)
                out.write(bytes, i, n)
                out.flush()
                i += n
                Thread.sleep(25)
            }
            Thread.sleep(400)
        } finally {
            try { sock?.close() } catch (e: Exception) { }
        }
    }
}
