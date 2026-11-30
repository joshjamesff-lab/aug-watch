package net.marshalwatch.launcher.svc

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.PassiveListenerCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.health.services.client.unregisterMeasureCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.PowerProfile
import java.time.Instant

/**
 * Heart rate via Health Services only, never the Samsung Health SDK (so the debloat can't break it).
 * Passive monitoring (sensor-hub batched) + a 15 s MeasureClient burst every 5 min in PATROL,
 * continuous in CONTACT, passive only in LOW, off in CRITICAL (lifecycle §5.2).
 * Sustained-threshold evaluation is in the engine (D13).
 */
class HrMonitor(private val ctx: Context, private val onSample: (bpm: Int, atMs: Long) -> Unit) {
    private val client by lazy { HealthServices.getClient(ctx) }
    private var job: Job? = null
    private var passiveOn = false
    private var continuous = false

    private val bootInstant: Instant
        get() = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())

    private val passiveCallback = object : PassiveListenerCallback {
        override fun onNewDataPointsReceived(dataPoints: DataPointContainer) = deliver(dataPoints)
    }

    private val measureCallback = object : MeasureCallback {
        override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {
            Log.d(TAG, "HR availability $availability")
        }
        override fun onDataReceived(data: DataPointContainer) = deliver(data)
    }

    private fun deliver(c: DataPointContainer) {
        c.getData(DataType.HEART_RATE_BPM).forEach { p ->
            val bpm = p.value.toInt()
            if (bpm in 25..250) onSample(bpm, p.getTimeInstant(bootInstant).toEpochMilli())
        }
    }

    fun hasPermission(): Boolean {
        val legacy = ctx.checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED
        // WO6 / SDK 36 splits HR out. Under targetSdk 34 the legacy grant should map over [D4, SP6].
        val wo6 = Build.VERSION.SDK_INT >= 36 &&
            ctx.checkSelfPermission("android.permission.health.READ_HEART_RATE") == PackageManager.PERMISSION_GRANTED
        return legacy || wo6
    }

    fun start(scope: CoroutineScope, snapshot: StateFlow<LauncherSnapshot>) {
        if (job != null) return
        job = scope.launch {
            while (true) {
                val profile = snapshot.value.profile
                if (!hasPermission()) { stopAll(); delay(120_000); continue }
                when (profile) {
                    PowerProfile.CRITICAL -> stopAll()
                    PowerProfile.LOW -> { ensurePassive(); stopContinuous() }
                    PowerProfile.CONTACT -> { ensurePassive(); startContinuous() }
                    PowerProfile.PATROL -> { ensurePassive(); stopContinuous(); burst(15_000) }
                }
                // Wake immediately if the user/governor changes power profile (e.g. drops to CRITICAL).
                withTimeoutOrNull(5 * 60_000) { snapshot.first { it.profile != profile } }
            }
        }
    }

    private suspend fun ensurePassive() {
        if (passiveOn) return
        runCatching {
            val cfg = PassiveListenerConfig.builder().setDataTypes(setOf(DataType.HEART_RATE_BPM)).build()
            client.passiveMonitoringClient.setPassiveListenerCallback(cfg, passiveCallback)
            passiveOn = true
        }.onFailure { Log.w(TAG, "passive HR failed", it) }
    }

    private suspend fun burst(ms: Long) {
        if (continuous) return
        var registered = false
        try {
            client.measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, measureCallback)
            registered = true
            delay(ms)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "HR burst failed", e)
        } finally {
            if (registered) {
                withContext(NonCancellable) {
                    runCatching { client.measureClient.unregisterMeasureCallback(DataType.HEART_RATE_BPM, measureCallback) }
                }
            }
        }
    }

    private suspend fun startContinuous() {
        if (continuous) return
        runCatching { client.measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, measureCallback); continuous = true }
    }

    private suspend fun stopContinuous() {
        if (!continuous) return
        runCatching { client.measureClient.unregisterMeasureCallback(DataType.HEART_RATE_BPM, measureCallback) }
        continuous = false
    }

    private suspend fun stopAll() {
        stopContinuous()
        if (passiveOn) runCatching { client.passiveMonitoringClient.clearPassiveListenerCallbackAsync().await() }
        passiveOn = false
    }

    /** Smoke test 5: one-off capability + reading, no Samsung Health involved. */
    suspend fun probe(timeoutMs: Long): Pair<Boolean, Int?> {
        val caps = runCatching { client.measureClient.getCapabilitiesAsync().await() }.getOrNull()
        val supported = caps?.supportedDataTypesMeasure?.contains(DataType.HEART_RATE_BPM) == true
        if (!supported || !hasPermission()) return supported to null
        var got: Int? = null
        val cb = object : MeasureCallback {
            override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {}
            override fun onDataReceived(data: DataPointContainer) {
                data.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value?.toInt()?.takeIf { it > 0 }?.let { got = it }
            }
        }
        client.measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, cb)
        val end = System.currentTimeMillis() + timeoutMs
        while (got == null && System.currentTimeMillis() < end) delay(500)
        runCatching { client.measureClient.unregisterMeasureCallback(DataType.HEART_RATE_BPM, cb) }
        return true to got
    }

    companion object { private const val TAG = "MW-HR" }
}
