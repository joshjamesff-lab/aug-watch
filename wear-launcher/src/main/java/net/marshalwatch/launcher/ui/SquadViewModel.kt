package net.marshalwatch.launcher.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.cot.model.SosPhase
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent

/**
 * The launcher's one ViewModel: snapshot from :svc + state-driven navigation (no back stack,
 * phase2/screen-state-machine §3–4). Home state: own SOS → S2, unacked alert → S10, else S0.
 */
class SquadViewModel(app: Application) : AndroidViewModel(app) {
    val client = CoreClient(app)
    val snapshot: StateFlow<LauncherSnapshot?> = client.snapshot
    val connected = client.connected

    private val _screen = MutableStateFlow(Screen.S0)
    val screen: StateFlow<Screen> = _screen.asStateFlow()
    private val _ambient = MutableStateFlow(false)
    val ambient: StateFlow<Boolean> = _ambient.asStateFlow()
    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    private val _openWearTak = MutableSharedFlow<UiEvent.OpenWearTak>(extraBufferCapacity = 8)
    val openWearTak: SharedFlow<UiEvent.OpenWearTak> = _openWearTak

    private var lastSosActive = false

    init {
        client.bind()
        viewModelScope.launch {
            client.events.collect { e ->
                when (e) {
                    is UiEvent.Navigate -> navigate(e.screen)
                    is UiEvent.Toast -> _toast.value = e.text
                    is UiEvent.OutboxQueued -> Unit // pending list comes in the snapshot
                    is UiEvent.OpenWearTak -> _openWearTak.tryEmit(e)
                }
            }
        }
        viewModelScope.launch {
            snapshot.collect { s ->
                val active = s?.sos != null
                // Own SOS started elsewhere (man-down, restore): jump to S2. Never leave S2 while active.
                if (active && !lastSosActive && _screen.value != Screen.S2) _screen.value = Screen.S2
                if (!active && lastSosActive && _screen.value == Screen.S2) _screen.value = home()
                lastSosActive = active
            }
        }
    }

    fun send(c: UiCommand) = client.send(c)

    fun home(): Screen = snapshot.value?.homeScreen ?: Screen.S0

    fun navigate(s: Screen) {
        val sos = snapshot.value?.sos
        // While an SOS is live, S2 is the only home; other screens stay reachable but S2 shows a banner.
        _screen.value = if (s == Screen.S0 && sos != null) Screen.S2 else s
    }

    /** Back key short press. Returns false when the activity should go to background (S0). */
    fun back(): Boolean {
        val s = snapshot.value
        when (_screen.value) {
            Screen.S0 -> return false
            Screen.S2 -> when (s?.sos?.phase) {
                SosPhase.COUNTDOWN -> send(UiCommand.SosCountdownCancel)
                null -> _screen.value = Screen.S0 // arm screen
                else -> Unit // QUEUED/SENT/DELIVERED/CANCELLING: cancel needs the on-screen 2 s hold
            }
            Screen.S9 -> _screen.value = Screen.S8
            Screen.S10 -> {
                s?.alerts?.firstOrNull { it.kind.takesOver }?.let { send(UiCommand.AckAlert(it.id)) }
                _screen.value = Screen.S0
            }
            else -> _screen.value = home()
        }
        return true
    }

    /** Back held ≥1.5 s: SOS arm screen (still needs the 3 s on-screen hold to fire). */
    fun backLongPress() {
        if (snapshot.value?.sos == null) _screen.value = Screen.S2
    }

    /** Samsung re-delivers our launch intent on double-press Home while we're foreground [P2, SP6]. */
    fun onHomeDoublePress() {
        val h = home()
        _screen.value = when {
            h != Screen.S0 -> h
            _screen.value == Screen.S0 -> Screen.S1
            else -> Screen.S0
        }
    }

    fun onEnterAmbient() {
        _ambient.value = true
        send(UiCommand.UiVisible(visible = true, ambient = true))
    }

    /** One wake = one SA picture: always S0 (or S2/S10), never the last sub-screen. */
    fun onExitAmbient() {
        _ambient.value = false
        _screen.value = home()
        send(UiCommand.UiVisible(visible = true, ambient = false))
    }

    fun onVisible(visible: Boolean) = send(UiCommand.UiVisible(visible, _ambient.value))

    fun consumeToast() { _toast.value = null }

    override fun onCleared() {
        client.unbind()
        super.onCleared()
    }
}
