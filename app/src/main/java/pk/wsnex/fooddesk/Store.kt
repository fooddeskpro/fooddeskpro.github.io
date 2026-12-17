package pk.wsnex.fooddesk

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** What the app remembers: the shop PC's Wi-Fi address, the relay pairing, the session cookie (for notices). */
class Pairing(val name: String, val box: String, val key: String, val relays: List<String>, val lan: List<String>) {
    fun toJson(): String = JSONObject()
        .put("t", "fdm1").put("n", name).put("b", box).put("k", key)
        .put("r", JSONArray(relays)).put("l", JSONArray(lan)).toString()

    companion object {
        fun parse(json: String): Pairing? = try {
            val o = JSONObject(json)
            if (o.optString("t") != "fdm1") null else {
                val r = o.optJSONArray("r") ?: JSONArray()
                val l = o.optJSONArray("l") ?: JSONArray()
                val box = o.getString("b")
                val key = o.getString("k")
                if (!Regex("^[a-z0-9]{16,40}$").matches(box) || key.length < 40) null
                else Pairing(o.optString("n", "FoodDesk"), box, key,
                    (0 until r.length()).map { r.getString(it).trimEnd('/') }.filter { it.startsWith("https://") || it.startsWith("http://") },
                    (0 until l.length()).map { l.getString(it).trimEnd('/') })
            }
        } catch (e: Exception) { null }

        /** "FDM1.<base64url json>" or a fooddesk://pair?c=… link (as shown on the PC: Admin → Mobile app). */
        fun fromCode(text: String): Pairing? {
            val t = text.trim()
            val i = t.indexOf("FDM1.")
            if (i < 0) return null
            val code = t.substring(i + 5).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
            return try { parse(String(Relay.unb64u(code), Charsets.UTF_8)) } catch (e: Exception) { null }
        }
    }
}

class Store(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("fooddesk", Context.MODE_PRIVATE)

    var lan: String?
        get() = p.getString("lan", null)
        set(v) { p.edit().putString("lan", v).apply() }
    var pair: Pairing?
        get() = p.getString("pair", null)?.let { Pairing.parse(it) }
        set(v) { p.edit().putString("pair", v?.toJson()).apply() }
    var cookie: String?
        get() = p.getString("cookie", null)
        set(v) { p.edit().putString("cookie", v).apply() }
    var lastNotice: Long
        get() = p.getLong("last_notice", -1L)
        set(v) { p.edit().putLong("last_notice", v).apply() }
    var lastTransfers: Int
        get() = p.getInt("last_xfer", 0)
        set(v) { p.edit().putInt("last_xfer", v).apply() }

    /** Short random id of this phone (its reply mailbox on the relay). */
    val phoneId: String
        get() {
            p.getString("phone_id", null)?.let { return it }
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val r = SecureRandom()
            val id = (1..10).map { chars[r.nextInt(chars.length)] }.joinToString("")
            p.edit().putString("phone_id", id).apply()
            return id
        }

    /** This phone runs FoodDesk itself (the shop's server). */
    var serverMode: Boolean
        get() = p.getBoolean("server_mode", false)
        set(v) { p.edit().putBoolean("server_mode", v).apply() }
    var askedBattery: Boolean
        get() = p.getBoolean("asked_battery", false)
        set(v) { p.edit().putBoolean("asked_battery", v).apply() }

    val configured: Boolean get() = serverMode || lan != null || pair != null
    fun clear() { p.edit().remove("lan").remove("pair").remove("cookie").remove("last_notice").apply() }
}
