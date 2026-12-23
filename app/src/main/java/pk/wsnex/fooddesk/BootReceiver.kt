package pk.wsnex.fooddesk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Phone restarted: start the shop server again (when this phone is the server). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != "android.intent.action.MY_PACKAGE_REPLACED") return
        if (Store(ctx.applicationContext).serverMode) try { NodeService.start(ctx.applicationContext) } catch (e: Exception) { }
    }
}
