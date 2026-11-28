package net.marshalwatch.launcher.smoke

import android.content.Context
import android.content.Intent

/** Release build: smoke hooks compile to nothing. The debug source set has the real ones. */
object SmokeHooks {
    @Suppress("UNUSED_PARAMETER")
    fun onLaunchIntent(ctx: Context, intent: Intent?, wasResumed: Boolean) = Unit
}
