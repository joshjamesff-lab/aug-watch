@file:OptIn(ExperimentalSerializationApi::class)

package net.marshalwatch.cot.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

// UI <-> :svc payloads over ILauncherCore (data-contracts §6). Encoded with ProtoCodec.

@Serializable
enum class Screen {
    @ProtoNumber(0) S0, @ProtoNumber(1) S1, @ProtoNumber(2) S2, @ProtoNumber(3) S3,
    @ProtoNumber(4) S4, @ProtoNumber(5) S5, @ProtoNumber(6) S6, @ProtoNumber(7) S7,
    @ProtoNumber(8) S8, @ProtoNumber(9) S9, @ProtoNumber(10) S10, @ProtoNumber(11) WT,
    @ProtoNumber(12) A0,
}

@Serializable
enum class DisplayMode { @ProtoNumber(0) DAY, @ProtoNumber(1) RED }

@Serializable
enum class PowerProfile { @ProtoNumber(0) PATROL, @ProtoNumber(1) CONTACT, @ProtoNumber(2) LOW, @ProtoNumber(3) CRITICAL }

/** Mirror of the bridge's HostLinkState so the UI never imports bridge types. */
@Serializable
enum class HostLinkStateDto {
    @ProtoNumber(0) NOT_INSTALLED, @ProtoNumber(1) UNBOUND, @ProtoNumber(2) BOUND,
    @ProtoNumber(3) INITIALIZED, @ProtoNumber(4) STARTED, @ProtoNumber(5) STOPPED, @ProtoNumber(6) DEAD,
}

@Serializable
enum class LinkLevel { @ProtoNumber(0) OK, @ProtoNumber(1) STALE, @ProtoNumber(2) LOST, @ProtoNumber(3) WEARTAK_DOWN, @ProtoNumber(4) PLUGIN_OFF }

@Serializable
data class MemberView(
    @ProtoNumber(1) val uid: String,
    @ProtoNumber(2) val callsign: String,
    @ProtoNumber(3) val bearingDeg: Double? = null,
    @ProtoNumber(4) val distanceM: Double? = null,
    @ProtoNumber(5) val ageS: Int,
    @ProtoNumber(6) val freshness: Freshness,
    @ProtoNumber(7) val emergency: Boolean = false,
    @ProtoNumber(8) val batteryPct: Int? = null,
    @ProtoNumber(9) val hrBpm: Int? = null,
)

@Serializable
data class TargetView(
    @ProtoNumber(1) val kind: String, // MEMBER | WAYPOINT | ALERT
    @ProtoNumber(2) val id: String,
    @ProtoNumber(3) val label: String,
    @ProtoNumber(4) val pos: GeoPoint,
    @ProtoNumber(5) val bearingDeg: Double? = null,
    @ProtoNumber(6) val distanceM: Double? = null,
    @ProtoNumber(7) val ageS: Int,
)

@Serializable
data class LinkHealth(
    @ProtoNumber(1) val weartak: HostLinkStateDto = HostLinkStateDto.UNBOUND,
    @ProtoNumber(2) val takConnected: Boolean? = null,
    @ProtoNumber(3) val cotConnected: Boolean? = null,
    @ProtoNumber(4) val lastInboundAgeS: Int? = null,
    @ProtoNumber(5) val level: LinkLevel = LinkLevel.WEARTAK_DOWN,
)

@Serializable
data class Counters(
    @ProtoNumber(1) val droppedInbound: Long = 0,
    @ProtoNumber(2) val parseErrors: Long = 0,
    @ProtoNumber(3) val binderDeaths: Int = 0,
    @ProtoNumber(4) val weartakRelaunches: Int = 0,
    @ProtoNumber(5) val sensorsOff: Boolean = false,
    @ProtoNumber(6) val dozeExempt: Boolean = true,
    @ProtoNumber(7) val crashLoop: Boolean = false,
)

@Serializable
data class CheckInView(
    @ProtoNumber(1) val roundOpen: Boolean = false,
    @ProtoNumber(2) val checkedIn: List<String> = emptyList(), // callsigns this round
    @ProtoNumber(3) val selfSentAtMs: Long? = null,
)

