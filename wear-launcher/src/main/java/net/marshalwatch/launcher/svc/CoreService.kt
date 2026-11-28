package net.marshalwatch.launcher.svc

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log

/**
 * The foreground service that keeps :svc alive for the shift (lifecycle §2). Type `health`
 * (HR + fall detection); `specialUse` only as a defensive catch. START_STICKY.
 */
class CoreService : Service() {
    private lateinit var graph: CoreGraph

    override fun onCreate() {
        super.onCreate()
        graph = CoreGraph.get(this)
        goForeground()
        isRunning = true
    }

    private fun goForeground() {
        val n = graph.notifier.build(graph.statusLine())
        try {
            startForeground(OngoingNotifier.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        } catch (e: SecurityException) {
            graph.eventLog.append("FGS health refused ($e), falling back to specialUse")
            startForeground(OngoingNotifier.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }
        graph.notifier.attached = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        graph.eventLog.append("CoreService start reason=${intent?.getStringExtra(EXTRA_REASON) ?: "sticky"}")
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        graph.engine.send(net.marshalwatch.launcher.svc.engine.Cmd.PersistNow)
    }

    override fun onDestroy() {
        graph.engine.send(net.marshalwatch.launcher.svc.engine.Cmd.PersistNow)
        graph.notifier.attached = false
        isRunning = false
        graph.eventLog.append("CoreService destroyed")
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_REASON = "reason"

        /** True between onCreate and onDestroy in this process (smoke test 6). */
        @Volatile var isRunning = false
            private set

        /** Idempotent. Background starts rely on the watch4-kit Doze allowlist (lifecycle §2.1). */
        fun start(ctx: Context, reason: String) {
            try {
                ctx.startForegroundService(Intent(ctx, CoreService::class.java).putExtra(EXTRA_REASON, reason))
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w("MW-Core", "FGS start not allowed ($reason): run watch4-kit allowlist", e)
                CoreGraph.peek()?.eventLog?.append("FGS start NOT ALLOWED reason=$reason: not allowlisted")
            } catch (e: IllegalStateException) {
                Log.w("MW-Core", "FGS start failed ($reason)", e)
            }
        }
    }
}
