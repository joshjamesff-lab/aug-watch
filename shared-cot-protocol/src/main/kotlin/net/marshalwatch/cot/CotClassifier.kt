package net.marshalwatch.cot

import net.marshalwatch.cot.model.AlertKind
import net.marshalwatch.cot.model.AlertRecord
import net.marshalwatch.cot.model.SosPath
import net.marshalwatch.cot.model.SquadMember
import net.marshalwatch.cot.model.Transport
import net.marshalwatch.cot.model.Waypoint
import net.marshalwatch.cot.model.WaypointKind

enum class Direction { INBOUND, OUTBOUND }

data class ClassifyContext(
    val direction: Direction,
    val receivedAtMs: Long,
    val selfUid: String?,
    val selfCallsign: String?,
    val source: String? = null,
)

/** Engine inputs derived from one CoT event (data-contracts §3.3). */
sealed interface DomainEvent {
    data class PliUpsert(val member: SquadMember) : DomainEvent
    data class SelfLearnt(val uid: String, val callsign: String?, val cotType: String) : DomainEvent
    data class AlertRaised(val record: AlertRecord) : DomainEvent
    data class AlertCancelled(val id: String, val fromUid: String?, val fromCallsign: String?) : DomainEvent
    /** Our own `<selfUid>-9-1-1` came back on cot.inbound: SENT evidence. */
    data object ServerEcho : DomainEvent
    data class AckCandidate(val senderUid: String?, val senderCallsign: String, val sosId: String?, val isDmToSelf: Boolean) : DomainEvent
    data class CheckInSeen(val senderUid: String?, val senderCallsign: String, val atMs: Long) : DomainEvent
    data class ChatSeen(val senderCallsign: String, val text: String?, val isDmToSelf: Boolean, val peerLauncher: Boolean) : DomainEvent
    data class WaypointUpsert(val waypoint: Waypoint) : DomainEvent
    data class WaypointClear(val uid: String) : DomainEvent
    /** Any outbound event; the engine's AckTracker matches it against outbox match keys. */
    data class OutboundSeen(val envelope: CotEnvelope) : DomainEvent
}

/**
 * Pure classification. Holds no state: dedupe and the DELIVERED rule live in the engine's stores,
 * which know what is already active.
 */
object CotClassifier {

    fun classify(env: CotEnvelope, ctx: ClassifyContext): List<DomainEvent> {
        if (ctx.direction == Direction.OUTBOUND) return classifyOutbound(env, ctx)
        if (isSelf(env, ctx)) {
            return if (ctx.selfUid != null && env.uid == CotBuilder.sosUid(ctx.selfUid)) listOf(DomainEvent.ServerEcho) else emptyList()
        }
        val t = env.type
        return when {
            t.startsWith("a-f-") && env.hasEndpoint -> pli(env, ctx)?.let { listOf(DomainEvent.PliUpsert(it)) } ?: emptyList()
            // Launcher waypoints travel as WearTAK 2525 markers (no endpoint) titled "<KIND> <HHmm>".
            t in Interest.MARKER_TYPES || t.startsWith("a-f-") -> markerAsWaypoint(env, ctx)?.let { listOf(DomainEvent.WaypointUpsert(it)) } ?: emptyList()
            t == "b-a-o-can" || (t.startsWith("b-a-o-") && env.emergencyCancel) ->
                listOf(DomainEvent.AlertCancelled(env.uid, env.linkUid, emergencyCallsign(env)))
            t == "b-a-o-tbl" || t == "b-a-o-pan" || t == "b-a-o-opn" -> listOf(DomainEvent.AlertRaised(rawEmergency(env, ctx)))
            t == "b-a-g" -> listOf(
                DomainEvent.AlertRaised(
                    AlertRecord(
                        id = env.uid, kind = AlertKind.GEOFENCE, fromUid = env.linkUid,
                        fromCallsign = env.callsign ?: "GEOFENCE", pos = env.point, text = env.remarks,
                        createdAtMs = ctx.receivedAtMs, updatedAtMs = ctx.receivedAtMs, aliases = setOf(env.uid),
                    ),
                ),
            )
            t == "b-t-f" -> chat(env, ctx)
            t.startsWith("b-m-p-") -> listOf(DomainEvent.WaypointUpsert(inboundWaypoint(env, ctx)))
            t == "t-x-d-d" -> env.linkUid?.let { listOf(DomainEvent.WaypointClear(it)) } ?: emptyList()
            else -> emptyList()
        }
    }

