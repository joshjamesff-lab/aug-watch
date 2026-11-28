package net.marshalwatch.launcher.svc

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.marshalwatch.bridge.BridgeHub
import net.marshalwatch.bridge.WearTakLauncher
import net.marshalwatch.cot.model.GeoPoint
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiEvent
import net.marshalwatch.launcher.R
import net.marshalwatch.launcher.svc.engine.Effects
import net.marshalwatch.launcher.svc.engine.HapticPattern
import net.marshalwatch.launcher.svc.engine.WearTakOpener
import net.marshalwatch.launcher.ui.AlertActivity
import net.marshalwatch.launcher.ui.MainActivity

/** Android side of the engine's [Effects]. Called on the engine actor thread: keep it quick. */
class AndroidEffects(private val ctx: Context, private val graph: CoreGraph) : Effects, WearTakOpener {
    private val power = ctx.getSystemService(PowerManager::class.java)
    private val alarms = ctx.getSystemService(AlarmManager::class.java)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val rebuzz = HashMap<String, Job>()
    private var scheduledWakeAt = Long.MAX_VALUE
    private var lastStatusLine = ""

    init {
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // vibration is ours (Haptics), never the channel's
                enableVibration(false)
            },
        )
    }

    override fun haptic(p: HapticPattern) = graph.haptics.play(p)

    /** Wakelocked coroutine, not an alarm: 15 s exact alarms would blow the allow-while-idle quota (lifecycle §2.3). */
    override fun startRebuzz(alertId: String) {
        if (rebuzz.containsKey(alertId)) return
        val wl = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mw:sos-rebuzz")
        rebuzz[alertId] = graph.scope.launch {
            try {
                while (isActive) {
                    wl.acquire(10 * 60_000L) // renewed each loop while still unacked
                    delay(15_000)
                    graph.haptics.play(HapticPattern.INBOUND_SOS)
                }
            } finally {
                if (wl.isHeld) wl.release()
            }
        }
        // TODO(verify-on-device): setAlarmClock() 60 s safety net if the process is killed mid-alert.
    }

    override fun stopRebuzz(alertId: String) { rebuzz.remove(alertId)?.cancel() }

    override fun takeOverScreen(alertId: String?) {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_ALERT_ID, alertId ?: "own-sos")
        if (power.isInteractive) {
            // SYSTEM_ALERT_WINDOW appop (watch4-kit) gives the background-activity-start exemption. SP6.
            runCatching { ctx.startActivity(i); return }.onFailure { graph.eventLog.append("direct takeover blocked: $it") }
        }
        val fsi = PendingIntent.getActivity(
            ctx, 7, Intent(ctx, AlertActivity::class.java).putExtra(MainActivity.EXTRA_ALERT_ID, alertId ?: "own-sos")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(if (alertId == null) "SOS countdown" else "ALERT")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(fsi, true)
            .setAutoCancel(true)
            .build()
        nm.notify(ALERT_NOTIFICATION_ID, n)
    }

    override fun launchWearTakSos(): Boolean = WearTakLauncher.openSos(ctx)

    override fun relaunchWearTak(): Boolean {
        // Our UI is bound (listener registered) only while it is up; if so, come back to it after
        // WearTAK's Application bootstrap has rebound plugins (lifecycle §4.2).
        val uiUp = graph.listeners.registeredCallbackCount > 0
        val ok = WearTakLauncher.openMain(ctx)
        if (ok && uiUp) graph.scope.launch {
            delay(3_000)
            runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        return ok
    }

    override fun openWearTak(where: String, targetPos: GeoPoint?) {
        when (where) {
            "sos" -> WearTakLauncher.openSos(ctx)
            "chat" -> WearTakLauncher.openChat(ctx)
            "map" -> if (targetPos != null) WearTakLauncher.openMap(ctx, targetPos.lat, targetPos.lon) else WearTakLauncher.openMain(ctx)
            else -> WearTakLauncher.openMain(ctx)
        }
    }

    override fun scheduleWake(atMs: Long) {
        val now = System.currentTimeMillis()
        if (atMs >= scheduledWakeAt && scheduledWakeAt > now) return
        scheduledWakeAt = atMs
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_WAKE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // USE_EXACT_ALARM (install-time). Doze-allowlisted apps get the short rate limit [V].
        runCatching { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi) }
            .onFailure { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi) }
    }

    fun onWakeAlarm() { scheduledWakeAt = Long.MAX_VALUE }

    override fun wakelock(tag: String, timeoutMs: Long) {
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).acquire(timeoutMs)
    }

    override fun onSnapshot(s: LauncherSnapshot) {
        graph.complications.onSnapshot(s)
        val line = graph.statusLine()
        if (line != lastStatusLine) {
            lastStatusLine = line
            graph.notifier.update(line, s)
            BridgeHub.refreshPluginCard()
        }
    }

    override fun uiEvent(e: UiEvent) = CoreBinderService.broadcastEvent(graph, e)

    override fun log(line: String) = graph.eventLog.append(line)

    companion object {
        const val CH_ALERT = "mw_alert"
        const val ALERT_NOTIFICATION_ID = 42
    }
}
