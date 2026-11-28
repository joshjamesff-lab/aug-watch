package net.marshalwatch.launcher.svc

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import net.marshalwatch.launcher.svc.engine.FallLogic

/**
 * Wake-up accelerometer at 25 Hz, batched with maxReportLatency 5 s (≈720 AP wakes/h; SP5 checks
 * this against the 0.3 mA budget; raise to 10–20 s if over, still inside the 30 s stillness window).
 * Needs no runtime permission, so it stays on even when body sensors are revoked.
 */
class FallDetector(ctx: Context, private val log: EventLog, private val onManDown: () -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val logic = FallLogic()
    private var started = false
    var maxReportLatencyUs = 5_000_000

    fun start() {
        if (started) return
        val s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (s == null) { log.append("fall detect: no accelerometer"); return }
        started = sm.registerListener(this, s, 40_000, maxReportLatencyUs)
        log.append("fall detect ${if (started) "on" else "FAILED"} wakeUp=${s.isWakeUpSensor}")
    }

    fun stop() { sm.unregisterListener(this); started = false }

    override fun onSensorChanged(e: SensorEvent) {
        if (logic.onSample(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)) {
            log.append("fall detect: ${logic.lastEvent}")
            onManDown()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