@Serializable
data class LauncherSnapshot(
    @ProtoNumber(1) val seq: Long = 0,
    @ProtoNumber(2) val atMs: Long = 0,
    @ProtoNumber(3) val self: SelfStatus = SelfStatus(),
    @ProtoNumber(4) val members: List<MemberView> = emptyList(),
    @ProtoNumber(5) val alerts: List<AlertRecord> = emptyList(),
    @ProtoNumber(6) val sos: SosState? = null,
    @ProtoNumber(7) val target: TargetView? = null,
    @ProtoNumber(8) val link: LinkHealth = LinkHealth(),
    @ProtoNumber(9) val outboxDepth: Int = 0,
    @ProtoNumber(10) val outboxExpired: Int = 0,
    @ProtoNumber(11) val mode: DisplayMode = DisplayMode.DAY,
    @ProtoNumber(12) val profile: PowerProfile = PowerProfile.PATROL,
    @ProtoNumber(13) val homeScreen: Screen = Screen.S0,
    @ProtoNumber(14) val counters: Counters = Counters(),
    @ProtoNumber(15) val waypoints: List<Waypoint> = emptyList(),
    @ProtoNumber(16) val checkIn: CheckInView = CheckInView(),
    @ProtoNumber(17) val pending: List<PendingView> = emptyList(),
    @ProtoNumber(18) val chatUnread: Int = 0,
    @ProtoNumber(19) val hrHistory: List<Int> = emptyList(), // last 5 min, 1 sample per 15 s burst
    @ProtoNumber(20) val fallDetectArmed: Boolean = true,
    @ProtoNumber(21) val ackCallsigns: List<String> = listOf("CONTROL"),
)

/** Outbox items still inside their undo window, so S3/S4 can show "Sending… UNDO". */
@Serializable
data class PendingView(
    @ProtoNumber(1) val outboxId: String,
    @ProtoNumber(2) val label: String,
    @ProtoNumber(3) val undoUntilMs: Long,
    @ProtoNumber(4) val kind: OutKind,
)

@Serializable
sealed interface UiCommand {
    @Serializable @SerialName("sosArm") data object SosArmComplete : UiCommand
    @Serializable @SerialName("sosCdCancel") data object SosCountdownCancel : UiCommand
    @Serializable @SerialName("sosCancel") data object SosCancelSent : UiCommand
    @Serializable @SerialName("canned") data class SendCanned(@ProtoNumber(1) val index: Int) : UiCommand
    @Serializable @SerialName("undo") data class UndoOutbox(@ProtoNumber(1) val outboxId: String) : UiCommand
    @Serializable @SerialName("wp") data class DropWaypoint(@ProtoNumber(1) val kind: WaypointKind) : UiCommand
    @Serializable @SerialName("wpKind") data class ChangePendingWaypointKind(@ProtoNumber(1) val outboxId: String, @ProtoNumber(2) val kind: WaypointKind) : UiCommand
    @Serializable @SerialName("checkIn") data object CheckIn : UiCommand
    @Serializable @SerialName("ack") data class AckAlert(@ProtoNumber(1) val alertId: String) : UiCommand
    @Serializable @SerialName("pin") data class PinTarget(@ProtoNumber(1) val kind: String, @ProtoNumber(2) val id: String) : UiCommand
    @Serializable @SerialName("mode") data class SetMode(@ProtoNumber(1) val mode: DisplayMode) : UiCommand
    @Serializable @SerialName("profile") data class SetProfile(@ProtoNumber(1) val profile: PowerProfile) : UiCommand
    @Serializable @SerialName("openWt") data class OpenWearTak(@ProtoNumber(1) val where: String) : UiCommand
    @Serializable @SerialName("visible") data class UiVisible(@ProtoNumber(1) val visible: Boolean, @ProtoNumber(2) val ambient: Boolean) : UiCommand
    @Serializable @SerialName("haptics") data object HapticsTest : UiCommand
    @Serializable @SerialName("fall") data class SetFallDetect(@ProtoNumber(1) val armed: Boolean) : UiCommand
    @Serializable @SerialName("ackCs") data class SetAckCallsigns(@ProtoNumber(1) val callsigns: List<String>) : UiCommand
}

@Serializable
sealed interface UiEvent {
    @Serializable @SerialName("nav") data class Navigate(@ProtoNumber(1) val screen: Screen) : UiEvent
    @Serializable @SerialName("queued") data class OutboxQueued(@ProtoNumber(1) val outboxId: String, @ProtoNumber(2) val undoUntilMs: Long, @ProtoNumber(3) val label: String) : UiEvent
    @Serializable @SerialName("toast") data class Toast(@ProtoNumber(1) val text: String) : UiEvent
    @Serializable @SerialName("openWt") data class OpenWearTak(
        @ProtoNumber(1) val where: String,
        @ProtoNumber(2) val lat: Double? = null,
        @ProtoNumber(3) val lon: Double? = null,
    ) : UiEvent
}
