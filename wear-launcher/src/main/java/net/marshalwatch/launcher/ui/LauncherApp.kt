package net.marshalwatch.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.launcher.ui.ambient.AmbientScreen
import net.marshalwatch.launcher.ui.dial.DialAction
import net.marshalwatch.launcher.ui.dial.RadialDialScreen
import net.marshalwatch.launcher.ui.screens.AlertScreen
import net.marshalwatch.launcher.ui.screens.BearingScreen
import net.marshalwatch.launcher.ui.screens.BioScreen
import net.marshalwatch.launcher.ui.screens.CheckInScreen
import net.marshalwatch.launcher.ui.screens.CommsScreen
import net.marshalwatch.launcher.ui.screens.SettingsScreen
import net.marshalwatch.launcher.ui.screens.SosBanner
import net.marshalwatch.launcher.ui.screens.SosScreen
import net.marshalwatch.launcher.ui.screens.StatusScreen
import net.marshalwatch.launcher.ui.screens.WaypointScreen
import net.marshalwatch.launcher.ui.squad.SquadView
import net.marshalwatch.launcher.ui.theme.LocalPalette
import net.marshalwatch.launcher.ui.theme.Palette

/** Root composable: palette + state-driven screen switch (no NavHost, no back stack). */
@Composable
fun LauncherApp(vm: SquadViewModel, alertFocus: String?, ambientTick: Long, lowBit: Boolean) {
    val s by vm.snapshot.collectAsState()
    val screen by vm.screen.collectAsState()
    val ambient by vm.ambient.collectAsState()
    val connected by vm.connected.collectAsState()
    val toast by vm.toast.collectAsState()
    val palette = Palette.of(s?.mode)
    var interactions by remember { mutableIntStateOf(0) }
    val send: (UiCommand) -> Unit = { interactions++; vm.send(it) }

    CompositionLocalProvider(LocalPalette provides palette) {
        Box(Modifier.fillMaxSize().background(palette.bg)) {
            if (ambient) { AmbientScreen(s, ambientTick, lowBit); return@Box }
            when (screen) {
                Screen.S0, Screen.WT, Screen.A0 -> SquadView(
                    s, compassOn = s?.profile != PowerProfile.CRITICAL,
                    onCentre = { vm.navigate(Screen.S1) },
                    onMember = { send(UiCommand.PinTarget("MEMBER", it.uid)); vm.navigate(Screen.S6) },
                    onStatus = { vm.navigate(Screen.S8) },
                    onBio = { vm.navigate(Screen.S7) },
                )
                Screen.S1 -> RadialDialScreen(
                    mode = s?.mode ?: DisplayMode.DAY,
                    onAction = { a ->
                        when (a) {
                            DialAction.COMMS -> vm.navigate(Screen.S4)
                            DialAction.WAYPOINT -> vm.navigate(Screen.S3)
                            DialAction.CHECK_IN -> vm.navigate(Screen.S5)
                            DialAction.SQUAD -> vm.navigate(Screen.S6)
                            DialAction.MODE -> { send(UiCommand.SetMode(if (s?.mode == DisplayMode.RED) DisplayMode.DAY else DisplayMode.RED)); vm.navigate(Screen.S0) }
                            DialAction.WEARTAK -> { send(UiCommand.OpenWearTak("main")); vm.navigate(Screen.S0) }
                        }
                    },
                    onSosArmed = { send(UiCommand.SosArmComplete); vm.navigate(Screen.S2) },
                    onIdle = { vm.navigate(vm.home()) },
                )
                Screen.S2 -> SosScreen(s, send)
                Screen.S3 -> WaypointScreen(s, send, onDone = { vm.navigate(if (s?.target != null) Screen.S6 else Screen.S0) })
                Screen.S4 -> CommsScreen(s, send, onDone = { vm.navigate(vm.home()) }, onOpenChat = { send(UiCommand.OpenWearTak("chat")) })
                Screen.S5 -> CheckInScreen(s, send, onDone = { vm.navigate(vm.home()) })
                Screen.S6 -> BearingScreen(s, send, onIdle = { vm.navigate(vm.home()) }, interactionKey = interactions)
                Screen.S7 -> BioScreen(s)
                Screen.S8 -> StatusScreen(s, connected, onSettings = { vm.navigate(Screen.S9) })
                Screen.S9 -> SettingsScreen(s, send)
                Screen.S10 -> AlertScreen(s, alertFocus, send, onNone = { vm.navigate(Screen.S0) })
            }
            if (screen != Screen.S2) SosBanner(s)
            toast?.let { t ->
                LaunchedEffect(t) { delay(2_000); vm.consumeToast() }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { Txt(t, size = 12.sp, color = palette.fg) }
            }
        }
    }
}
