package net.marshalwatch.launcher.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/** S7 Bio: HR now, 5-min trend line, fall-detect armed state. HR comes from our own Health Services consumer. */
@Composable
fun BioScreen(s: LauncherSnapshot?) {
    val p = LocalPalette.current
    val hr = s?.self?.hrBpm
    val ageS = s?.self?.hrAtMs?.let { ((s.atMs - it) / 1000).toInt() }
    RoundColumn(scroll = false) {
        Txt("HEART RATE", size = 12.sp, color = p.fg2)
        Txt(if (hr == null || (ageS ?: 0) > 600) "--" else "♥ $hr", size = 40.sp, bold = true, color = p.fg)
        Txt("${ageText(ageS)} ago", size = 11.sp, color = p.fg2)
        val h = s?.hrHistory.orEmpty()
        if (h.size >= 2) Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val lo = (h.min() - 5).toFloat()
            val hi = (h.max() + 5).toFloat()
            val path = Path()
            h.forEachIndexed { i, v ->
                val x = size.width * i / (h.size - 1)
                val y = size.height * (1 - (v - lo) / (hi - lo))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, p.fg, style = Stroke(2.5f))
            drawLine(p.line, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        }
        Txt(if (s?.fallDetectArmed == true) "FALL DETECT: ARMED" else "FALL DETECT: OFF", size = 12.sp,
            color = if (s?.fallDetectArmed == true) p.friend else p.stale)
    }
}