    private fun classifyOutbound(env: CotEnvelope, ctx: ClassifyContext): List<DomainEvent> {
        val out = mutableListOf<DomainEvent>(DomainEvent.OutboundSeen(env))
        // Learn our own uid from WearTAK's first outbound PLI (a-f-* with a contact endpoint).
        if (env.type.startsWith("a-f-") && env.hasEndpoint && !env.uid.endsWith("-9-1-1")) {
            val csMatches = ctx.selfCallsign == null || env.callsign.equals(ctx.selfCallsign, ignoreCase = true)
            if (csMatches && (ctx.selfUid == null || ctx.selfUid == env.uid)) {
                out += DomainEvent.SelfLearnt(env.uid, env.callsign, env.type)
            }
        }
        return out
    }

    /** Self filter: only other people's events can raise, cancel or ACK anything. */
    fun isSelf(env: CotEnvelope, ctx: ClassifyContext): Boolean {
        val uid = ctx.selfUid
        if (uid != null) {
            if (env.uid == uid || env.uid == CotBuilder.sosUid(uid)) return true
            if (env.linkUid == uid && env.type.startsWith("b-a-o-")) return true
            if (env.chatSenderUid == uid) return true
        }
        val cs = ctx.selfCallsign?.trim()
        if (!cs.isNullOrEmpty()) {
            val n = ChatGrammar.normaliseCallsign(cs)
            if (env.type == "b-t-f" && ChatGrammar.normaliseCallsign(env.chatSenderCallsign) == n) return true
            if (env.type.startsWith("b-a-o-") && ChatGrammar.normaliseCallsign(env.callsign) == n) return true
            if (env.type.startsWith("a-f-") && uid == null && env.callsign.equals(cs, ignoreCase = true)) return true
        }
        return false
    }

    private fun pli(env: CotEnvelope, ctx: ClassifyContext): SquadMember? {
        val pos = env.point ?: return null
        if (!env.hasEndpoint) return null // dropped friendly markers / vehicles, not people
        return SquadMember(
            uid = env.uid,
            callsign = env.callsign ?: env.uid,
            cotType = env.type,
            team = env.team,
            role = env.role,
            pos = pos,
            courseDeg = env.courseDeg,
            speedMps = env.speedMps,
            eventTimeMs = env.timeMs,
            staleMs = env.staleMs,
            receivedAtMs = ctx.receivedAtMs,
            batteryPct = env.batteryPct,
            hrBpm = env.hrBpm,
            transport = Transport.fromSource(ctx.source),
        )
    }

    private fun emergencyCallsign(env: CotEnvelope): String =
        env.emergencyText?.takeIf { it.isNotBlank() } ?: env.callsign?.removeSuffix("-Alert") ?: env.linkUid ?: env.uid

    private fun rawEmergency(env: CotEnvelope, ctx: ClassifyContext): AlertRecord {
        val kind = when {
            env.remarks?.contains("MAN DOWN", ignoreCase = true) == true -> AlertKind.MAN_DOWN
            env.type == "b-a-o-pan" -> AlertKind.RING_BELL
            env.type == "b-a-o-opn" -> AlertKind.TROOPS_IN_CONTACT
            else -> AlertKind.SOS_911
        }
        val sosId = env.remarks?.let { Regex("#([0-9A-Fa-f]{4})").find(it)?.groupValues?.get(1)?.uppercase() }
        return AlertRecord(
            id = env.uid, kind = kind, fromUid = env.linkUid, fromCallsign = emergencyCallsign(env),
            pos = env.point, text = env.remarks, createdAtMs = ctx.receivedAtMs, updatedAtMs = ctx.receivedAtMs,
            sources = setOf(SosPath.RAW_COT), sosId = sosId, aliases = setOfNotNull(env.uid, sosId?.let { "chat-$it" }),
        )
    }

