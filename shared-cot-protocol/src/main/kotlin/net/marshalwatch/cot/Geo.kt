package net.marshalwatch.cot

import net.marshalwatch.cot.model.GeoPoint
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Spherical-earth geometry. Good to <0.5% at squad ranges, which is all S0/S6 need. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Initial great-circle bearing from [a] to [b], degrees true, 0..360. */
    fun bearingDeg(a: GeoPoint, b: GeoPoint): Double {
        val φ1 = Math.toRadians(a.lat)
        val φ2 = Math.toRadians(b.lat)
        val Δλ = Math.toRadians(b.lon - a.lon)
        val y = sin(Δλ) * cos(φ2)
        val x = cos(φ1) * sin(φ2) - sin(φ1) * cos(φ2) * cos(Δλ)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Haversine distance in metres. */
    fun distanceM(a: GeoPoint, b: GeoPoint): Double {
        val φ1 = Math.toRadians(a.lat)
        val φ2 = Math.toRadians(b.lat)
        val dφ = φ2 - φ1
        val dλ = Math.toRadians(b.lon - a.lon)
        val h = sin(dφ / 2).let { it * it } + cos(φ1) * cos(φ2) * sin(dλ / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** "45m", "320m", "1.2km", "14km". Fits the 40 mm S0 label width. */
    fun formatDistance(m: Double?): String = when {
        m == null || m.isNaN() -> "--"
        m < 1000 -> "${(m / 5).roundToInt() * 5}m"
        m < 10_000 -> String.format(Locale.ROOT, "%.1fkm", m / 1000)
        else -> "${(m / 1000).roundToInt()}km"
    }

    /** "045°". */
    fun formatBearing(deg: Double?): String =
        if (deg == null || deg.isNaN()) "---°" else String.format(Locale.ROOT, "%03d°", ((deg.roundToInt() % 360) + 360) % 360)

    /** Bearing relative to the wearer's heading, -180..180 (S6 arrow). */
    fun relativeDeg(bearing: Double, heading: Double): Double {
        var r = (bearing - heading) % 360.0
        if (r > 180) r -= 360.0
        if (r < -180) r += 360.0
        return r
    }
}
