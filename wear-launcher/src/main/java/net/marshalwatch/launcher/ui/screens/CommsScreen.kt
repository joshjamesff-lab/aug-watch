package net.marshalwatch.launcher.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.model.CannedMessage
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.PendingView
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/** S4 Quick comms: 7 fixed lines. Tap = queue with 3 s undo (CEASE FIRE instant). "Sent" then → S0 after 1.5 s. */
@Composable
fun CommsScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit, onDone: () -> Unit, onOpenChat: () -> Unit) {
    val p = LocalPalette.current
    val pending = s?.pending?.firstOrNull { it.kind == OutKind.CHAT }
    if (pending != null) { UndoPanel(pending, send, onDone); return }
    RoundColumn {
        Txt("COMMS", size = 13.sp, color = p.fg2)
        CannedMessage.entries.forEachIndexed { i, m ->
            OutlineButton(m.wire, color = if (m.raisesAlert != null) p.alert else p.fg) { send(UiCommand.SendCanned(i)) }
        }
        OutlineButton("FULL CHAT ›", color = p.fg2, size = 13.sp, onClick = onOpenChat)
    }
}

/** Shared 3 s undo panel for comms / waypoint / check-in. Disappears from the snapshot when the window closes. */
@Composable
fun UndoPanel(pv: PendingView, send: (UiCommand) -> Unit, onDone: () -> Unit, extra: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pv.outboxId) {
        while (now < pv.undoUntilMs) { delay(100); now = System.currentTimeMillis() }
        delay(1_500); onDone()
    }
    RoundColumn(scroll = false) {
        Txt(pv.label, size = 18.sp, bold = true)
        if (now < pv.undoUntilMs) {
            Txt("Sending in ${((pv.undoUntilMs - now) / 1000 + 1)}", size = 13.sp, color = p.fg2)
            OutlineButton("UNDO", color = p.stale, size = 20.sp) { send(UiCommand.UndoOutbox(pv.outboxId)) }
            extra()
        } else Txt("SENT", size = 16.sp, bold = true, color = p.friend)
    }
}
