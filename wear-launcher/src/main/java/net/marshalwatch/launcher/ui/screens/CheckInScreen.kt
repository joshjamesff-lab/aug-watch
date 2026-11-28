package net.marshalwatch.launcher.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.OutlineButton
import net.marshalwatch.launcher.ui.Txt
import net.marshalwatch.launcher.ui.theme.LocalPalette

/** S5 Squad check-in: one tap OK (chat "OK" + PLI refresh). Shows who has checked in this round. → S0 after 3 s. */
@Composable
fun CheckInScreen(s: LauncherSnapshot?, send: (UiCommand) -> Unit, onDone: () -> Unit) {
    val p = LocalPalette.current
    val ci = s?.checkIn
    val sent = ci?.selfSentAtMs != null
    if (sent) LaunchedEffect(ci?.selfSentAtMs) { delay(3_000); onDone() }
    RoundColumn {
        Txt(if (ci?.roundOpen == true) "CHECK-IN REQUESTED" else "CHECK-IN", size = 13.sp, color = if (ci?.roundOpen == true) p.alert else p.fg2)
        if (!sent) OutlineButton("OK", color = p.friend, size = 28.sp) { send(UiCommand.CheckIn) }
        else Txt("OK SENT", size = 20.sp, bold = true, color = p.friend)
        val total = s?.members?.size ?: 0
        Txt("${ci?.checkedIn?.size ?: 0}/$total in", size = 14.sp)
        ci?.checkedIn?.take(6)?.forEach { Txt(it, size = 12.sp, color = p.fg2) }
    }
}
