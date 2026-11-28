@file:OptIn(ExperimentalSerializationApi::class)

package net.marshalwatch.launcher.svc.engine

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import net.marshalwatch.cot.model.DisplayMode
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.OutboxItem
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.cot.model.SelfStatus
import net.marshalwatch.cot.model.SosState
import net.marshalwatch.cot.model.SquadMember
import net.marshalwatch.cot.model.UiEvent
import net.marshalwatch.cot.model.Waypoint

/**
 * The engine is plain Kotlin + coroutines. Everything Android it needs goes through [Effects]
 * and [EngineStore], so the SOS / outbox / ACK logic is unit-tested on the JVM (src/test).
 */

/** Haptic patterns, phase2/button-bindings §3. Android mapping in svc/Haptics.kt. */
enum class HapticPattern {
    TICK, SOS_ARM_TICK, SOS_ARMED, SOS_COUNTDOWN_TICK, MAN_DOWN_TICK, SOS_SENT, SOS_DELIVERED,
    SOS_CANCEL_DONE, INBOUND_SOS, INBOUND_CHAT, LINK_LOST, WAYPOINT_DROPPED,
}

interface Effects {
    fun haptic(p: HapticPattern)
    /** Repeat INBOUND_SOS every 15 s under a wakelock until [stopRebuzz]. */
    fun startRebuzz(alertId: String)
    fun stopRebuzz(alertId: String)
    /** S10 / S2 takeover when the UI isn't visible (direct start if interactive, else full-screen intent). */
    fun takeOverScreen(alertId: String?)
    fun launchWearTakSos(): Boolean
    fun relaunchWearTak(): Boolean
    /** Exact, allow-while-idle wake so outbox retries and SOS countdowns run in Doze. */
    fun scheduleWake(atMs: Long)
    fun wakelock(tag: String, timeoutMs: Long)
    fun onSnapshot(s: LauncherSnapshot)
    fun uiEvent(e: UiEvent)
    fun log(line: String)
}

interface EngineStore {
    fun loadSos(): SosState?
    fun saveSos(s: SosState?)
    fun loadOutbox(): List<OutboxItem>
    fun saveOutbox(items: List<OutboxItem>)
    fun loadSquad(): SquadFile?
    fun saveSquad(f: SquadFile)
    fun loadSelf(): SelfStatus?
    fun saveSelf(s: SelfStatus)
    fun loadSettings(): EngineSettings?
    fun saveSettings(s: EngineSettings)
}

@Serializable
data class SquadFile(
    @ProtoNumber(1) val members: List<SquadMember> = emptyList(),
    @ProtoNumber(2) val waypoints: List<Waypoint> = emptyList(),
)

@Serializable
data class EngineSettings(
    @ProtoNumber(1) val mode: DisplayMode = DisplayMode.DAY,
    @ProtoNumber(2) val userProfile: PowerProfile = PowerProfile.PATROL,
    @ProtoNumber(3) val ackCallsigns: List<String> = listOf("CONTROL"), // OQ2, editable on S9
    @ProtoNumber(4) val hrHigh: Int = 170,
    @ProtoNumber(5) val hrLow: Int = 40,
    @ProtoNumber(6) val hrSustainS: Int = 60,
    @ProtoNumber(7) val fallDetect: Boolean = true,
    @ProtoNumber(8) val contactSinceMs: Long? = null,
)

/** Tunables, mostly from data-contracts §1.7 / §5 and lifecycle §2.4. */
data class EngineConfig(
    val countdownManualMs: Long = 5_000,
    val countdownManDownMs: Long = 20_000,
    val undoMs: Long = 3_000,
    val hrUndoMs: Long = 10_000,
    val retryScheduleMs: List<Long> = listOf(5_000, 15_000, 30_000, 60_000),
    val nonSosExpiryMs: Long = 10 * 60_000,
    val rawRefreshMs: Long = 5 * 60_000,
    val cancelGiveUpMs: Long = 10 * 60_000,
    val liveInboundMs: Long = 90_000,
    val staleInboundMs: Long = 90_000,
    val lostInboundMs: Long = 180_000,
    val weartakStartGraceMs: Long = 60_000,
    val watchdogDelayMs: Long = 30_000,
    val checkInRoundMs: Long = 10 * 60_000,
    /** Spike SP2: set true only if requestAlert(CRITICAL) is shown to emit CoT. */
    val alertApiEmitsCot: Boolean = false,
    val chatRoomUid: String? = null, // null = All Chat Rooms
)
