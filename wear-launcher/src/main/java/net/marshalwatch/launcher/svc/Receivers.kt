package net.marshalwatch.launcher.svc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import net.marshalwatch.launcher.svc.engine.Cmd

/** BOOT_COMPLETED / MY_PACKAGE_REPLACED → CoreService. A persisted SOS resumes from sos.pb. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CoreGraph.get(context).eventLog.append("boot receiver ${intent.action}")
        CoreService.start(context, intent.action ?: "boot")
    }
}

/** Exact allow-while-idle wake for outbox retries and SOS countdowns in Doze. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val g = CoreGraph.get(context)
        g.effects.onWakeAlarm()
        g.effects.wakelock("mw:alarm", 10_000)
        g.engine.send(Cmd.Tick)
        CoreService.start(context, "alarm")
    }

    companion object { const val ACTION_WAKE = "net.marshalwatch.launcher.WAKE" }
}
