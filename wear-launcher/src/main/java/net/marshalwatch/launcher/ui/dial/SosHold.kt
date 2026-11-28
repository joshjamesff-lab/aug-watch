package net.marshalwatch.launcher.ui.dial

import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import net.marshalwatch.launcher.ui.UiHaptics

/**
 * The 3 s hold guard (phase2/radial-quick-actions §3, guards 2–3):
 * hold ≥3 s continuous; drift >4 mm, lift, a 2nd pointer or a palm-sized contact (>20 mm) resets.
 * Guard 5 (reset on screen-off) is structural: entering ambient disposes this state.
 */
class SosHoldState(private val pxPerMm: Float, private val haptics: UiHaptics, private val onArmed: () -> Unit) {
    var progress by mutableFloatStateOf(0f) // 0..1
        private set
    var holding by mutableStateOf(false)
        private set
    var hint by mutableStateOf<String?>(null)
    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f
    private var ticks = 0

    val holdMs = 3_000L

    fun onDown(e: MotionEvent): Boolean {
        if (e.pointerCount > 1 || e.getTouchMajor(0) > 20 * pxPerMm) { reset("Palm? Use one finger"); return false }
        downAt = System.currentTimeMillis(); downX = e.x; downY = e.y; ticks = 0
        holding = true; hint = null
        return true
    }

    fun onMove(e: MotionEvent) {
        if (!holding) return
        val dx = e.x - downX
        val dy = e.y - downY
        when {
            e.pointerCount > 1 -> reset("One finger only")
            e.getTouchMajor(0) > 20 * pxPerMm -> reset("Palm? Use one finger")
            dx * dx + dy * dy > (4 * pxPerMm) * (4 * pxPerMm) -> reset("Keep still")
        }
    }

    fun onUp() { if (holding) reset("Hold 3 s to send") }

    fun reset(why: String? = null) {
        holding = false; progress = 0f; hint = why
    }

    /** Drive from a LaunchedEffect while holding. */
    suspend fun run() {
        while (holding) {
            val t = System.currentTimeMillis() - downAt
            progress = (t.toFloat() / holdMs).coerceAtMost(1f)
            val tick = (t / 1_000).toInt()
            if (tick > ticks && tick < 3) { ticks = tick; haptics.pulse(40) }
            if (t >= holdMs) {
                holding = false
                progress = 1f
                onArmed()
                return
            }
            delay(50)
        }
    }
}

@Composable
fun rememberSosHold(onArmed: () -> Unit): SosHoldState {
    val ctx = LocalContext.current
    val pxPerMm = ctx.resources.displayMetrics.xdpi / 25.4f
    val state = remember { SosHoldState(pxPerMm, UiHaptics(ctx), onArmed) }
    LaunchedEffect(state.holding) { if (state.holding) state.run() }
    return state
}
