package net.marshalwatch.launcher.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Full-screen-intent target. Turns the screen on over the keyguard, forwards to MainActivity
 * with the same extras, and finishes. Kept separate so the FSI never re-creates the main task.
 */
class AlertActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtras(intent)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
