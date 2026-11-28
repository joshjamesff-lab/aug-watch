package net.marshalwatch.launcher.svc

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import net.marshalwatch.launcher.svc.engine.HapticPattern

/**
 * Pattern table from phase2/button-bindings §3. Must be told apart with no look; inbound SOS is
 * the only pattern longer than 1 s. Uses ALARM usage so it isn't muted like notifications.
 */
class Haptics(ctx: Context) {
    private val vibrator = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
    private val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)

    fun play(p: HapticPattern) {
        val effect = when (p) {
            HapticPattern.TICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            HapticPattern.SOS_ARM_TICK -> one(40)
            HapticPattern.SOS_ARMED -> one(400)
            HapticPattern.SOS_COUNTDOWN_TICK -> one(60)
            HapticPattern.MAN_DOWN_TICK -> one(300)
            HapticPattern.SOS_SENT -> wave(100, 100, 100, 100, 100)
            HapticPattern.SOS_DELIVERED -> one(600)
            HapticPattern.SOS_CANCEL_DONE -> wave(80, 80, 80)
            HapticPattern.INBOUND_SOS -> wave(200, 100, 200, 100, 200, 100, 200, 100, 200)
            HapticPattern.INBOUND_CHAT -> wave(80, 120, 80)
            HapticPattern.LINK_LOST -> VibrationEffect.createWaveform(longArrayOf(0, 250, 150, 60), intArrayOf(0, 120, 0, 255), -1)
            HapticPattern.WAYPOINT_DROPPED -> wave(50, 50, 50)
        }
        vibrator.vibrate(effect, attrs)
    }

    private fun one(ms: Long) = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)

    /** on, off, on, ... at max amplitude. */
    private fun wave(vararg onOff: Long): VibrationEffect {
        val timings = longArrayOf(0) + onOff
        val amps = IntArray(timings.size) { i -> if (i % 2 == 1) 255 else 0 }
        return VibrationEffect.createWaveform(timings, amps, -1)
    }
}
