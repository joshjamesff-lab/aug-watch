package net.marshalwatch.launcher.smoke

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/**
 * Debug-only hooks the UI process calls so cross-process smoke tests can observe it.
 * T7 (double-press Home): SmokeTests writes an "armed" file; the next launcher intent writes the verdict.
 */
object SmokeHooks {
    const val TAG = "MW-SMOKE"

    fun t7Armed(ctx: Context) = File(ctx.filesDir, "smoke-t7.armed")
    fun t7Result(ctx: Context) = File(ctx.filesDir, "smoke-t7.result")

    fun onLaunchIntent(ctx: Context, intent: Intent?, wasResumed: Boolean) {
        val armed = t7Armed(ctx)
        if (!armed.exists()) return
        val armedAt = armed.readText().toLongOrNull() ?: 0L
        val age = System.currentTimeMillis() - armedAt
        if (age > 90_000) { armed.delete(); return }
        val ok = intent?.action == Intent.ACTION_MAIN
        val line = "T7 launch intent action=${intent?.action} cats=${intent?.categories} flags=0x${Integer.toHexString(intent?.flags ?: 0)} " +
            "wasResumed=$wasResumed after ${age}ms"
        Log.i(TAG, line)
        t7Result(ctx).writeText(if (ok) "PASS $line" else "FAIL $line")
        armed.delete()
    }
}