    private fun chat(env: CotEnvelope, ctx: ClassifyContext): List<DomainEvent> {
        val sender = env.chatSenderCallsign ?: env.callsign ?: "UNKNOWN"
        val dm = ctx.selfUid != null && (env.chatDestUid == ctx.selfUid || env.chatId == ctx.selfUid)
        val id = env.chatMessageId ?: env.uid
        fun raise(kind: AlertKind, alertId: String = id, sosId: String? = null, pos: net.marshalwatch.cot.model.GeoPoint? = env.point, sources: Set<SosPath> = emptySet()) =
            DomainEvent.AlertRaised(
                AlertRecord(
                    id = alertId, kind = kind, fromUid = env.chatSenderUid, fromCallsign = sender, pos = pos,
                    text = env.remarks, createdAtMs = ctx.receivedAtMs, updatedAtMs = ctx.receivedAtMs,
                    sosId = sosId, sources = sources, aliases = setOf(alertId),
                ),
            )
        return when (val s = ChatGrammar.parse(env.remarks)) {
            is ChatSemantic.Canned -> s.message.raisesAlert?.let { listOf(raise(it)) }
                ?: listOf(DomainEvent.ChatSeen(sender, env.remarks, dm, peerLauncher = true))
            is ChatSemantic.SosChat -> listOf(
                raise(
                    kind = if (s.manDown) AlertKind.MAN_DOWN else AlertKind.SOS_911,
                    alertId = "chat-${s.sosId}", sosId = s.sosId, pos = s.pos ?: env.point, sources = setOf(SosPath.CHAT),
                ),
            )
            is ChatSemantic.SosCancelChat -> listOf(DomainEvent.AlertCancelled("chat-${s.sosId}", env.chatSenderUid, sender))
            is ChatSemantic.Ack -> listOf(DomainEvent.AckCandidate(env.chatSenderUid, sender, s.sosId, dm))
            ChatSemantic.CheckInRequest -> listOf(raise(AlertKind.CHECKIN_REQUEST))
            ChatSemantic.CheckInOk -> listOf(DomainEvent.CheckInSeen(env.chatSenderUid, sender, ctx.receivedAtMs))
            is ChatSemantic.HrAlert -> listOf(DomainEvent.ChatSeen(sender, env.remarks, dm, peerLauncher = true))
            ChatSemantic.Other -> listOf(DomainEvent.ChatSeen(sender, env.remarks, dm, peerLauncher = false))
        }
    }

    private fun markerAsWaypoint(env: CotEnvelope, ctx: ClassifyContext): Waypoint? {
        val title = env.callsign ?: return null
        val kind = WaypointKind.entries.firstOrNull { k -> title.startsWith(k.label + " ", ignoreCase = true) } ?: return null
        return Waypoint(
            uid = env.uid, title = title, kind = kind, cotType = env.type, pos = env.point,
            createdAtMs = ctx.receivedAtMs, own = false, fromCallsign = env.remarks?.substringAfter("by ", "")?.ifEmpty { null },
        )
    }

    private fun inboundWaypoint(env: CotEnvelope, ctx: ClassifyContext): Waypoint {
        val title = env.callsign ?: env.remarks?.take(24) ?: env.uid.take(12)
        val kind = WaypointKind.entries.firstOrNull { k -> title.startsWith(k.label, ignoreCase = true) }
        return Waypoint(
            uid = env.uid, title = title, kind = kind, cotType = env.type, pos = env.point,
            createdAtMs = ctx.receivedAtMs, own = false, fromCallsign = null,
        )
    }
}
