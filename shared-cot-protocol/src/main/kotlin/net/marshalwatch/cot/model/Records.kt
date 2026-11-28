@file:OptIn(ExperimentalSerializationApi::class)

package net.marshalwatch.cot.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

// All records from phase3/data-contracts.md §1. ProtoNumbers are frozen once shipped:
// add fields, never renumber. Nullable fields default to null (kotlinx-protobuf requirement).

/** A squad member's latest PLI (data-contracts §1.2). The coordinator brief calls this PLIRecord. */
@Serializable
data class SquadMember(
    @ProtoNumber(1) val uid: String,
    @ProtoNumber(2) val callsign: String,
    @ProtoNumber(3) val cotType: String,
    @ProtoNumber(4) val team: String? = null,
    @ProtoNumber(5) val role: String? = null,
    @ProtoNumber(6) val pos: GeoPoint,
    @ProtoNumber(7) val courseDeg: Double? = null,
    @ProtoNumber(8) val speedMps: Double? = null,
    @ProtoNumber(9) val eventTimeMs: Long,
    @ProtoNumber(10) val staleMs: Long,
    @ProtoNumber(11) val receivedAtMs: Long,
    @ProtoNumber(12) val batteryPct: Int? = null,
    @ProtoNumber(13) val hrBpm: Int? = null,
    @ProtoNumber(14) val transport: Transport = Transport.UNKNOWN,
    @ProtoNumber(15) val isLauncherPeer: Boolean = false,
    @ProtoNumber(16) val emergencyActive: Boolean = false,
) {
    /** Sender-declared staleness moved onto our clock, so phone/server clock skew can't keep a member fresh. */
    val lostAtMs: Long get() = receivedAtMs + (staleMs - eventTimeMs).coerceAtLeast(0)

    fun freshness(nowMs: Long): Freshness =
        if (nowMs >= lostAtMs) Freshness.LOST else Freshness.of(nowMs - receivedAtMs)
}

/** Alias used in the Phase 4 brief. */
typealias PLIRecord = SquadMember

@Serializable
data class SelfStatus(
    @ProtoNumber(1) val uid: String? = null,
    @ProtoNumber(2) val callsign: String? = null,
    @ProtoNumber(3) val pos: GeoPoint? = null,
    @ProtoNumber(4) val posAtMs: Long? = null,
    @ProtoNumber(5) val batteryPct: Int? = null,
    @ProtoNumber(6) val hrBpm: Int? = null,
    @ProtoNumber(7) val hrAtMs: Long? = null,
)

@Serializable
enum class AlertKind {
    @ProtoNumber(0) SOS_911,
    @ProtoNumber(1) RING_BELL,
    @ProtoNumber(2) TROOPS_IN_CONTACT,
    @ProtoNumber(3) GEOFENCE,
    @ProtoNumber(4) MAN_DOWN,
    @ProtoNumber(5) CEASE_FIRE,
    @ProtoNumber(6) NEED_MEDIC,
    @ProtoNumber(7) NEED_BACKUP,
    @ProtoNumber(8) CHECKIN_REQUEST,
    @ProtoNumber(9) HR_ALERT,
    @ProtoNumber(10) CHAT,
    ;

    /** Kinds that take over the screen (S10) and buzz. */
    val takesOver: Boolean
        get() = this != GEOFENCE && this != CHAT

    /** Kinds that repeat the 5x200 buzz every 15 s until acked (button-bindings §3). */
    val isEmergency: Boolean
        get() = this == SOS_911 || this == MAN_DOWN || this == TROOPS_IN_CONTACT || this == RING_BELL
}

@Serializable
enum class AlertState {
    @ProtoNumber(0) ACTIVE,
    @ProtoNumber(1) ACKED,
    @ProtoNumber(2) CANCELLED,
    @ProtoNumber(3) EXPIRED,
}

@Serializable
data class AlertRecord(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val kind: AlertKind,
    @ProtoNumber(3) val fromUid: String? = null,
    @ProtoNumber(4) val fromCallsign: String,
    @ProtoNumber(5) val pos: GeoPoint? = null,
    @ProtoNumber(6) val text: String? = null,
    @ProtoNumber(7) val createdAtMs: Long,
    @ProtoNumber(8) val updatedAtMs: Long,
    @ProtoNumber(9) val state: AlertState = AlertState.ACTIVE,
    @ProtoNumber(10) val ackedLocallyAtMs: Long? = null,
    @ProtoNumber(11) val sources: Set<SosPath> = emptySet(),
    @ProtoNumber(12) val sosId: String? = null,
    @ProtoNumber(13) val aliases: Set<String> = emptySet(),
)

@Serializable
enum class SosTrigger {
    @ProtoNumber(0) MANUAL,
    @ProtoNumber(1) MAN_DOWN,
}

@Serializable
enum class SosPhase {
    @ProtoNumber(0) IDLE,
    @ProtoNumber(1) COUNTDOWN,
    @ProtoNumber(2) QUEUED,
    @ProtoNumber(3) SENT,
    @ProtoNumber(4) DELIVERED,
    @ProtoNumber(5) CANCELLING,
}

@Serializable
enum class SosPath {
    @ProtoNumber(0) RAW_COT,
    @ProtoNumber(1) CHAT,
    @ProtoNumber(2) WEARTAK_SCREEN,
    @ProtoNumber(3) ALERT_API,
}

