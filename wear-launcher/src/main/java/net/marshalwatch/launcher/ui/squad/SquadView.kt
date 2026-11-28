package net.marshalwatch.launcher.ui.squad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.Freshness
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.LinkLevel
import net.marshalwatch.cot.model.MemberView
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.rememberHeading
import net.marshalwatch.launcher.ui.theme.LocalPalette
import net.marshalwatch.launcher.ui.theme.Palette
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin

/**
 * S0 Home / Squad radial (phase2/screen-state-machine §1).
 * Self at centre, members on a log-distance ring, heading-up when the compass is live (north-up otherwise).
 * Link ring on the rim; pinned target tick on the rim; alert badge top.
 * Tap centre → S1, tap member dot → S6, tap rim / swipe down → S8, swipe up → S7.
 */
@Composable
fun SquadView(
    s: LauncherSnapshot?,
    compassOn: Boolean,
    onCentre: () -> Unit,
    onMember: (MemberView) -> Unit,
    onStatus: () -> Unit,
    onBio: () -> Unit,
) {
    val p = LocalPalette.current
    val heading by rememberHeading(enabled = compassOn)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val members = s?.members.orEmpty()
    val placed = remember(members, heading, size) { SquadLayout.place(members, heading, size) }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(placed) {
                detectTapGestures { o ->
                    val r = minOf(size.width, size.height) / 2f
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val d = hypot(o.x - cx, o.y - cy)
                    val hitMember = placed.minByOrNull { hypot(it.x - o.x, it.y - o.y) }
                        ?.takeIf { hypot(it.x - o.x, it.y - o.y) < 0.14f * r } // ~7 mm on a 40 mm: glove-friendly
                    when {
                        hitMember != null -> onMember(hitMember.m)
                        d < 0.25f * r -> onCentre()
                        d > 0.88f * r -> onStatus()
                    }
                }
            }
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                    if (total < -60f) onBio() else if (total > 60f) onStatus()
                }) { _, dy -> total += dy }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawLinkRing(p, s?.link?.level ?: LinkLevel.WEARTAK_DOWN, r)
            // range rings at 100 m and 1 km
            listOf(100.0, 1000.0).forEach { drawCircle(p.line, SquadLayout.radiusFor(it) * r, style = Stroke(1.5f)) }
            // self disc (tap target for S1)
            drawCircle(p.fg, 0.10f * r, style = Stroke(3f))
            // north tick when heading-up
            heading?.let { h ->
                val a = Math.toRadians((-90.0 - h))
                drawCircle(p.fg2, 5f, Offset(center.x + (0.80f * r * cos(a)).toFloat(), center.y + (0.80f * r * sin(a)).toFloat()))
            }
            // pinned target tick on the rim
            s?.target?.bearingDeg?.let { b ->
                val a = Math.toRadians(b - (heading ?: 0f) - 90.0)
                val o = Offset(center.x + (0.86f * r * cos(a)).toFloat(), center.y + (0.86f * r * sin(a)).toFloat())
                drawCircle(p.wp, 9f, o, style = Stroke(3f))
            }
            placed.forEach { drawMember(p, it) }
        }
        // member labels (callsign + distance) next to dots
        val density = androidx.compose.ui.platform.LocalDensity.current
        placed.forEach { pm ->
            val label = "${pm.m.callsign.take(6)} ${Geo.formatDistance(pm.m.distanceM)}"
            Txt(
                label, size = 11.sp, color = colourFor(p, pm.m),
                modifier = Modifier.align(Alignment.TopStart).offset(
                    x = with(density) { (pm.x + 12).toDp() },
                    y = with(density) { (pm.y - 8).toDp() },
                ),
            )
        }
        Column(Modifier.align(Alignment.TopCenter).offset(y = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val unacked = s?.alerts?.count { it.state == net.marshalwatch.cot.model.AlertState.ACTIVE && it.kind.takesOver } ?: 0
            if (unacked > 0) Txt("! $unacked", size = 14.sp, bold = true, color = p.alert)
            if (s?.sos != null) Txt("SOS ${s.sos!!.phase}", size = 12.sp, bold = true, color = p.alert)
        }
        Column(Modifier.align(Alignment.BottomCenter).offset(y = (-16).dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val fresh = members.count { it.freshness == Freshness.FRESH }
            Txt("SQD $fresh/${members.size}", size = 13.sp, color = p.fg)
            if (s == null) Txt("LINK ?", size = 12.sp, color = p.stale)
            else if ((s.chatUnread) > 0) Txt("CHAT ${s.chatUnread}", size = 12.sp, color = p.fg2)
        }
    }
}

