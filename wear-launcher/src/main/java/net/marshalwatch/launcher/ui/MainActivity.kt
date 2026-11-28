package net.marshalwatch.launcher.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.wear.ambient.AmbientLifecycleObserver
import kotlinx.coroutines.launch
import net.marshalwatch.bridge.WearTakLauncher
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.launcher.smoke.SmokeHooks
import net.marshalwatch.launcher.svc.CoreService

/**
 * The soft launcher's single activity (D2: not a HOME replacement). Owns:
 * - FGS lifecycle kick: every start makes sure :svc CoreService is running (it is START_STICKY + boot receiver too).
 * - Ambient via AmbientLifecycleObserver (A0 once a minute).
 * - Back short press = up one level; Back held ≥1.5 s = SOS arm screen (button-bindings §1).
 * - Re-delivered launch intent while foreground = double-press Home (Samsung key binding) → S1/S0 toggle.
 * - Red mode: window brightness floor 0.01 (palette-spec §2).
 */
class MainActivity : ComponentActivity() {
    private val vm: SquadViewModel by viewModels()
    private val handler = Handler(Looper.getMainLooper())
    private var backLongFired = false
    private val backLong = Runnable { backLongFired = true; vm.backLongPress() }
    private val alertFocus = mutableStateOf<String?>(null)
    private val ambientTick = mutableLongStateOf(System.currentTimeMillis())
    private val lowBit = mutableStateOf(false)
    private var resumed = false

    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            lowBit.value = ambientDetails.deviceHasLowBitAmbient
            ambientTick.longValue = System.currentTimeMillis()
            vm.onEnterAmbient()
        }
        override fun onUpdateAmbient() { ambientTick.longValue = System.currentTimeMillis() }
        override fun onExitAmbient() { vm.onExitAmbient() }
    }
    private val ambientObserver by lazy { AmbientLifecycleObserver(this, ambientCallback) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(ambientObserver)
        CoreService.start(this, "ui")
        handleIntent(intent, fresh = true)
        lifecycleScope.launch {
            vm.snapshot.collect { s ->
                val lp = window.attributes
                val want = if (s?.mode == DisplayMode.RED) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                if (lp.screenBrightness != want) { lp.screenBrightness = want; window.attributes = lp }
            }
        }
        lifecycleScope.launch {
            vm.openWearTak.collect { e ->
                WearTakLauncher.open(this@MainActivity, e.where, e.lat, e.lon)
            }
        }
        setContent { LauncherApp(vm, alertFocus.value, ambientTick.longValue, lowBit.value) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, fresh = false)
    }

    private fun handleIntent(i: Intent?, fresh: Boolean) {
        SmokeHooks.onLaunchIntent(this, i, wasResumed = resumed)
        val alertId = i?.getStringExtra(EXTRA_ALERT_ID)
        val screen = i?.getStringExtra(EXTRA_SCREEN)?.let { runCatching { Screen.valueOf(it) }.getOrNull() }
        when {
            alertId != null -> { alertFocus.value = alertId.takeIf { it != "own-sos" }; vm.navigate(if (alertId == "own-sos") Screen.S2 else Screen.S10) }
            screen != null -> vm.navigate(screen)
            // A plain launcher intent arriving while we're already on top = Samsung double-press Home. [SP6]
            !fresh && resumed && i?.action == Intent.ACTION_MAIN -> vm.onHomeDoublePress()
            !fresh -> vm.navigate(vm.home())
        }
    }

    override fun onResume() { super.onResume(); resumed = true; vm.onVisible(true) }
    override fun onPause() { resumed = false; vm.onVisible(false); handler.removeCallbacks(backLong); super.onPause() }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.repeatCount == 0) { backLongFired = false; handler.postDelayed(backLong, BACK_LONG_MS) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handler.removeCallbacks(backLong)
            if (!backLongFired && !vm.back()) moveTaskToBack(true) // S0 + Back → watch face; Ongoing Activity stays
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    companion object {
        const val EXTRA_ALERT_ID = "net.marshalwatch.extra.ALERT_ID"
        const val EXTRA_SCREEN = "net.marshalwatch.extra.SCREEN"
        /** TODO(verify-on-device): One UI Watch may consume a long Back itself (SP6). Fallback is the dial's centre hold. */
        const val BACK_LONG_MS = 1_500L
    }
}
