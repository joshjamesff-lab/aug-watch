package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.cot.ChatGrammar
import net.marshalwatch.cot.model.AlertKind
import net.marshalwatch.cot.model.AlertRecord
import net.marshalwatch.cot.model.AlertState

/**
 * Inbound alerts with dedupe (data-contracts §3.4): an SOS seen as raw b-a-o-tbl AND as SOS chat
 * is one record. Primary key = sender uid while ACTIVE; fallback = normalised callsign within 2 min.
 * Every id a record is known by goes into an alias map, so a cancel on either path resolves it.
 */
class AlertStore(private val fallbackMergeMs: Long = 120_000, private val keepResolved: Int = 50) {
    private val records = LinkedHashMap<String, AlertRecord>() // canonical id -> record
    private val alias = HashMap<String, String>()               // any id -> canonical id

    sealed interface Upsert {
        data class New(val record: AlertRecord) : Upsert
        data class Merged(val record: AlertRecord) : Upsert
    }

    private val sosKinds = setOf(AlertKind.SOS_911, AlertKind.MAN_DOWN, AlertKind.RING_BELL, AlertKind.TROOPS_IN_CONTACT)

    fun upsert(r: AlertRecord): Upsert {
        resolve(r.id)?.let { existing ->
            if (existing.state == AlertState.ACTIVE || existing.state == AlertState.ACKED) return Upsert.Merged(merge(existing, r))
        }
        if (r.kind in sosKinds) {
            val match = records.values.firstOrNull { e ->
                e.kind in sosKinds && e.state != AlertState.CANCELLED && e.state != AlertState.EXPIRED && (
                    (r.fromUid != null && e.fromUid != null && e.fromUid == r.fromUid) ||
                        ((r.fromUid == null || e.fromUid == null) &&
                            ChatGrammar.normaliseCallsign(e.fromCallsign) == ChatGrammar.normaliseCallsign(r.fromCallsign) &&
                            r.createdAtMs - e.createdAtMs in 0..fallbackMergeMs)
                    )
            }
            if (match != null) return Upsert.Merged(merge(match, r))
        }
        val rec = r.copy(aliases = r.aliases + r.id)
        records[rec.id] = rec
        rec.aliases.forEach { alias[it] = rec.id }
        trim()
        return Upsert.New(rec)
    }

    private fun merge(e: AlertRecord, r: AlertRecord): AlertRecord {
        val m = e.copy(
            // MAN_DOWN wins over SOS_911 (more specific); position and text refresh.
            kind = if (r.kind == AlertKind.MAN_DOWN) AlertKind.MAN_DOWN else e.kind,
            pos = r.pos ?: e.pos,
            text = r.text ?: e.text,
            updatedAtMs = r.updatedAtMs,
            sources = e.sources + r.sources,
            sosId = e.sosId ?: r.sosId,
            fromUid = e.fromUid ?: r.fromUid,
            aliases = e.aliases + r.aliases + r.id,
        )
        records[e.id] = m
        m.aliases.forEach { alias[it] = e.id }
        return m
    }

    fun resolve(id: String): AlertRecord? = alias[id]?.let { records[it] } ?: records[id]

    fun cancel(id: String, fromUid: String?): AlertRecord? {
        val r = resolve(id)
            ?: fromUid?.let { u -> records.values.firstOrNull { it.fromUid == u && it.kind in sosKinds && it.state == AlertState.ACTIVE } }
            ?: return null
        val c = r.copy(state = AlertState.CANCELLED)
        records[r.id] = c
        return c
    }

    fun ack(id: String, now: Long): AlertRecord? {
        val r = resolve(id) ?: return null
        val a = r.copy(state = AlertState.ACKED, ackedLocallyAtMs = now)
        records[r.id] = a
        return a
    }

    fun expire(now: Long, nonEmergencyTtlMs: Long = 30 * 60_000): List<AlertRecord> {
        val out = mutableListOf<AlertRecord>()
        for ((k, v) in records) {
            if (v.state == AlertState.ACTIVE && v.kind !in sosKinds && now - v.updatedAtMs > nonEmergencyTtlMs) {
                records[k] = v.copy(state = AlertState.EXPIRED); out += records.getValue(k)
            }
        }
        return out
    }

    fun active(): List<AlertRecord> = records.values.filter { it.state == AlertState.ACTIVE }
    fun activeSosFrom(uid: String?): Boolean = uid != null && records.values.any { it.fromUid == uid && it.kind in sosKinds && it.state == AlertState.ACTIVE }
    fun anyActiveSos(): Boolean = records.values.any { it.kind in sosKinds && it.state == AlertState.ACTIVE }
    fun all(): Collection<AlertRecord> = records.values

    private fun trim() {
        val resolved = records.values.filter { it.state != AlertState.ACTIVE }
        if (resolved.size <= keepResolved) return
        resolved.sortedBy { it.updatedAtMs }.take(resolved.size - keepResolved).forEach { r ->
            records.remove(r.id); r.aliases.forEach { alias.remove(it) }
        }
    }
}
