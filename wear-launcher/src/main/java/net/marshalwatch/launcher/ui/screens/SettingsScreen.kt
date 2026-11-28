package net.marshalwatch.launcher.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/**
 * S9 Settings: palette, profile, haptics test, fall-detect, WearTAK plugin settings shortcut.
 * Callsign is WearTAK's (pushed via HostSettingsParcel), so it is shown, not edited, here.
 */
@Composable
fun SettingsScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit) {
    val p = LocalPalette.current
    RoundColumn {
        Txt("SETTINGS", size = 16.sp, bold = true)
        val mode = s?.mode ?: DisplayMode.DAY
        OutlineButton("PALETTE: ${mode.name}") { send(UiCommand.SetMode(if (mode == DisplayMode.DAY) DisplayMode.RED else DisplayMode.DAY)) }
        val prof = s?.profile ?: PowerProfile.PATROL
        // LOW / CRITICAL are battery-governed; the user toggles PATROL ↔ CONTACT only.
        OutlineButton("PROFILE: ${prof.name}") {
            send(UiCommand.SetProfile(if (prof == PowerProfile.CONTACT) PowerProfile.PATROL else PowerProfile.CONTACT))
        }
        val armed = s?.fallDetectArmed ?: true
        OutlineButton("FALL DETECT: ${if (armed) "ON" else "OFF"}", color = if (armed) p.fg else p.stale) { send(UiCommand.SetFallDetect(!armed)) }
        OutlineButton("HAPTICS TEST") { send(UiCommand.HapticsTest) }
        Txt("SOS ack from: ${s?.ackCallsigns?.joinToString() ?: "CONTROL"}", size = 11.sp, color = p.fg2)
        Txt("Callsign ${s?.self?.callsign ?: "--"} (set in WearTAK)", size = 11.sp, color = p.fg2)
        OutlineButton("WEARTAK ›", color = p.fg2, size = 13.sp) { send(UiCommand.OpenWearTak("main")) }
    }
}
