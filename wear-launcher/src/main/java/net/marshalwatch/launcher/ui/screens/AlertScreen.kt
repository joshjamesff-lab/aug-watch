package net.marshalwatch.launcher.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.AlertKind
import net.marshalwatch.cot.model.AlertRecord
import net.marshalwatch.cot.model.AlertState
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/**
 * S10 Incoming alert takeover. Shows the newest unacked take-over alert (or [focusId] if set by the
 * notification). Ack → :svc pins the sender and navigates to S6. Back = ack + S0 (handled in SquadViewModel.back()).
 */
@Composable
fun AlertScreen(s: LauncherSnapshot?, focusId: String?, send: (UiCommand) -> Unit, onNone: () -> Unit) {
    val p = LocalPalette.current
    val alerts = s?.alerts.orEmpty().filter { it.state == AlertState.ACTIVE && it.kind.takesOver }
    val a = alerts.firstOrNull { it.id == focusId } ?: alerts.maxByOrNull { it.updatedAtMs }
    if (a == null) { androidx.compose.runtime.LaunchedEffect(Unit) { onNone() }; return }
    val self = s?.self?.pos
    RoundColumn {
        Txt(title(a), size = 20.sp, bold = true, color = p.alert)
        Txt(a.fromCallsign, size = 16.sp, bold = true)
        a.text?.takeIf { it.isNotBlank() }?.let { Txt(it.take(60), size = 12.sp, color = p.fg) }
        if (self != null && a.pos != null) {
            Txt("${Geo.formatBearing(Geo.bearingDeg(self, a.pos!!))}  ${Geo.formatDistance(Geo.distanceM(self, a.pos!!))}", size = 16.sp)
        } else Txt("position unknown", size = 12.sp, color = p.fg2)
        Txt("${ageText(((System.currentTimeMillis() - a.createdAtMs) / 1000).toInt())} ago", size = 11.sp, color = p.fg2)
        OutlineButton("ACK", color = p.alert, size = 22.sp) {
            // :svc pins the sender and answers with Navigate(S6 / S5 / S0), Engine.ackAlert.
            send(UiCommand.AckAlert(a.id))
        }
        if (alerts.size > 1) Txt("+${alerts.size - 1} more", size = 11.sp, color = p.fg2)
    }
}

private fun title(a: AlertRecord) = when (a.kind) {
    AlertKind.SOS_911 -> "SOS"
    AlertKind.MAN_DOWN -> "MAN DOWN"
    AlertKind.TROOPS_IN_CONTACT -> "TROOPS IN CONTACT"
    AlertKind.RING_BELL -> "RING THE BELL"
    AlertKind.CEASE_FIRE -> "CEASE FIRE"
    AlertKind.NEED_MEDIC -> "NEED MEDIC"
    AlertKind.NEED_BACKUP -> "NEED BACKUP"
    AlertKind.CHECKIN_REQUEST -> "CHECK-IN REQ"
    AlertKind.HR_ALERT -> "HR ALERT"
    else -> a.kind.name
}
