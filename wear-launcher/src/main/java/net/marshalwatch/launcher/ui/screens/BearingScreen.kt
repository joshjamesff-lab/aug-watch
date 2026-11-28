package net.marshalwatch.launcher.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.rememberHeading
import net.marshalwatch.launcher.ui.theme.LocalPalette

/**
 * S6 Bearing / distance to the pinned target. Big arrow relative to wrist heading (compass live while
 * visible); falls back to north-up with an "N-UP" tag. 60 s idle → S0 (target stays pinned on the S0 rim).
 */
@Composable
fun BearingScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit, onIdle: () -> Unit, interactionKey: Any) {
    val p = LocalPalette.current
    val heading by rememberHeading(enabled = true)
    LaunchedEffect(interactionKey) { delay(60_000); onIdle() }
    val t = s?.target
    if (t == null) {
        RoundColumn {
            Txt("NO TARGET", size = 16.sp, bold = true)
            Txt("Pick a squad member", size = 12.sp, color = p.fg2)
            s?.members?.take(5)?.forEach { m ->
                OutlineButton("${m.callsign} ${Geo.formatDistance(m.distanceM)}", size = 13.sp) { send(UiCommand.PinTarget("MEMBER", m.uid)) }
            }
            s?.waypoints?.filter { !it.cleared }?.take(3)?.forEach { w ->
                OutlineButton("WP ${w.title}", size = 13.sp, color = p.wp) { send(UiCommand.PinTarget("WAYPOINT", w.uid)) }
            }
        }
        return
    }
    val rel = t.bearingDeg?.let { b -> heading?.let { Geo.relativeDeg(b, it.toDouble()) } ?: b }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(150.dp)) {
            if (rel == null) return@Canvas
            rotate(rel.toFloat()) {
                val w = size.width
                val path = Path().apply {
                    moveTo(w / 2, 4f); lineTo(w * 0.80f, w * 0.62f); lineTo(w / 2, w * 0.50f); lineTo(w * 0.20f, w * 0.62f); close()
                }
                drawPath(path, p.wp, style = Stroke(5f))
            }
            drawCircle(p.line, 4f, Offset(size.width / 2, size.height / 2))
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
            Txt(t.label.take(12), size = 14.sp, bold = true, modifier = Modifier.size(width = 140.dp, height = 40.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(Geo.formatDistance(t.distanceM), size = 26.sp, bold = true)
                Txt("${Geo.formatBearing(t.bearingDeg)}  ${ageText(t.ageS)} old" + if (heading == null) "  N-UP" else "", size = 12.sp, color = p.fg2)
                Txt("", size = 18.sp)
            }
        }
    }
}
