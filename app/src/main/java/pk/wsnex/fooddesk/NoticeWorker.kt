package pk.wsnex.fooddesk

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Runs about every 15 minutes even when the app is closed or the phone is locked: asks the shop PC
 * (Wi-Fi or internet) for new alerts / open stock transfers and shows them as notifications.
 */
class NoticeWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    companion object {
        private const val CH = "fooddesk_alerts"
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<NoticeWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("fooddesk_notices", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    override fun doWork(): Result {
        val store = Store(applicationContext)
        Net.store = store
        val cookie = store.cookie ?: return Result.success()
        if (!store.configured) return Result.success()
        return try {
            val since = store.lastNotice
            val r = Net.request("GET", "/api/mobile/notices?since=${if (since < 0) 0 else since}", mapOf("cookie" to cookie, "x-requested-with" to "FoodDesk", "user-agent" to "FoodDeskApp/1.11 (Android; notices)"), null, 40000)
            if (r.status != 200) return Result.success()
            val j = JSONObject(String(r.body, Charsets.UTF_8))
            val items = j.optJSONArray("items")
            val first = since < 0
            if (!first && items != null) {
                for (i in 0 until minOf(items.length(), 8)) {
                    val it = items.getJSONObject(i)
                    showNote(it.optLong("id").toInt(), it.optString("title", "FoodDesk"), it.optString("text"))
                }
            }
            store.lastNotice = j.optLong("last", since)
            val open = j.optInt("transfers_open", 0)
            if (!first && open > store.lastTransfers) showNote(900001, "Stock len-den", "$open len-den par kaam baqi hai")
            store.lastTransfers = open
            Result.success()
        } catch (e: Exception) { Result.success() }
    }

    private fun showNote(id: Int, title: String, text: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "Shop alerts", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(applicationContext, CH)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try { NotificationManagerCompat.from(applicationContext).notify(id, n) } catch (e: SecurityException) { }
    }
}
