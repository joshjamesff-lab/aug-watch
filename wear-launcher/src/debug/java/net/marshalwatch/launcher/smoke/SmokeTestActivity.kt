package net.marshalwatch.launcher.smoke

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Debug-only runner, in process :svc. Start with:
 *   adb shell am start -n net.marshalwatch.launcher.dev/net.marshalwatch.launcher.smoke.SmokeTestActivity --es tests 1,2,3
 * (no extra = all 8). Results on screen and in `adb logcat -s MW-SMOKE`.
 */
class SmokeTestActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var text: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        text = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 11f; setPadding(36, 40, 36, 60) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(text) })
        val which = intent.getStringExtra("tests")?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: (1..8).toList()
        // T6 needs the screen to go off: don't keep it on for that one.
        if (6 in which) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        scope.launch { SmokeTests(applicationContext) { line -> runOnUiThread { text.append(line + "\n") } }.run(which) }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
