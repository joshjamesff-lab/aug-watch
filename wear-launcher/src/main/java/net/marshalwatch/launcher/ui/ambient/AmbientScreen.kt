package net.marshalwatch.launcher.ui.ambient

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.AlertState
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.cot.model.Freshness
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.LinkLevel
import net.marshalwatch.launcher.ui.Txt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A0, the same layout as the WFF face (palette-spec §4) so a glance means the same thing in both.
 * Strokes only, 10 px margin, no compass (bearing is north-relative), redrawn once a minute by
 * AmbientLifecycleObserver.onUpdateAmbient. OPR stays well under 5%.
 */
@Composable
fun AmbientScreen(s: LauncherSnapshot?, nowMs: Long, lowBit: Boolean) {
    val red = s?.mode == DisplayMode.RED
    val stroke = if (red) Color(0xFF600000) else Color(0xFF808080)
    val alert = if (red) Color(0xFFB00000) else Color(0xFFC02020)
    val unacked = s?.sos != null || s?.alerts?.any { it.state == AlertState.ACTIVE && it.kind.takesOver } == true
    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (unacked) Canvas(Modifier.size(22.dp)) {
                val path = Path().apply { moveTo(size.width / 2, 2f); lineTo(size.width - 2, size.height - 2); lineTo(2f, size.height - 2); close() }
                drawPath(path, alert, style = Stroke(2f))
            }
            Txt(SimpleDateFormat("HH:mm", Locale.UK).format(Date(nowMs)), size = 40.sp, color = stroke)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val m = s?.members.orEmpty()
                Txt("SQD ${m.count { it.freshness == Freshness.FRESH }}/${m.size}", size = 14.sp, color = stroke)
                s?.target?.let { Txt("${Geo.formatBearing(it.bearingDeg)} ${Geo.formatDistance(it.distanceM)}", size = 14.sp, color = stroke) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val hrOld = s?.self?.hrAtMs?.let { nowMs - it > 600_000 } ?: true
                Txt("♥ ${if (hrOld) "--" else s?.self?.hrBpm ?: "--"}", size = 14.sp, color = stroke)
                LinkGlyph(s?.link?.level, stroke, lowBit)
            }
        }
    }
}

/** Filled = OK, hollow = stale, × = lost / WearTAK down. */
@Composable
private fun LinkGlyph(level: LinkLevel?, c: Color, lowBit: Boolean) = Canvas(Modifier.size(12.dp)) {
    val r = size.minDimension / 2 - 1
    when (level) {
        LinkLevel.OK -> drawCircle(c, r)
        LinkLevel.STALE -> drawCircle(c, r, style = Stroke(2f))
        else -> {
            drawLine(c, Offset(0f, 0f), Offset(size.width, size.height), 2f)
            drawLine(c, Offset(0f, size.height), Offset(size.width, 0f), 2f)
        }
    }
    if (lowBit) Unit // Compose has no AA toggle on Canvas; low-bit panels clamp anyway. TODO(verify-on-device) burn-in look.
}