@Serializable
data class SosState(
    @ProtoNumber(1) val sosId: String,
    @ProtoNumber(2) val trigger: SosTrigger,
    @ProtoNumber(3) val phase: SosPhase,
    @ProtoNumber(4) val armedAtMs: Long,
    @ProtoNumber(5) val countdownEndsAtMs: Long? = null,
    @ProtoNumber(6) val pos: GeoPoint? = null,
    @ProtoNumber(7) val pathsAttempted: Set<SosPath> = emptySet(),
    @ProtoNumber(8) val pathsSeenOutbound: Set<SosPath> = emptySet(),
    @ProtoNumber(9) val attempts: Int = 0,
    @ProtoNumber(10) val nextAttemptAtMs: Long? = null,
    @ProtoNumber(11) val deliveredAtMs: Long? = null,
    @ProtoNumber(12) val deliveredBy: String? = null,
    @ProtoNumber(13) val cancelRequestedAtMs: Long? = null,
    /** Set once a path is seen outbound while there was no live link (display "HANDED TO WEARTAK"). */
    @ProtoNumber(14) val handedOffNoLink: Boolean = false,
    @ProtoNumber(15) val firedAtMs: Long? = null,
)

/**
 * Waypoint kinds. SP0 finding: WearTAK's plugin marker API only accepts the four 2525 affiliations
 * (FRIENDLY a-f-G, UNKNOWN a-u-G, HOSTILE a-h-G, NEUTRAL a-n-G), not b-m-p-w / b-m-p-s-m.
 * Raw b-m-p-w would not cross the Companion BLE link, so we use the marker API and carry the
 * kind in the title and remark. See phase4/sp0-sdk-findings.md.
 */
@Serializable
enum class WaypointKind(val label: String, val markerType: String) {
    @ProtoNumber(0) RV("RV", "FRIENDLY"),
    @ProtoNumber(1) HAZARD("HAZARD", "HOSTILE"),
    @ProtoNumber(2) CASUALTY("CASUALTY", "NEUTRAL"),
    @ProtoNumber(3) OBJECTIVE("OBJ", "UNKNOWN"),
}

/** Own or inbound marker (data-contracts §1.6). The brief calls this WaypointRecord. */
@Serializable
data class Waypoint(
    @ProtoNumber(1) val uid: String,
    @ProtoNumber(2) val title: String,
    @ProtoNumber(3) val kind: WaypointKind? = null,
    @ProtoNumber(4) val cotType: String,
    @ProtoNumber(5) val pos: GeoPoint? = null,
    @ProtoNumber(6) val createdAtMs: Long,
    @ProtoNumber(7) val own: Boolean,
    @ProtoNumber(8) val fromCallsign: String? = null,
    @ProtoNumber(9) val cleared: Boolean = false,
)

typealias WaypointRecord = Waypoint

@Serializable
enum class OutKind {
    @ProtoNumber(0) SOS,
    @ProtoNumber(1) SOS_CANCEL,
    @ProtoNumber(2) CHAT,
    @ProtoNumber(3) MARKER_PUBLISH,
    @ProtoNumber(4) MARKER_CLEAR,
    @ProtoNumber(5) CHECKIN,
    @ProtoNumber(6) ALERT,
    @ProtoNumber(7) LAUNCH_WEARTAK_SOS,
}

@Serializable
enum class OutState {
    @ProtoNumber(0) PENDING,
    @ProtoNumber(1) ADMITTED,
    @ProtoNumber(2) OUTBOUND_SEEN,
    @ProtoNumber(3) DELIVERED,
    @ProtoNumber(4) EXPIRED,
    @ProtoNumber(5) CANCELLED,
    ;

    val terminal: Boolean get() = this == OUTBOUND_SEEN || this == DELIVERED || this == EXPIRED || this == CANCELLED
}

@Serializable
data class MarkerSpec(
    @ProtoNumber(1) val markerId: String,
    @ProtoNumber(2) val title: String,
    @ProtoNumber(3) val markerType: String,
    @ProtoNumber(4) val remark: String? = null,
    /** Null = let WearTAK use its own best-known (phone) position. */
    @ProtoNumber(5) val lat: Double? = null,
    @ProtoNumber(6) val lon: Double? = null,
)

@Serializable
sealed interface OutPayload {
    @Serializable @SerialName("chat")
    data class Chat(@ProtoNumber(1) val text: String, @ProtoNumber(2) val roomUid: String? = null) : OutPayload

    @Serializable @SerialName("cot")
    data class CotXml(
        @ProtoNumber(1) val xml: String,
        @ProtoNumber(2) val ingestLocal: Boolean,
        @ProtoNumber(3) val relayToNetwork: Boolean,
    ) : OutPayload

    @Serializable @SerialName("marker")
    data class Marker(@ProtoNumber(1) val spec: MarkerSpec) : OutPayload

    @Serializable @SerialName("markerClear")
    data class MarkerClear(@ProtoNumber(1) val markerId: String) : OutPayload

    @Serializable @SerialName("alert")
    data class Alert(@ProtoNumber(1) val title: String, @ProtoNumber(2) val message: String) : OutPayload

    @Serializable @SerialName("launchSos")
    data class LaunchWearTakSos(@ProtoNumber(1) val reason: String = "") : OutPayload
}

@Serializable
data class OutboxItem(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val kind: OutKind,
    @ProtoNumber(3) val createdAtMs: Long,
    @ProtoNumber(4) val notBeforeMs: Long,
    @ProtoNumber(5) val payload: OutPayload,
    @ProtoNumber(6) val state: OutState = OutState.PENDING,
    @ProtoNumber(7) val attempts: Int = 0,
    @ProtoNumber(8) val nextAttemptAtMs: Long,
    @ProtoNumber(9) val expiresAtMs: Long? = null,
    @ProtoNumber(10) val matchKey: String,
    @ProtoNumber(11) val sosId: String? = null,
    @ProtoNumber(12) val sosPath: SosPath? = null,
    @ProtoNumber(13) val admittedAtMs: Long? = null,
    @ProtoNumber(14) val label: String = "",
)
