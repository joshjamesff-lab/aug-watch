package net.marshalwatch.launcher.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.LinkLevel
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/** S8 Status. Settings (S9) sit behind a 2 s hold so they stay out of the way (screen-state-machine S9). */
@Composable
fun StatusScreen(s: LauncherSnapshot?, connected: Boolean, onSettings: () -> Unit) {
    val p = LocalPalette.current
    RoundColumn {
        Txt("STATUS", size = 16.sp, bold = true)
        if (!connected || s == null) { Txt("Core service not bound", size = 13.sp, color = p.stale); return@RoundColumn }
        val l = s.link
        val levelColour = when (l.level) { LinkLevel.OK -> p.friend; LinkLevel.STALE -> p.stale; else -> p.alert }
        Txt("LINK ${l.level}", size = 14.sp, bold = true, color = levelColour)
        Row2("WearTAK", l.weartak.name)
        Row2("TAK server", yn(l.takConnected))
        Row2("CoT feed", yn(l.cotConnected))
        Row2("Last inbound", ageText(l.lastInboundAgeS))
        Row2("Snapshot", ageText(((System.currentTimeMillis() - s.atMs) / 1000).toInt()))
        Row2("Outbox", "${s.outboxDepth}" + if (s.outboxExpired > 0) " (${s.outboxExpired} exp)" else "")
        Row2("Battery", s.self.batteryPct?.let { "$it%" } ?: "--")
        Row2("Profile", s.profile.name)
        Row2("Callsign", s.self.callsign ?: "--")
        val c = s.counters
        if (c.crashLoop) Txt("WEARTAK CRASH LOOP", size = 12.sp, bold = true, color = p.alert)
        if (!c.dozeExempt) Txt("NOT DOZE-EXEMPT", size = 12.sp, color = p.stale)
        if (c.sensorsOff) Txt("SENSORS OFF", size = 12.sp, color = p.stale)
        Txt("drop ${c.droppedInbound}  parse ${c.parseErrors}  death ${c.binderDeaths}  relaunch ${c.weartakRelaunches}", size = 10.sp, color = p.fg2)
        HoldButton("HOLD 2s: SETTINGS", 2_000, onSettings)
    }
}

@Composable
private fun Row2(k: String, v: String) = Txt("$k: $v", size = 12.sp, color = LocalPalette.current.fg)

private fun yn(b: Boolean?) = when (b) { true -> "yes"; false -> "NO"; null -> "?" }
