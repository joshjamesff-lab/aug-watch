package net.marshalwatch.launcher.ui

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.launcher.ui.theme.LocalPalette

@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 16.sp,
    color: Color = LocalPalette.current.fg,
    bold: Boolean = false,
    align: TextAlign = TextAlign.Center,
) = BasicText(
    text, modifier,
    style = TextStyle(color = color, fontSize = size, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align),
)

/** Outline button, ≥48 dp tall (gloved targets: prefer bigger where layout allows). */
@Composable
fun OutlineButton(
    label: String,
    modifier: Modifier = Modifier,
    color: Color = LocalPalette.current.fg,
    size: TextUnit = 16.sp,
    onClick: () -> Unit,
) = Box(
    modifier
        .heightIn(min = 52.dp)
        .fillMaxWidth()
        .border(2.dp, color, RoundedCornerShape(26.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
) { Txt(label, color = color, size = size, bold = true) }

/** UI-process haptics for touch feedback (svc owns alert/SOS patterns). */
class UiHaptics(ctx: Context) {
    private val v = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
    fun tick() = v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    fun pulse(ms: Long) = v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    fun double() = v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 80, 80), intArrayOf(0, 255, 0, 255), -1))
}
