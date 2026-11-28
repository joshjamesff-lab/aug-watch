package net.marshalwatch.launcher.svc

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import net.marshalwatch.launcher.svc.engine.Cmd

/**
 * Inputs for the profile rules in the engine (lifecycle §5): sticky ACTION_BATTERY_CHANGED, no
 * polling. Also reports "sensors off" and Doze exemption for S8 on each battery tick.
 */
class BatteryGovernor(private val ctx: Context, private val send: (Cmd) -> Unit) {
    private val pm = ctx.getSystemService(PowerManager::class.java)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = report(i)
    }

    fun start() {
        val sticky = ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        sticky?.let(::report)
    }

    private fun report(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (level >= 0) send(Cmd.Battery(level * 100 / scale.coerceAtLeast(1), charging, pm.isPowerSaveMode))
        send(
            Cmd.Health(
                sensorsOff = ctx.checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED,
                dozeExempt = pm.isIgnoringBatteryOptimizations(ctx.packageName),
            ),
        )
    }
}
