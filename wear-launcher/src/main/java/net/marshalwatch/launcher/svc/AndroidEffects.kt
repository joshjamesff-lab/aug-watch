package net.marshalwatch.launcher.svc

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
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
        scheduleRebuzzSafetyNet()
        rebuzz[alertId] = graph.scope.launch {
            var tick = 0
            try {
                while (isActive) {
                    wl.acquire(10 * 60_000L) // renewed each loop while still unacked
                    delay(15_000)
                    graph.haptics.play(HapticPattern.INBOUND_SOS)
                    if (++tick % 4 == 0) scheduleRebuzzSafetyNet()
                }
            } finally {
                if (wl.isHeld) wl.release()
            }
        }
    }

    override fun stopRebuzz(alertId: String) {
        rebuzz.remove(alertId)?.cancel()
        if (rebuzz.isEmpty()) cancelRebuzzSafetyNet()
    }

    private fun rebuzzSafetyPendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        ctx, 2, Intent(ctx, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_WAKE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleRebuzzSafetyNet() {
        val showPi = PendingIntent.getActivity(
            ctx, 3,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            alarms.setAlarmClock(
                AlarmManager.AlarmClockInfo(System.currentTimeMillis() + 60_000L, showPi),
                rebuzzSafetyPendingIntent(),
            )
        }.onFailure { graph.eventLog.append("alarmClock safety net failed: $it") }
    }

    private fun cancelRebuzzSafetyNet() {
        runCatching { alarms.cancel(rebuzzSafetyPendingIntent()) }
    }

    override fun takeOverScreen(alertId: String?) {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_ALERT_ID, alertId ?: "own-sos")
        if (power.isInteractive && Settings.canDrawOverlays(ctx)) {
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

    override fun launchWearTakSos(): Boolean {
        if (graph.uiForeground && graph.listeners.registeredCallbackCount > 0) {
            uiEvent(UiEvent.OpenWearTak("sos"))
            return true
        }
        if (WearTakLauncher.openSos(ctx)) return true
        graph.eventLog.append("WearTAK SOS direct launch blocked (missing SYSTEM_ALERT_WINDOW); posting FSI notification")
        return postWearTakPrompt("sos", title = "Tap for WearTAK SOS", fullScreen = true)
    }

    override fun relaunchWearTak(): Boolean {
        // Prefer direct launch when SYSTEM_ALERT_WINDOW is granted; bounce back to our UI after
        // WearTAK's Application bootstrap has rebound plugins (lifecycle §4.2).
        val uiUp = graph.uiForeground && graph.listeners.registeredCallbackCount > 0
        if (WearTakLauncher.openMain(ctx)) {
            if (uiUp && Settings.canDrawOverlays(ctx)) graph.scope.launch {
                delay(3_000)
                runCatching {
                    ctx.startActivity(
                        Intent(ctx, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }
            return true
        }
        if (uiUp) {
            uiEvent(UiEvent.OpenWearTak("main"))
            return true
        }
        graph.eventLog.append("watchdog: WearTAK relaunch blocked (grant appops SYSTEM_ALERT_WINDOW); posting tap prompt")
        return postWearTakPrompt("main", title = "WearTAK down — tap to restart", fullScreen = false)
    }

    override fun openWearTak(where: String, targetPos: GeoPoint?) {
        if (graph.uiForeground && graph.listeners.registeredCallbackCount > 0) {
            uiEvent(UiEvent.OpenWearTak(where, targetPos?.lat, targetPos?.lon))
            return
        }
        if (!WearTakLauncher.open(ctx, where, targetPos?.lat, targetPos?.lon)) {
            graph.eventLog.append("openWearTak($where) blocked (missing SYSTEM_ALERT_WINDOW); posting tap prompt")
            postWearTakPrompt(where, title = "Open WearTAK", fullScreen = false, targetPos = targetPos)
        }
    }

    private fun postWearTakPrompt(
        where: String,
        title: String,
        fullScreen: Boolean,
        targetPos: GeoPoint? = null,
    ): Boolean {
        val intent = WearTakLauncher.intentFor(ctx, where, targetPos?.lat, targetPos?.lon) ?: return false
        val pi = PendingIntent.getActivity(
            ctx,
            if (where == "sos") 9 else 8,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(if (where == "sos") R.drawable.ic_alert else R.drawable.ic_marshal)
            .setContentTitle(title)
            .setContentIntent(pi)
            .setCategory(if (fullScreen) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
        if (fullScreen) b.setFullScreenIntent(pi, true)
        nm.notify(WEARTAK_LAUNCH_NOTIFICATION_ID, b.build())
        return true
    }

    /** Called when WearTAK's plugin card invokes "Open Launcher" from :svc. BAL-safe on Android 14-16. */
    fun openSelfLauncher() {
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Settings.canDrawOverlays(ctx)) {
            runCatching { ctx.startActivity(intent); return }
                .onFailure { graph.eventLog.append("openSelfLauncher direct launch failed: $it") }
        }
        val pi = PendingIntent.getActivity(
            ctx, 10, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_marshal)
            .setContentTitle("Open Marshal")
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(SELF_LAUNCH_NOTIFICATION_ID, n)
        graph.eventLog.append("openSelfLauncher posted tap notification (missing SYSTEM_ALERT_WINDOW)")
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
        const val WEARTAK_LAUNCH_NOTIFICATION_ID = 43
        const val SELF_LAUNCH_NOTIFICATION_ID = 44
    }
}
