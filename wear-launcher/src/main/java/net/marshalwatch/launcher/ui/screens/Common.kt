package net.marshalwatch.launcher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/** Round-safe scrolling column: insets keep text inside the circle's chord (~14% of width). */
@Composable
fun RoundColumn(scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val m = Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 22.dp)
    Column(
        if (scroll) m.verticalScroll(rememberScrollState()) else m,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        content = content,
    )
}

/** SOS banner shown on every non-S2 screen while SOS ≠ IDLE (screen-state-machine §2). */
@Composable
fun SosBanner(s: LauncherSnapshot?) {
    val sos = s?.sos ?: return
    Box(Modifier.fillMaxSize().padding(top = 6.dp), contentAlignment = Alignment.TopCenter) {
        Txt("SOS ${sos.phase}", size = 11.sp, bold = true, color = LocalPalette.current.alert)
    }
}

fun ageText(s: Int?): String = when {
    s == null -> "--"
    s < 60 -> "${s}s"
    s < 3600 -> "${s / 60}m"
    else -> "${s / 3600}h"
}