data class PlacedMember(val m: MemberView, val x: Float, val y: Float)

object SquadLayout {
    /** Log scale: 10 m → 0.25R, 3 km → 0.80R. Unknown distance parks on the 0.80R ring. */
    fun radiusFor(distM: Double?): Float {
        if (distM == null) return 0.80f
        val d = distM.coerceIn(10.0, 3000.0)
        return (0.25 + 0.55 * (ln(d / 10.0) / ln(300.0))).toFloat()
    }

    fun place(members: List<MemberView>, heading: Float?, size: IntSize): List<PlacedMember> {
        if (size == IntSize.Zero) return emptyList()
        val r = minOf(size.width, size.height) / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f
        return members.filter { it.bearingDeg != null }.map { m ->
            val a = Math.toRadians(m.bearingDeg!! - (heading ?: 0f) - 90.0)
            val rr = radiusFor(m.distanceM) * r
            PlacedMember(m, cx + (rr * cos(a)).toFloat(), cy + (rr * sin(a)).toFloat())
        }
    }
}

private fun colourFor(p: Palette, m: MemberView): Color = when {
    m.emergency -> p.alert
    m.freshness == Freshness.FRESH -> p.friend
    m.freshness == Freshness.STALE -> p.stale
    else -> p.lost
}

/** Fresh = filled dot, stale = hollow, lost = ×. Red mode relies on these shapes (palette-spec §2). */
private fun DrawScope.drawMember(p: Palette, pm: PlacedMember) {
    val c = colourFor(p, pm.m)
    val o = Offset(pm.x, pm.y)
    when (pm.m.freshness) {
        Freshness.FRESH -> drawCircle(c, 8f, o)
        Freshness.STALE -> drawCircle(c, 8f, o, style = Stroke(2.5f))
        Freshness.LOST -> {
            drawLine(c, Offset(o.x - 7, o.y - 7), Offset(o.x + 7, o.y + 7), 2.5f)
            drawLine(c, Offset(o.x - 7, o.y + 7), Offset(o.x + 7, o.y - 7), 2.5f)
        }
    }
    if (pm.m.emergency) {
        val t = Path().apply { moveTo(o.x, o.y - 20); lineTo(o.x - 9, o.y - 6); lineTo(o.x + 9, o.y - 6); close() }
        drawPath(t, p.alert, style = Stroke(2.5f))
    }
}

/** Rim ring: solid = OK, dashed = STALE, thin grey = LOST/WearTAK down (shape-coded for Red). */
private fun DrawScope.drawLinkRing(p: Palette, level: LinkLevel, r: Float) {
    val (col, w, dash) = when (level) {
        LinkLevel.OK -> Triple(p.friend, 4f, false)
        LinkLevel.STALE -> Triple(p.stale, 4f, true)
        LinkLevel.LOST, LinkLevel.WEARTAK_DOWN, LinkLevel.PLUGIN_OFF -> Triple(p.lost, 2f, true)
    }
    val rr = r - 4f
    if (!dash) drawCircle(col, rr, style = Stroke(w))
    else for (i in 0 until 36 step 2) drawArc(col, i * 10f, 6f, false, Offset(center.x - rr, center.y - rr), Size(rr * 2, rr * 2), style = Stroke(w))
}
