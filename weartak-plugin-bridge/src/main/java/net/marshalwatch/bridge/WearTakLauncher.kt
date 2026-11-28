package net.marshalwatch.bridge

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/** Explicit-component launches into WearTAK (all exported, singleTask, per its manifest @468136c). */
object WearTakLauncher {
    private const val PKG = SdkKeys.WEARTAK_PACKAGE
    private const val P = "$PKG.presentation"

    /**
     * Android 14+ (SDK 34–36) silently drops background startActivity() calls without throwing
     * unless the caller is a foreground Activity or holds SYSTEM_ALERT_WINDOW.
     */
    fun canLaunch(ctx: Context): Boolean = ctx is Activity || Settings.canDrawOverlays(ctx)

    fun openMain(ctx: Context) = start(ctx, "$P.MainActivity")

    /** Tethered SOS path: WearTAK's own SOS screen; the wearer taps once to raise the ATAK emergency (OQ1). */
    fun openSos(ctx: Context) = start(ctx, "$P.SosActivity", Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun openChat(ctx: Context, roomUid: String? = null) = start(ctx, "$P.ChatActivity") {
        roomUid?.let { putExtra("extra_open_room_uid", it) }
    }

    fun openMap(ctx: Context, lat: Double, lon: Double) = start(ctx, "$P.MapActivity") {
        putExtra("bloodhound_focus_lat", lat)
        putExtra("bloodhound_focus_lon", lon) // TODO(verify-on-device): only _lat is a named constant in MapActivity
    }

    fun openBloodhound(ctx: Context, remoteEmergencyUid: String) = start(ctx, "$P.BloodhoundActivity") {
        putExtra("remote_emergency_uid", remoteEmergencyUid)
    }

    fun open(ctx: Context, where: String, lat: Double? = null, lon: Double? = null): Boolean = when (where) {
        "sos" -> openSos(ctx)
        "chat" -> openChat(ctx)
        "map" -> if (lat != null && lon != null) openMap(ctx, lat, lon) else openMain(ctx)
        else -> openMain(ctx)
    }

    fun intentFor(ctx: Context, where: String, lat: Double? = null, lon: Double? = null): Intent? {
        if (!WearTakPresence.isInstalled(ctx)) return null
        return when (where) {
            "sos" -> buildIntent("$P.SosActivity", Intent.FLAG_ACTIVITY_CLEAR_TOP)
            "chat" -> buildIntent("$P.ChatActivity")
            "map" -> if (lat != null && lon != null) {
                buildIntent("$P.MapActivity") {
                    putExtra("bloodhound_focus_lat", lat)
                    putExtra("bloodhound_focus_lon", lon)
                }
            } else {
                buildIntent("$P.MainActivity")
            }
            else -> buildIntent("$P.MainActivity")
        }
    }

    private fun buildIntent(cls: String, extraFlags: Int = 0, extras: Intent.() -> Unit = {}): Intent =
        Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(PKG, cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or extraFlags)
            extras()
        }

    private fun start(ctx: Context, cls: String, extraFlags: Int = 0, extras: Intent.() -> Unit = {}): Boolean {
        if (!WearTakPresence.isInstalled(ctx)) return false
        if (!canLaunch(ctx)) {
            Log.w("MW-Launcher", "BAL blocked for $cls (missing SYSTEM_ALERT_WINDOW appop)")
            return false
        }
        val i = buildIntent(cls, extraFlags, extras)
        return try {
            ctx.startActivity(i); true
        } catch (e: ActivityNotFoundException) {
            Log.w("MW-Launcher", "no $cls", e); false
        } catch (e: SecurityException) {
            // Background activity start blocked: watch4-kit must grant SYSTEM_ALERT_WINDOW appop.
            Log.w("MW-Launcher", "BAL blocked for $cls", e); false
        }
    }
}
