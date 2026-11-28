package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.cot.ChatGrammar
import net.marshalwatch.cot.CotBuilder
import net.marshalwatch.cot.model.GeoPoint
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.OutPayload
import net.marshalwatch.cot.model.OutState
import net.marshalwatch.cot.model.OutboxItem
import net.marshalwatch.cot.model.SosPath
import net.marshalwatch.cot.model.SosPhase
import net.marshalwatch.cot.model.SosState
import net.marshalwatch.cot.model.SosTrigger
import kotlin.random.Random

/** What the SOS controller needs to know about the world at each step. */
data class SosEnv(
    val now: Long,
    val selfUid: String?,
    val selfCallsign: String?,
    val selfPos: GeoPoint?,
    val hostStarted: Boolean,
    val takConnected: Boolean?,
    val lastInboundAtMs: Long?,
    val ackCallsigns: List<String>,
    /** Another member's SOS is ACTIVE in AlertStore (multi-casualty: plain "ack" is ambiguous). */
    val otherSosActive: Boolean,
)

/**
 * Own SOS state machine (phase2/screen-state-machine §2, data-contracts §5).
 *
 * IDLE (state == null) → COUNTDOWN → QUEUED → SENT → DELIVERED, and → CANCELLING → IDLE.
 * The 3 s arm hold is UI-side (SosHold); svc starts at COUNTDOWN. Every transition is persisted
 * before returning, via [persist]. Not thread-safe: Engine actor only.
 */
