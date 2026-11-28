package net.marshalwatch.launcher.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import net.marshalwatch.cot.model.DisplayMode

/**
 * Day / Red tokens, phase2/palette-spec §1–2. Black background everywhere, no gradients.
 * In Red, G = B = 0 and state is carried by shape + motion, not colour ([shapeCodesState]).
 */
data class Palette(
    val bg: Color, val fg: Color, val fg2: Color, val line: Color, val fill: Color, val press: Color,
    val friend: Color, val stale: Color, val lost: Color, val alert: Color, val wp: Color,
    val shapeCodesState: Boolean,
) {
    companion object {
        val Day = Palette(
            bg = Color(0xFF000000), fg = Color(0xFFD9D9D9), fg2 = Color(0xFF8A8A8A), line = Color(0xFF3A3A3A),
            fill = Color(0xFF161616), press = Color(0xFF2E7D32), friend = Color(0xFF3DDC84), stale = Color(0xFFFFB300),
            lost = Color(0xFF6E6E6E), alert = Color(0xFFFF3B30), wp = Color(0xFF4FC3F7), shapeCodesState = false,
        )
        val Red = Palette(
            bg = Color(0xFF000000), fg = Color(0xFFB00000), fg2 = Color(0xFF5A0000), line = Color(0xFF300000),
            fill = Color(0xFF0E0000), press = Color(0xFF600000), friend = Color(0xFFB00000), stale = Color(0xFFB00000),
            lost = Color(0xFF5A0000), alert = Color(0xFFFF0000), wp = Color(0xFFB00000), shapeCodesState = true,
        )

        fun of(mode: DisplayMode?) = if (mode == DisplayMode.RED) Red else Day
    }
}

val LocalPalette = staticCompositionLocalOf { Palette.Day }
