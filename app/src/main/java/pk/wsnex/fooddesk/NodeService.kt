package pk.wsnex.fooddesk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.TimeZone

/**
 * "This phone is the shop's server": runs the same FoodDesk Pro program as the PC (Node.js inside the app)
 * as a foreground service, so it keeps answering the other phones / PCs when the screen is off.
 */
class NodeService : Service() {
    companion object {
        const val PORT = 8765
        private const val CH = "fooddesk_server"
        @Volatile var running = false
        @Volatile var lastLine = ""

        fun start(ctx: Context) {
            val i = Intent(ctx, NodeService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, NodeService::class.java)) }
    }

    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startFg()
        try {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FoodDesk:server").apply { setReferenceCounted(false); acquire() }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FoodDesk:wifi").apply { setReferenceCounted(false); acquire() }
        } catch (e: Exception) { Log.w("FDNode", "locks: ${e.message}") }
        Thread { loop() }.apply { isDaemon = true; start() }
        Thread { ipLoop() }.apply { isDaemon = true; start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        stopping = true
        try { proc?.destroy() } catch (e: Exception) { }
        try { wake?.release() } catch (e: Exception) { }
        try { wifi?.release() } catch (e: Exception) { }
        running = false
        super.onDestroy()
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "FoodDesk server", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("FoodDesk Pro chal raha hai")
            .setContentText("Ye phone dukaan ka server hai – band na karein")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
    }

    /** Key for the encrypted program: SHA-256("FDP1|fooddesk-pk.wsnex|" + signing certificate). A re-signed copy gets a wrong key. */
    private fun appKey(): String {
        val cert: ByteArray = if (Build.VERSION.SDK_INT >= 28) {
            val si = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!
            (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory).first().toByteArray()
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures!!.first().toByteArray()
        }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update("FDP1|fooddesk-pk.wsnex|".toByteArray())
        md.update(cert)
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copies the program out of the APK after every install / update. */
    private fun prepare(): File {
        val dir = File(filesDir, "server").apply { mkdirs() }
        val stamp = try { packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString() } catch (e: Exception) { "0" }
        val mark = File(dir, ".stamp")
        val app = File(dir, "app.fdp")
        File(dir, "fooddesk.cjs").delete() // 1.12.0 kept a readable copy here
        if (!app.exists() || !mark.exists() || mark.readText() != stamp) {
            for (name in listOf("app.fdp", "loader.cjs", "cert.pem")) {
                assets.open(name).use { input -> File(dir, "$name.tmp").outputStream().use { input.copyTo(it) } }
                File(dir, "$name.tmp").renameTo(File(dir, name))
            }
            mark.writeText(stamp)
        }
        return dir
    }

    private fun loop() {
        var backoff = 2000L
        while (!stopping) {
            try {
                val dir = prepare()
                val lib = applicationInfo.nativeLibraryDir
                val data = File(filesDir, "data").apply { mkdirs() }
                val cert = File(dir, "cert.pem").absolutePath
                val pb = ProcessBuilder(File(lib, "libfdnode.so").absolutePath, File(dir, "loader.cjs").absolutePath, "--port=$PORT", "--background")
                    .directory(dir).redirectErrorStream(true)
                val env = pb.environment()
                env["LD_LIBRARY_PATH"] = lib
                env["HOME"] = filesDir.absolutePath
                env["TMPDIR"] = cacheDir.absolutePath
                env["FOODDESK_DATA"] = data.absolutePath
                env["FOODDESK_ANDROID_ID"] = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: ""
                env["FOODDESK_LAN_IP_FILE"] = File(filesDir, "lan-ip.txt").absolutePath
                env["SSL_CERT_FILE"] = cert
                env["NODE_EXTRA_CA_CERTS"] = cert
                env["TZ"] = TimeZone.getDefault().id
                env["NODE_OPTIONS"] = "--max-old-space-size=384"
                // the program is stored encrypted; the key comes from this app's own signature
                env["FD_APP"] = File(dir, "app.fdp").absolutePath
                env["FD_K"] = appKey()
                val started = System.currentTimeMillis()
                val p = pb.start()
                proc = p
                running = true
                Log.i("FDNode", "FoodDesk server started")
                p.inputStream.bufferedReader().forEachLine { line -> lastLine = line; Log.i("FDNode", line) }
                val code = p.waitFor()
                running = false
                Log.w("FDNode", "FoodDesk server stopped (exit $code)")
                if (System.currentTimeMillis() - started > 60000) backoff = 2000L
            } catch (e: Exception) {
                running = false
                lastLine = "Start error: ${e.message}"
                Log.e("FDNode", "start failed", e)
            }
            if (stopping) break
            Thread.sleep(backoff)
            backoff = minOf(backoff * 2, 30000L)
        }
    }

    /** Android 11+ hides network addresses from programs, so the app tells FoodDesk its Wi-Fi / hotspot address. */
    private fun ipLoop() {
        val file = File(filesDir, "lan-ip.txt")
        while (!stopping) {
            val ips = linkedSetOf<String>()
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                @Suppress("DEPRECATION")
                for (n in cm.allNetworks) cm.getLinkProperties(n)?.linkAddresses?.forEach { la -> (la.address as? Inet4Address)?.let { if (!it.isLoopbackAddress) ips.add(it.hostAddress ?: "") } }
            } catch (e: Exception) { }
            try {
                val all = NetworkInterface.getNetworkInterfaces()
                if (all != null) for (ni in java.util.Collections.list(all)) for (a in java.util.Collections.list(ni.inetAddresses)) if (a is Inet4Address && !a.isLoopbackAddress) ips.add(a.hostAddress ?: "")
            } catch (e: Exception) { }
            try { file.writeText(ips.filter { it.isNotEmpty() }.joinToString("\n")) } catch (e: Exception) { }
            Thread.sleep(20000)
        }
    }
}
