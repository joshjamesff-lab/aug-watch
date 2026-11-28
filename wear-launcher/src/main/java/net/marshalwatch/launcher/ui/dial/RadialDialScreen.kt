package net.marshalwatch.launcher.ui.dial

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.UiHaptics
import net.marshalwatch.launcher.ui.theme.LocalPalette
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Fixed clock positions (muscle memory, never reorder). Index 0 = 12 o'clock, then clockwise. */
enum class DialAction(val label: String) { COMMS("COMMS"), WAYPOINT("WAYPT"), CHECK_IN("CHECK"), SQUAD("SQUAD"), MODE("MODE"), WEARTAK("WEARTAK") }

/** Dial geometry as fractions of R (phase2/radial-quick-actions §1). Pure, unit-testable. */
object DialGeometry {
    const val INNER = 0.38f
    const val MARGIN_PX = 10f
    const val GAP_DEG = 6f

    /** null = outside, -1 = centre SOS, else sector index 0..5 (0 = 12 o'clock). */
    fun hit(x: Float, y: Float, w: Int, h: Int): Int? {
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        val d = hypot(x - cx, y - cy)
        if (d < INNER * r) return -1
        if (d > r) return null // slop: the hit zone runs to the rim
        val deg = ((Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())) + 90 + 360 + 30) % 360).toFloat()
        return (deg / 60).toInt().coerceIn(0, 5)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RadialDialScreen(mode: DisplayMode, onAction: (DialAction) -> Unit, onSosArmed: () -> Unit, onIdle: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val haptics = remember { UiHaptics(ctx) }
    val pxPerMm = ctx.resources.displayMetrics.xdpi / 25.4f
    val hold = rememberSosHold(onSosArmed)
    var size by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
    var pressed by remember { mutableIntStateOf(-2) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // S1 idle 10 s → S0 (never while an SOS hold is in progress).
    LaunchedEffect(lastTouch, hold.holding) {
        if (!hold.holding) { delay(10_000); onIdle() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInteropFilter { e ->
                lastTouch = System.currentTimeMillis()
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val hit = DialGeometry.hit(e.x, e.y, size.width, size.height)
                        pressed = if (e.getTouchMajor(0) > 20 * pxPerMm) -2 else hit ?: -2
                        if (pressed == -1) { if (!hold.onDown(e)) pressed = -2 }
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> { hold.reset("One finger only"); pressed = -2 }
                    MotionEvent.ACTION_MOVE -> if (pressed == -1) hold.onMove(e)
                    MotionEvent.ACTION_UP -> {
                        if (pressed == -1) hold.onUp()
                        else if (pressed >= 0 && DialGeometry.hit(e.x, e.y, size.width, size.height) == pressed) {
                            // accept on touch-up inside the same sector: a gloved user can slide off to abort
                            haptics.tick()
                            onAction(DialAction.entries[pressed])
                        }
                        pressed = -2
                    }
                    MotionEvent.ACTION_CANCEL -> { hold.reset(); pressed = -2 }
                }
                true
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f // DrawScope.size; the outer `size` is an IntSize
            val c = center
            val outer = r - DialGeometry.MARGIN_PX
            val inner = DialGeometry.INNER * r
            val ringW = outer - inner
            val mid = (outer + inner) / 2f
            for (i in 0 until 6) {
                val start = -90f - 30f + i * 60f + DialGeometry.GAP_DEG / 2
                drawArc(
                    color = if (pressed == i) p.press else p.fill,
                    startAngle = start, sweepAngle = 60f - DialGeometry.GAP_DEG, useCenter = false,
                    topLeft = Offset(c.x - mid, c.y - mid), size = Size(mid * 2, mid * 2), style = Stroke(width = ringW),
                )
            }
            // SOS centre disc: outline in alert colour; arc fills during the 3 s hold (1 s per third).
            drawCircle(p.alert.copy(alpha = if (pressed == -1) 1f else 0.85f), radius = inner - 6f, center = c, style = Stroke(width = 4f))
            if (hold.progress > 0f) {
                drawArc(p.alert, -90f, 360f * hold.progress, false, topLeft = Offset(c.x - inner + 2, c.y - inner + 2),
                    size = Size((inner - 2) * 2, (inner - 2) * 2), style = Stroke(width = 10f))
            }
        }
        // Labels at mid-radius
        val density = LocalDensity.current
        if (size != IntSize.Zero) {
            val r = minOf(size.width, size.height) / 2f
            val mid = ((r - DialGeometry.MARGIN_PX) + DialGeometry.INNER * r) / 2f
            DialAction.entries.forEachIndexed { i, a ->
                val ang = Math.toRadians((-90.0 + i * 60.0))
                val label = if (a == DialAction.MODE) (if (mode == DisplayMode.RED) "DAY" else "RED") else a.label
                Txt(
                    label, size = 14.sp, bold = true, color = p.fg,
                    modifier = Modifier.align(Alignment.Center).wrapContentSize()
                        .offset { IntOffset((mid * cos(ang)).roundToInt(), (mid * sin(ang)).roundToInt()) },
                )
            }
        }
        Txt(
            when {
                hold.holding -> "${3 - (hold.progress * 3).toInt()}"
                else -> "SOS"
            },
            size = 22.sp, bold = true, color = p.alert, modifier = Modifier.align(Alignment.Center),
        )
        hold.hint?.let { Txt(it, size = 12.sp, color = p.fg2, modifier = Modifier.align(Alignment.BottomCenter).offset(y = (-6).toDpOffset(density))) }
    }
}

private fun Int.toDpOffset(d: androidx.compose.ui.unit.Density) = with(d) { this@toDpOffset.toDp() }
