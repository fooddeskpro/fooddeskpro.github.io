package pk.wsnex.fooddesk

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    companion object {
        const val PORT = 47811
        private var http: MiniHttp? = null
        private const val PICK = 41
    }
    private lateinit var store: Store
    private var web: WebView? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var onSetup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(applicationContext)
        Net.store = store
        window.statusBarColor = Color.parseColor("#0f1722")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        NoticeWorker.schedule(applicationContext)
        if (!store.configured && intent?.getStringExtra("fd_mode") == "server") { startServerMode(); return }
        if (store.serverMode) NodeService.start(applicationContext)
        if (intent?.getStringExtra("fd_mode") == "setup") { showSetup(); return }
        if (!handleLink(intent) && !store.configured) showSetup() else if (web == null) startApp()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra("fd_mode") == "setup") { showSetup(); return }
        if (handleLink(intent)) startApp()
    }

    /** fooddesk://pair?c=FDM1.… (link sent from the PC: Admin → Mobile app) */
    private fun handleLink(i: Intent?): Boolean {
        val d = i?.data ?: return false
        if (d.scheme != "fooddesk") return false
        val p = Pairing.fromCode(d.toString())
        if (p == null) { Toast.makeText(this, "Ye link sahi nahi", Toast.LENGTH_LONG).show(); return false }
        store.pair = p
        Toast.makeText(this, "${p.name} se jur gaya", Toast.LENGTH_SHORT).show()
        return true
    }

    /** This phone becomes the shop's server (alone, or the main of P2P branches). */
    private fun startServerMode() {
        store.serverMode = true
        store.lan = "http://127.0.0.1:${NodeService.PORT}"
        NodeService.start(applicationContext)
        if (!store.askedBattery && Build.VERSION.SDK_INT >= 23) {
            store.askedBattery = true
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) { }
        }
        startApp()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showSetup() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
        onSetup = true
        val bg = Color.parseColor("#0f1722")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(28), dp(22), dp(22)); setBackgroundColor(bg) }
        fun label(t: String, size: Float = 15f, bold: Boolean = false, color: String = "#e8edf3") = TextView(this).apply {
            text = t; textSize = size; setTextColor(Color.parseColor(color)); if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(4))
        }
        fun input(hint: String, multi: Boolean = false) = EditText(this).apply {
            this.hint = hint; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#7c8a9c")); textSize = 15f
            setBackgroundColor(Color.parseColor("#1b2636")); setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = if (multi) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            if (multi) { minLines = 3; gravity = Gravity.TOP }
        }
        fun button(t: String, primary: Boolean) = Button(this).apply {
            text = t; isAllCaps = false; textSize = 15f
            setBackgroundColor(Color.parseColor(if (primary) "#f5b82e" else "#243244")); setTextColor(Color.parseColor(if (primary) "#111111" else "#e8edf3"))
        }
        box.addView(label("FoodDesk Pro", 26f, true, "#f5b82e"))
        if (store.configured) {
            val back = button("‹ Wapas FoodDesk mein", false)
            box.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4); bottomMargin = dp(6) })
            back.setOnClickListener { startApp() }
        }
        box.addView(label("Shop ke PC se jorein. Login aur rights wahi hain jo PC par.", 14f, false, "#9fb0c3"))

        box.addView(label("Ye phone hi dukaan ka server", 17f, true))
        box.addView(label("PC ki zaroorat nahi: FoodDesk isi phone par chalega – akeli dukaan, ya P2P mein main (doosri branches is se juri). Doosre phones aur PC isi Wi-Fi par is phone se jur sakte hain. 7 din muft, phir key.", 13f, false, "#9fb0c3"))
        val srvBtn = button(if (store.serverMode) "Server chal raha hai – kholein" else "Is phone par FoodDesk chalayein", true)
        box.addView(srvBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        srvBtn.setOnClickListener { startServerMode() }
        if (store.serverMode) {
            val off = button("Server band karein (sirf doosre PC se jorna hai)", false)
            box.addView(off, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            off.setOnClickListener {
                store.serverMode = false; store.lan = null
                NodeService.stop(applicationContext)
                Toast.makeText(this, "Server band. Data phone mein mehfooz hai – dobara chalane par wapas.", Toast.LENGTH_LONG).show()
                showSetup()
            }
            serverHealth(box, ::label, ::button)
        }

        box.addView(label("Ya: dukaan ke Wi-Fi par PC se jorein", 17f, true).apply { setPadding(0, dp(26), 0, dp(4)) })
        box.addView(label("PC par Admin → Mobile app mein likha address:", 13f, false, "#9fb0c3"))
        val lanIn = input("http://192.168.1.10:8765")
        store.lan?.let { lanIn.setText(it) }
        box.addView(lanIn)
        val lanBtn = button("Wi-Fi se jorein", true)
        box.addView(lanBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        box.addView(label("Kisi bhi jagah se (internet)", 17f, true).apply { setPadding(0, dp(26), 0, dp(4)) })
        box.addView(label("PC se mila pairing code yahan paste karein (ya WhatsApp wala link tap karein):", 13f, false, "#9fb0c3"))
        val codeIn = input("FDM1.…", true)
        box.addView(codeIn)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val paste = button("Paste", false)
        val codeBtn = button("Code se jorein", true)
        row.addView(paste, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        row.addView(codeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val status = label("", 14f, false, "#f5b82e")
        box.addView(status)
        box.addView(label("PC par FoodDesk Pro nahi? fooddeskpro.github.io se lein – 7 din muft. Internet wala jor P2P version mein hai; Wi-Fi par har version chalta hai. Pehli dafa PC par Admin is phone ko approve karega.", 12f, false, "#7c8a9c").apply { setPadding(0, dp(18), 0, 0) })

        paste.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
            codeIn.setText(t)
        }
        lanBtn.setOnClickListener {
            var u = lanIn.text.toString().trim().trimEnd('/')
            if (u.isEmpty()) { status.text = "PC ka address likhein"; return@setOnClickListener }
            if (!u.startsWith("http")) u = "http://$u"
            if (!Regex(":\\d+$").containsMatchIn(u)) u = "$u:8765"
            status.text = "Check kar raha hai…"
            lanBtn.isEnabled = false
            Thread {
                val ok = Net.probeOne(u)
                runOnUiThread {
                    lanBtn.isEnabled = true
                    if (ok) { store.lan = u; startApp() } else status.text = "$u par FoodDesk nahi mila. Phone usi Wi-Fi par hai? Address dobara dekhein."
                }
            }.start()
        }
        codeBtn.setOnClickListener {
            val p = Pairing.fromCode(codeIn.text.toString())
            if (p == null) { status.text = "Code sahi nahi. PC se dobara copy karein (FDM1. se shuru hota hai)."; return@setOnClickListener }
            store.pair = p
            startApp()
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(box) })
    }

    /** Things that can stop the phone server in the background (battery saver, phone maker's app killer, SIM data saver) + internet (P2P) link. */
    private fun serverHealth(box: LinearLayout, label: (String, Float, Boolean, String) -> TextView, button: (String, Boolean) -> Button) {
        fun add(v: View, top: Int = 6) = box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
        val ok = "#5fd38d"; val bad = "#ff6b6b"
        box.addView(label("Server ki sehat", 15f, true, "#e8edf3").apply { setPadding(0, dp(16), 0, dp(2)) })
        box.addView(label(if (NodeService.running) "✓ Server chal raha hai" else "… Server shuru ho raha hai ${NodeService.lastLine.take(80)}", 13f, false, if (NodeService.running) ok else "#f5b82e"))
        // 1) battery optimization
        var batteryOk = true
        if (Build.VERSION.SDK_INT >= 23) {
            batteryOk = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName)
        }
        box.addView(label(if (batteryOk) "✓ Battery: FoodDesk ko rokne ki ijazat nahi (theek)" else "⚠ Battery saver FoodDesk ko band kar sakta hai – screen band hone par orders aur branches ka data ruk jayega", 13f, false, if (batteryOk) ok else bad))
        if (!batteryOk) {
            val b = button("Battery ijazat dein (Allow dabayein)", true)
            add(b)
            b.setOnClickListener {
                try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
                catch (e: Exception) { openAppSettings() }
            }
        }
        // 2) SIM data saver / background data
        var dataOk = true
        if (Build.VERSION.SDK_INT >= 24) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            dataOk = cm.restrictBackgroundStatus != android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }
        box.addView(label(if (dataOk) "✓ Mobile data: background mein chalne ki ijazat" else "⚠ Data Saver ON: SIM data par FoodDesk background mein internet nahi chala sakta", 13f, false, if (dataOk) ok else bad))
        if (!dataOk && Build.VERSION.SDK_INT >= 24) {
            val b = button("Data Saver mein FoodDesk ko ijazat dein", true)
            add(b)
            b.setOnClickListener {
                try { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.parse("package:$packageName"))) }
                catch (e: Exception) { openAppSettings() }
            }
        }
        // 3) phone maker's autostart / app killer (Xiaomi, Oppo, Vivo, Infinix, Tecno, Huawei …)
        val maker = Build.MANUFACTURER.lowercase()
        box.addView(label("${Build.MANUFACTURER} phone: Autostart ON aur Battery \"No restrictions\" zaroor karein, warna phone kuch der baad FoodDesk band kar deta hai.", 12f, false, "#9fb0c3"))
        val a = button("Autostart / battery settings kholein", false)
        add(a)
        a.setOnClickListener { if (!openAutostart(maker)) openAppSettings() }
        // 4) internet (P2P) link
        val net = label("Internet (P2P): dekh raha hai…", 13f, false, "#9fb0c3")
        box.addView(net)
        Thread {
            val t = try {
                val c = java.net.URL("http://127.0.0.1:${NodeService.PORT}/api/p2p/brief").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 3000; c.readTimeout = 5000
                val j = org.json.JSONObject(c.inputStream.bufferedReader().readText())
                val role = j.optString("role")
                val last = j.optLong("last_ok", 0L)
                val ago = if (last > 0) { val m = (System.currentTimeMillis() - last) / 60000; if (m < 1) "abhi" else "$m min pehle" } else "abhi tak nahi"
                val err = j.optString("error")
                when (role) {
                    "main" -> Pair((if (last > 0 && System.currentTimeMillis() - last < 5 * 60000) "✓ " else "⚠ ") + "Internet (P2P main): branches ${j.optInt("branches")} – aakhri rabta $ago" + (if (err.isNotEmpty()) " – $err" else ""), last > 0 && System.currentTimeMillis() - last < 5 * 60000)
                    "branch" -> Pair((if (j.optBoolean("online")) "✓ " else "⚠ ") + "Internet (P2P branch): main se aakhri rabta $ago" + (if (err.isNotEmpty()) " – $err" else ""), j.optBoolean("online"))
                    else -> Pair("Internet (P2P): band – akeli dukaan (P2P key se branches jor sakte hain)", true)
                }
            } catch (e: Exception) { Pair("Internet (P2P): server se jawab nahi (pehle trial / key lagayein)", true) }
            runOnUiThread { net.text = t.first; net.setTextColor(Color.parseColor(if (t.second) ok else bad)) }
        }.start()
    }

    private fun openAppSettings() {
        try { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e: Exception) { }
    }

    /** Phone makers hide "autostart" in their own apps; try the known screens. */
    private fun openAutostart(maker: String): Boolean {
        val list = mutableListOf<Pair<String, String>>()
        when {
            maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") -> list += "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"
            maker.contains("oppo") || maker.contains("realme") || maker.contains("oneplus") -> { list += "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity"; list += "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity"; list += "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity" }
            maker.contains("vivo") || maker.contains("iqoo") -> { list += "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"; list += "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager" }
            maker.contains("infinix") || maker.contains("tecno") || maker.contains("itel") -> list += "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity"
            maker.contains("huawei") || maker.contains("honor") -> list += "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            maker.contains("samsung") -> list += "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity"
        }
        for ((pkg, cls) in list) {
            try { startActivity(Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (e: Exception) { }
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        if (onSetup && web == null) showSetup() // came back from a settings screen: show the new state
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startApp() {
        onSetup = false
        if (http == null) http = MiniHttp(PORT)
        try { http!!.start() } catch (e: Exception) { Toast.makeText(this, "App start: ${e.message}", Toast.LENGTH_LONG).show() }
        web?.let { it.reload(); return }
        CookieManager.getInstance().setAcceptCookie(true)
        val w = WebView(this)
        w.setBackgroundColor(Color.parseColor("#0f1722"))
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setGeolocationEnabled(true)
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "$userAgentString FoodDeskApp/1.12"
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (u.scheme == "fdapp") { showSetup(); return true }
                if (u.host == "127.0.0.1") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
            override fun onPageFinished(view: WebView, url: String) { CookieManager.getInstance().flush() }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) {
                // only our own local page (the FoodDesk screens) may ask
                callback.invoke(origin, origin.startsWith("http://127.0.0.1") || origin.startsWith("http://localhost"), false)
            }
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { startActivityForResult(params.createIntent(), PICK); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        w.addJavascriptInterface(BtBridge(this, w), "FoodDeskApp")
        setContentView(w)
        web = w
        w.loadUrl("http://127.0.0.1:$PORT/")
    }

    @Deprecated("Activity result for the photo picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == PICK) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCb = null
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Back button goes back inside the app")
    override fun onBackPressed() {
        val w = web
        if (w != null && w.canGoBack()) w.goBack() else if (w == null && store.configured) startApp() else super.onBackPressed()
    }

    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }
}
