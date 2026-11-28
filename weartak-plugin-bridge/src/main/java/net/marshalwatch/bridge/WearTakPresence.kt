package net.marshalwatch.bridge

import android.content.Context
import android.content.pm.PackageManager

object WearTakPresence {
    fun isInstalled(ctx: Context): Boolean = versionName(ctx) != null

    fun versionName(ctx: Context): String? = try {
        ctx.packageManager.getPackageInfo(SdkKeys.WEARTAK_PACKAGE, 0).versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** "Alive" heuristic: getRunningAppProcesses is restricted, so use "bound recently". */
    fun boundWithinMs(ms: Long): Boolean {
        val at = BridgeHub.counters.value.lastBindAtMs ?: return false
        return System.currentTimeMillis() - at < ms
    }
}
