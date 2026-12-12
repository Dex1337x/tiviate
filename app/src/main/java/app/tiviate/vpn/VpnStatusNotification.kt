package app.tiviate.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import kotlinx.coroutines.launch

/** Persistent VPN status in Android's notification shade, like the PIA app. */
object VpnStatusNotification {
    private const val CHANNEL = "vivate_vpn_status"
    private const val NOTIFICATION_ID = 2407

    fun show(context: Context, status: PiaVpn.Status) {
        val app = context.applicationContext
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (status.state != PiaVpn.State.ON && status.state != PiaVpn.State.CONNECTING) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "VPN connection", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows when Vivate's Private Internet Access VPN is connected."
                }
            )
        }
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = launch?.let {
            PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val text = when (status.state) {
            PiaVpn.State.CONNECTING -> "Connecting to Private Internet Access…"
            PiaVpn.State.ON -> "Connected" + (status.region?.let { " · $it" } ?: "")
            else -> return
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(app, CHANNEL) else Notification.Builder(app)
        manager.notify(
            NOTIFICATION_ID,
            builder.setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("Vivate VPN")
                .setContentText(text)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pending)
                // Android 14+ lets even ongoing notifications be swiped away: while the VPN is on it comes
                // straight back, so Disconnect is always one pull-down away.
                .setDeleteIntent(
                    PendingIntent.getBroadcast(
                        app, 2, android.content.Intent(app, RepostReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                // Vivate: disconnect straight from the notification, without opening the app.
                .addAction(
                    Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(app, android.R.drawable.ic_menu_close_clear_cancel),
                        "Disconnect",
                        PendingIntent.getBroadcast(
                            app, 1, android.content.Intent(app, DisconnectReceiver::class.java),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ),
                    ).build(),
                )
                .build()
        )
    }
}

/** The notification's Disconnect button. */
class DisconnectReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        val done = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try {
                // Gone at once, even while a connect in progress holds the VPN for a moment.
                manager.cancel(2407)
                // Off until the viewer connects again: no reconnecting on its own.
                runCatching { kotlinx.coroutines.withTimeoutOrNull(8_000) { PiaVpn.disconnect() } }
                manager.cancel(2407)
            } finally {
                done.finish()
            }
        }
    }
}

/** The notification was swiped away: back it comes while the VPN is still on. */
class RepostReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        VpnStatusNotification.show(context, PiaVpn.status.value)
    }
}
