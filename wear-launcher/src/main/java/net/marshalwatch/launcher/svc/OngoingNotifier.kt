package net.marshalwatch.launcher.svc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.launcher.R
import net.marshalwatch.launcher.ui.MainActivity

/** FGS notification + Ongoing Activity chip ("SQD 4/5 · LINK OK"), tap → MainActivity. */
class OngoingNotifier(private val ctx: Context) {
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    @Volatile var attached = false
    private var lastUpdate = 0L

    init {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Launcher running", NotificationManager.IMPORTANCE_LOW))
    }

    private fun tap() = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun build(text: String): Notification {
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_marshal)
            .setContentTitle("Marshal")
            .setContentText(text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(tap())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        OngoingActivity.Builder(ctx, ID, b)
            .setStaticIcon(R.drawable.ic_marshal)
            .setTouchIntent(tap())
            .setStatus(Status.Builder().addTemplate(text).build())
            .build()
            .apply(ctx)
        return b.build()
    }

    /** Rate-limited to once per 30 s unless SOS/alert state changed (cheap, but it's an IPC to SystemUI). */
    fun update(text: String, s: LauncherSnapshot) {
        if (!attached) return
        val now = System.currentTimeMillis()
        val urgent = s.sos != null || s.alerts.isNotEmpty()
        if (!urgent && now - lastUpdate < 30_000) return
        lastUpdate = now
        nm.notify(ID, build(text))
    }

    companion object {
        const val ID = 1
        const val CHANNEL = "mw_ongoing"
    }
}
