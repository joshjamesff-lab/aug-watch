package net.marshalwatch.launcher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.WaypointKind
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/**
 * S3 Drop waypoint at my position. One tap on a kind = drop (default RV is the big button).
 * During the 3 s undo the kind can still be changed. After the window → S6 targeting the new waypoint.
 */
@Composable
fun WaypointScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit, onDone: () -> Unit) {
    val p = LocalPalette.current
    val pending = s?.pending?.firstOrNull { it.kind == OutKind.MARKER_PUBLISH }
    if (pending != null) {
        UndoPanel(pending, send, onDone) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                WaypointKind.entries.forEach { k ->
                    OutlineButton(k.label.take(3), Modifier.weight(1f), size = 11.sp) { send(UiCommand.ChangePendingWaypointKind(pending.outboxId, k)) }
                }
            }
        }
        return
    }
    RoundColumn {
        Txt("WP AT MY POSITION", size = 13.sp, color = p.fg2)
        if (s?.self?.pos == null) Txt("No fix: WearTAK will use its own", size = 11.sp, color = p.stale)
        OutlineButton("DROP RV", color = p.friend, size = 20.sp) { send(UiCommand.DropWaypoint(WaypointKind.RV)) }
        OutlineButton("HAZARD", color = p.alert) { send(UiCommand.DropWaypoint(WaypointKind.HAZARD)) }
        OutlineButton("CASUALTY", color = p.stale) { send(UiCommand.DropWaypoint(WaypointKind.CASUALTY)) }
        OutlineButton("OBJECTIVE", color = p.wp) { send(UiCommand.DropWaypoint(WaypointKind.OBJECTIVE)) }
    }
}
