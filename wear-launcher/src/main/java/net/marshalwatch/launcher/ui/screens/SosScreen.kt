package net.marshalwatch.launcher.ui.screens

import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.SosPath
import net.marshalwatch.cot.model.SosPhase
import net.marshalwatch.cot.model.SosTrigger
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.dial.rememberSosHold
import net.marshalwatch.launcher.ui.theme.LocalPalette

/**
 * S2. All state lives in :svc (SosController); this screen only renders it and sends commands.
 * sos == null → ARM screen (3 s centre hold). COUNTDOWN → big Cancel. QUEUED/SENT/DELIVERED → 2 s hold "Cancel SOS".
 */
@Composable
fun SosScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit) {
    val p = LocalPalette.current
    val sos = s?.sos
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sos?.phase) { while (true) { now = System.currentTimeMillis(); delay(250) } }

    if (sos == null) {
        val hold = rememberSosHold { send(UiCommand.SosArmComplete) }
        HoldDisc(label = if (hold.holding) "${3 - (hold.progress * 3).toInt()}" else "HOLD\nSOS", progress = hold.progress,
            onDown = hold::onDown, onMove = hold::onMove, onUp = hold::onUp, onCancel = { hold.reset() })
        hold.hint?.let { Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) { Txt(it, size = 12.sp, color = p.fg2, modifier = Modifier.height(40.dp)) } }
        return
    }

    when (sos.phase) {
        SosPhase.COUNTDOWN -> {
            val left = (((sos.countdownEndsAtMs ?: now) - now) / 1000L + 1).coerceAtLeast(0)
            // Flash: invert background each second (Red mode: alert-on-black only; never white).
            val flash = (left % 2L) == 0L
            Box(Modifier.fillMaxSize().background(if (flash) p.alert.copy(alpha = 0.25f) else p.bg)) {
                RoundColumn(scroll = false) {
                    Txt(if (sos.trigger == SosTrigger.MAN_DOWN) "MAN DOWN" else "SOS IN", size = 16.sp, bold = true, color = p.alert)
                    Txt("$left", size = 56.sp, bold = true, color = p.alert)
                    OutlineButton("CANCEL", color = p.fg, size = 20.sp) { send(UiCommand.SosCountdownCancel) }
                }
            }
        }
        SosPhase.CANCELLING -> RoundColumn(scroll = false) {
            Txt("CANCELLING", size = 18.sp, bold = true, color = p.stale)
            Txt("Sending cancel…", size = 13.sp, color = p.fg2)
        }
        else -> RoundColumn(scroll = false) {
            val (title, sub) = when (sos.phase) {
                SosPhase.QUEUED -> "SOS QUEUED" to "No link. Retrying" + (sos.nextAttemptAtMs?.let { " in ${((it - now) / 1000).coerceAtLeast(0)}s" } ?: "")
                SosPhase.SENT -> (if (sos.handedOffNoLink) "HANDED TO WEARTAK" else "SOS SENT") to "No ack yet"
                SosPhase.DELIVERED -> "SOS ACKED" to (sos.deliveredBy ?: "CONTROL")
                else -> sos.phase.name to ""
            }
            Txt(title, size = 18.sp, bold = true, color = p.alert)
            Txt(sub, size = 13.sp, color = p.fg)
            Txt(pathsLine(sos.pathsSeenOutbound, sos.pathsAttempted), size = 11.sp, color = p.fg2)
            HoldButton("HOLD 2s: CANCEL SOS", 2_000) { send(UiCommand.SosCancelSent) }
        }
    }
}

private fun pathsLine(seen: Set<SosPath>, tried: Set<SosPath>): String =
    SosPath.entries.joinToString(" ") { pth ->
        val tag = when (pth) { SosPath.RAW_COT -> "COT"; SosPath.CHAT -> "CHAT"; SosPath.WEARTAK_SCREEN -> "WT"; SosPath.ALERT_API -> "ALRT" }
        when (pth) { in seen -> "$tag✓"; in tried -> "$tag…"; else -> "" }
    }.trim()

@OptIn(ExperimentalComposeUiApi::class)
@SuppressLint("ReturnFromAwaitPointerEventScope")
@Composable
private fun HoldDisc(label: String, progress: Float, onDown: (MotionEvent) -> Boolean, onMove: (MotionEvent) -> Unit, onUp: () -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.fillMaxSize().pointerInteropFilter { e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> onDown(e)
                MotionEvent.ACTION_MOVE -> onMove(e)
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> onCancel()
                MotionEvent.ACTION_UP -> onUp()
            }
            true
        },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Canvas(Modifier.size(150.dp)) {
            drawCircle(p.alert, size.minDimension / 2 - 4, style = Stroke(4f))
            if (progress > 0f) drawArc(p.alert, -90f, 360f * progress, false, Offset(6f, 6f), Size(size.width - 12, size.height - 12), style = Stroke(12f))
        }
        Txt(label, size = 22.sp, bold = true, color = p.alert)
    }
}

/** Press-and-hold button: fires after [ms] continuous press; lifting early does nothing. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HoldButton(label: String, ms: Long, onFire: () -> Unit) {
    val p = LocalPalette.current
    var down by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(down) {
        if (!down) { progress = 0f; return@LaunchedEffect }
        val t0 = System.currentTimeMillis()
        while (down) {
            progress = ((System.currentTimeMillis() - t0).toFloat() / ms).coerceAtMost(1f)
            if (progress >= 1f) { down = false; onFire(); break }
            delay(40)
        }
    }
    Box(
        Modifier.fillMaxWidth().height(56.dp).pointerInteropFilter { e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> down = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> down = false
            }
            true
        },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(p.stale, style = Stroke(3f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            if (progress > 0f) drawRoundRect(p.stale.copy(alpha = 0.35f), size = Size(size.width * progress, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }
        Txt(label, size = 13.sp, bold = true, color = p.stale)
    }
}
