@file:OptIn(ExperimentalSerializationApi::class)

package net.marshalwatch.cot.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/** WGS84 decimal degrees. data-contracts §1.1. */
@Serializable
data class GeoPoint(
    @ProtoNumber(1) val lat: Double,
    @ProtoNumber(2) val lon: Double,
    @ProtoNumber(3) val hae: Double? = null,
    @ProtoNumber(4) val ce: Double? = null,
)

/** Where a CoT came from, mapped from WearTAK's `source` string. TODO(verify-on-device): SP4 exact strings. */
@Serializable
enum class Transport {
    @ProtoNumber(0) TAK_SERVER,
    @ProtoNumber(1) SITX,
    @ProtoNumber(2) COMPANION,
    @ProtoNumber(3) MULTICAST,
    @ProtoNumber(4) LOCAL,
    @ProtoNumber(5) UNKNOWN,
    @ProtoNumber(6) PLUGIN,
    ;

    companion object {
        /**
         * WearTAK passes `TakServerCotEnvelope.sourceServerId`. Server ids are free-form, so anything
         * not recognised as one of the named bearers is treated as a TAK server.
         */
        fun fromSource(source: String?): Transport {
            val s = source?.lowercase() ?: return UNKNOWN
            return when {
                s.isBlank() -> UNKNOWN
                s.startsWith("plugin:") -> PLUGIN
                "companion" in s || "ble" in s -> COMPANION
                "sitx" in s -> SITX
                "multicast" in s || "mcast" in s -> MULTICAST
                s == "local" -> LOCAL
                else -> TAK_SERVER
            }
        }
    }
}

/** fresh < 60 s, stale < 5 min, lost >= 5 min [P2 palette §1]. */
@Serializable
enum class Freshness {
    @ProtoNumber(0) FRESH,
    @ProtoNumber(1) STALE,
    @ProtoNumber(2) LOST,
    ;

    companion object {
        const val FRESH_MS = 60_000L
        const val LOST_MS = 5 * 60_000L

        fun of(ageMs: Long): Freshness = when {
            ageMs < FRESH_MS -> FRESH
            ageMs < LOST_MS -> STALE
            else -> LOST
        }
    }
}
