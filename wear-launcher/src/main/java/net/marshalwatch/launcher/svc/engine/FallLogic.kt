package net.marshalwatch.launcher.svc.engine

import kotlin.math.sqrt

/** Thresholds from architecture §4.2 (FallDetector). Tunable after the trial's events.log review. */
data class FallConfig(
    val freeFallG: Double = 0.3,
    val freeFallMinMs: Long = 250,
    val impactG: Double = 2.5,
    val impactWindowMs: Long = 1_000,
    val stillSigmaG: Double = 0.05,
    val stillWindowMs: Long = 30_000,
)

/**
 * Pure fall → impact → stillness state machine. Feed accelerometer samples (m/s², sensor timestamp
 * in ms); returns true exactly once when man-down is suspected. Android wrapper: svc/FallDetector.
 */
class FallLogic(private val cfg: FallConfig = FallConfig()) {
    private enum class Phase { IDLE, FREE_FALL, AWAIT_IMPACT, STILLNESS }
    private var phase = Phase.IDLE
    private var phaseStart = 0L
    private var n = 0
    private var sum = 0.0
    private var sumSq = 0.0
    var lastEvent: String = "idle"
        private set

    fun reset() { phase = Phase.IDLE; n = 0; sum = 0.0; sumSq = 0.0 }

    fun onSample(x: Float, y: Float, z: Float, tMs: Long): Boolean {
        val g = sqrt((x * x + y * y + z * z).toDouble()) / 9.80665
        when (phase) {
            Phase.IDLE -> if (g < cfg.freeFallG) { phase = Phase.FREE_FALL; phaseStart = tMs }
            Phase.FREE_FALL -> when {
                g >= cfg.freeFallG && tMs - phaseStart >= cfg.freeFallMinMs -> { phase = Phase.AWAIT_IMPACT; phaseStart = tMs; if (g > cfg.impactG) startStill(tMs) }
                g >= cfg.freeFallG -> phase = Phase.IDLE // too short: a jolt, not a fall
            }
            Phase.AWAIT_IMPACT -> when {
                g > cfg.impactG -> startStill(tMs)
                tMs - phaseStart > cfg.impactWindowMs -> phase = Phase.IDLE
            }
            Phase.STILLNESS -> {
                n++; sum += g; sumSq += g * g
                if (n > 10) {
                    val mean = sum / n
                    val sigma = sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0))
                    if (sigma > cfg.stillSigmaG * 3) { lastEvent = "moved after impact"; reset(); return false }
                    if (tMs - phaseStart >= cfg.stillWindowMs) {
                        val still = sigma < cfg.stillSigmaG
                        lastEvent = if (still) "MAN DOWN suspected (σ=%.3f g)".format(sigma) else "not still (σ=%.3f g)".format(sigma)
                        reset()
                        return still
                    }
                }
            }
        }
        return false
    }

    private fun startStill(tMs: Long) {
        phase = Phase.STILLNESS; phaseStart = tMs; n = 0; sum = 0.0; sumSq = 0.0
        lastEvent = "impact"
    }
}