class SosController(
    private val config: EngineConfig,
    private val outbox: Outbox,
    private val effects: Effects,
    private val persist: (SosState?) -> Unit,
    private val random: Random = Random.Default,
) {
    var state: SosState? = null
        private set
    private var lastCountdownBuzzAt = 0L

    private fun buzzIntervalMs(s: SosState) = if (s.trigger == SosTrigger.MAN_DOWN) 2_000L else 1_000L

    val active: Boolean get() = state != null

    private fun set(s: SosState?) {
        state = s
        persist(s)
    }

    // ---- inputs ----

    /** UI finished the 3 s hold (manual) or FallDetector fired (man-down). */
    fun enterCountdown(trigger: SosTrigger, env: SosEnv) {
        if (state != null) { effects.log("SOS arm ignored: already ${state?.phase}"); return }
        val dur = if (trigger == SosTrigger.MAN_DOWN) config.countdownManDownMs else config.countdownManualMs
        set(SosState(ChatGrammar.newSosId(random), trigger, SosPhase.COUNTDOWN, armedAtMs = env.now, countdownEndsAtMs = env.now + dur))
        effects.haptic(HapticPattern.SOS_ARMED)
        effects.wakelock("mw:sos-countdown", dur + if (trigger == SosTrigger.MAN_DOWN) 10_000 else 5_000)
        effects.scheduleWake(env.now + dur)
        if (trigger == SosTrigger.MAN_DOWN) effects.takeOverScreen(null) // wearer must see it to cancel
        effects.log("SOS COUNTDOWN trigger=$trigger id=${state?.sosId}")
    }

    fun countdownCancel(env: SosEnv) {
        val s = state ?: return
        if (s.phase != SosPhase.COUNTDOWN) return
        effects.log("SOS countdown cancelled id=${s.sosId} after ${env.now - s.armedAtMs} ms")
        set(null)
    }

    /** Called on every engine tick and after each command. */
    fun tick(env: SosEnv) {
        val s = state ?: return
        when (s.phase) {
            SosPhase.COUNTDOWN -> {
                val end = s.countdownEndsAtMs ?: env.now
                if (env.now >= end) {
                    fire(s, env)
                } else if (env.now - lastCountdownBuzzAt >= buzzIntervalMs(s)) {
                    lastCountdownBuzzAt = env.now
                    effects.haptic(if (s.trigger == SosTrigger.MAN_DOWN) HapticPattern.MAN_DOWN_TICK else HapticPattern.SOS_COUNTDOWN_TICK)
                }
            }
            SosPhase.QUEUED -> if (s.pathsSeenOutbound.isNotEmpty() && liveLink(env)) toSent(s, env)
            SosPhase.CANCELLING -> {
                val cancelItems = outbox.all().filter { it.kind == OutKind.SOS_CANCEL && it.sosId == s.sosId && it.state != OutState.CANCELLED }
                val allSeen = cancelItems.isNotEmpty() && cancelItems.all { it.state == OutState.OUTBOUND_SEEN }
                val gaveUp = env.now - (s.cancelRequestedAtMs ?: env.now) >= config.cancelGiveUpMs
                if (allSeen || gaveUp) {
                    effects.log(if (allSeen) "SOS cancel confirmed id=${s.sosId}" else "SOS cancel unconfirmed after 10 min id=${s.sosId}")
                    outbox.cancelWhere { it.sosId == s.sosId }
                    set(null)
                }
            }
            else -> Unit
        }
        refreshRaw(env)
    }

    private fun liveLink(env: SosEnv) =
        env.takConnected == true || (env.lastInboundAtMs != null && env.now - env.lastInboundAtMs < config.liveInboundMs)

    /** Path selection, data-contracts §5.1. Paths are chosen once here; retries repeat unseen paths only. */
    private fun fire(s: SosState, env: SosEnv) {
        val paths = linkedSetOf<SosPath>()
        if (env.selfUid != null) paths += SosPath.RAW_COT else effects.log("SOS raw CoT skipped: self uid unknown")
        paths += SosPath.CHAT
        if (env.takConnected != true && s.trigger == SosTrigger.MANUAL) paths += SosPath.WEARTAK_SCREEN // OQ1: keep the tap
        if (config.alertApiEmitsCot) paths += SosPath.ALERT_API
        val fired = s.copy(phase = SosPhase.QUEUED, pos = env.selfPos, pathsAttempted = paths, firedAtMs = env.now, countdownEndsAtMs = null,
            nextAttemptAtMs = env.now + config.rawRefreshMs)
        set(fired)
        for (p in paths) enqueuePath(fired, p, env)
        if (!env.hostStarted) effects.haptic(HapticPattern.LINK_LOST)
        effects.log("SOS FIRED id=${s.sosId} paths=$paths host=${env.hostStarted} tak=${env.takConnected}")
    }

    private fun enqueuePath(s: SosState, p: SosPath, env: SosEnv): OutboxItem? {
        val cs = env.selfCallsign ?: "UNKNOWN"
        val manDown = s.trigger == SosTrigger.MAN_DOWN
        return when (p) {
            SosPath.RAW_COT -> {
                val uid = env.selfUid ?: return null
                outbox.enqueue(
                    OutKind.SOS,
                    OutPayload.CotXml(CotBuilder.sos911(uid, cs, s.pos ?: env.selfPos, env.now, s.sosId, manDown), ingestLocal = false, relayToNetwork = true),
                    Outbox.keyUid(CotBuilder.sosUid(uid)), env.now, sosId = s.sosId, sosPath = p, label = "SOS raw",
                )
            }
            SosPath.CHAT -> outbox.enqueue(
                OutKind.SOS, OutPayload.Chat(ChatGrammar.sos(cs, s.sosId, manDown, s.pos ?: env.selfPos), config.chatRoomUid),
                Outbox.keySosChat(s.sosId), env.now, sosId = s.sosId, sosPath = p, label = "SOS chat",
            )
            SosPath.WEARTAK_SCREEN -> outbox.enqueue(
                OutKind.LAUNCH_WEARTAK_SOS, OutPayload.LaunchWearTakSos("tethered"), Outbox.keyType("b-a-o-tbl"), env.now,
                sosId = s.sosId, sosPath = p, label = "WearTAK SOS screen",
            )
            SosPath.ALERT_API -> outbox.enqueue(
                OutKind.ALERT, OutPayload.Alert("SOS", ChatGrammar.sos(cs, s.sosId, manDown, s.pos ?: env.selfPos)),
                Outbox.KEY_NONE, env.now, sosId = s.sosId, sosPath = p, label = "SOS alert API",
            )
        }
    }

    /** Raw SOS goes stale after 10 min, so re-send every 5 min until cancelled (§1.7). */
    private fun refreshRaw(env: SosEnv) {
        val s = state ?: return
        if (s.phase !in setOf(SosPhase.QUEUED, SosPhase.SENT, SosPhase.DELIVERED)) return
        if (SosPath.RAW_COT !in s.pathsSeenOutbound) return
        val due = s.nextAttemptAtMs ?: return
        if (env.now < due) return
        val pending = outbox.all().any { it.sosId == s.sosId && it.sosPath == SosPath.RAW_COT && it.state == OutState.PENDING }
        if (!pending) enqueuePath(s, SosPath.RAW_COT, env)
        set(s.copy(nextAttemptAtMs = env.now + config.rawRefreshMs))
    }

    /** AckTracker saw one of our SOS paths on cot.outbound. */
    fun onPathSeen(path: SosPath, env: SosEnv) {
        val s = state ?: return
        if (s.phase == SosPhase.CANCELLING) return
        val upd = s.copy(pathsSeenOutbound = s.pathsSeenOutbound + path)
        if (upd.phase == SosPhase.QUEUED) {
            if (liveLink(env)) { toSent(upd, env); return }
            set(upd.copy(handedOffNoLink = true))
        } else set(upd)
    }

    /** Our own `<uid>-9-1-1` echoed back by the server. */
    fun onServerEcho(env: SosEnv) {
        val s = state ?: return
        if (s.phase == SosPhase.QUEUED) toSent(s.copy(pathsSeenOutbound = s.pathsSeenOutbound + SosPath.RAW_COT), env)
    }

    private fun toSent(s: SosState, env: SosEnv) {
        set(s.copy(phase = SosPhase.SENT, handedOffNoLink = false))
        effects.haptic(HapticPattern.SOS_SENT)
        effects.log("SOS SENT id=${s.sosId} paths=${s.pathsSeenOutbound}")
    }

    /** DELIVERED rule, data-contracts §5.3. Returns true if this ACK delivered our SOS. */
    fun onAck(senderCallsign: String, sosId: String?, isDmToSelf: Boolean, env: SosEnv): Boolean {
        val s = state ?: return false
        if (s.phase !in setOf(SosPhase.QUEUED, SosPhase.SENT, SosPhase.DELIVERED)) return false
        val byId = sosId != null && sosId.equals(s.sosId, ignoreCase = true)
        val byControl = sosId == null &&
            env.ackCallsigns.any { ChatGrammarNorm.eq(it, senderCallsign) } &&
            (isDmToSelf || !env.otherSosActive)
        if (!byId && !byControl) return false
        if (s.phase != SosPhase.DELIVERED) {
            set(s.copy(phase = SosPhase.DELIVERED, deliveredAtMs = env.now, deliveredBy = senderCallsign, handedOffNoLink = false))
            effects.haptic(HapticPattern.SOS_DELIVERED)
            effects.log("SOS DELIVERED id=${s.sosId} by=$senderCallsign")
        }
        return true
    }

    /** 2 s on-screen hold on "Cancel SOS" (data-contracts §5.4). */
    fun cancelSent(env: SosEnv, force: Boolean = false) {
        val s = state ?: return
        if (s.phase == SosPhase.COUNTDOWN) { countdownCancel(env); return }
        if (s.phase !in setOf(SosPhase.QUEUED, SosPhase.SENT, SosPhase.DELIVERED)) return
        val anyLeft = force || s.pathsSeenOutbound.isNotEmpty() ||
            outbox.all().any { it.sosId == s.sosId && it.kind != OutKind.SOS_CANCEL && it.attempts > 0 }
        outbox.cancelWhere { it.sosId == s.sosId && it.kind != OutKind.SOS_CANCEL }
        if (!anyLeft) {
            effects.log("SOS cancelled before anything left the watch id=${s.sosId}")
            set(null)
            return
        }
        set(s.copy(phase = SosPhase.CANCELLING, cancelRequestedAtMs = env.now))
        val cs = env.selfCallsign ?: "UNKNOWN"
        if (SosPath.RAW_COT in s.pathsAttempted && env.selfUid != null) {
            outbox.enqueue(
                OutKind.SOS_CANCEL, OutPayload.CotXml(CotBuilder.sosCancel(env.selfUid, cs, s.pos, env.now), ingestLocal = false, relayToNetwork = true),
                Outbox.keyType("b-a-o-can"), env.now, sosId = s.sosId, sosPath = SosPath.RAW_COT, label = "SOS cancel raw",
            )
        }
        if (SosPath.CHAT in s.pathsAttempted) {
            outbox.enqueue(
                OutKind.SOS_CANCEL, OutPayload.Chat(ChatGrammar.sosCancel(cs, s.sosId), config.chatRoomUid),
                Outbox.keySosCancelChat(s.sosId), env.now, sosId = s.sosId, sosPath = SosPath.CHAT, label = "SOS cancel chat",
            )
        }
        // Our cancels can't clear WearTAK's own emergency: send the wearer back to its SOS screen.
        if (SosPath.WEARTAK_SCREEN in s.pathsAttempted) effects.launchWearTakSos()
        effects.haptic(HapticPattern.SOS_CANCEL_DONE)
        effects.log("SOS CANCELLING id=${s.sosId}")
    }

    /** Restore after process death / reboot. sos.pb is authoritative (data-contracts §5.4). */
    fun restore(persisted: SosState?, env: SosEnv) {
        state = persisted ?: return
        val s = persisted
        effects.log("SOS restore phase=${s.phase} id=${s.sosId}")
        when (s.phase) {
            SosPhase.IDLE -> set(null)
            SosPhase.COUNTDOWN -> {
                if ((s.countdownEndsAtMs ?: 0) <= env.now) fire(s, env)
                else { effects.scheduleWake(s.countdownEndsAtMs!!); effects.takeOverScreen(null) }
            }
            SosPhase.QUEUED, SosPhase.SENT, SosPhase.DELIVERED -> {
                for (p in s.pathsAttempted - s.pathsSeenOutbound) if (p != SosPath.WEARTAK_SCREEN) enqueuePath(s, p, env)
                set(s.copy(nextAttemptAtMs = env.now)) // resume raw refresh promptly
            }
            SosPhase.CANCELLING -> {
                set(s.copy(phase = SosPhase.DELIVERED)) // re-enter cancel to rebuild cancel items
                cancelSent(env, force = true)
            }
        }
    }

    fun nextWakeAt(): Long? {
        val s = state ?: return null
        return when (s.phase) {
            SosPhase.COUNTDOWN -> minOf(s.countdownEndsAtMs ?: 0L, lastCountdownBuzzAt + buzzIntervalMs(s))
            SosPhase.QUEUED, SosPhase.SENT, SosPhase.DELIVERED -> s.nextAttemptAtMs
            SosPhase.CANCELLING -> (s.cancelRequestedAtMs ?: 0L) + config.cancelGiveUpMs
            else -> null
        }
    }
}

internal object ChatGrammarNorm {
    fun eq(a: String, b: String) = ChatGrammar.normaliseCallsign(a) == ChatGrammar.normaliseCallsign(b)
}
