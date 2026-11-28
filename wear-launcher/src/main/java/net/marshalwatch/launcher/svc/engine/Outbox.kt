package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.cot.CotEnvelope
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.OutPayload
import net.marshalwatch.cot.model.OutState
import net.marshalwatch.cot.model.OutboxItem
import net.marshalwatch.cot.model.SosPath
import java.util.UUID

/**
 * Persistent outbox (data-contracts §1.7). Not thread-safe: only the Engine actor touches it.
 *
 * Retry: 5 s, 15 s, 30 s, then 60 s. SOS and SOS_CANCEL retry forever, others expire after 10 min.
 * A retry is attempted only while WearTAK is STARTED; while it isn't, the schedule is not consumed.
 * Retries stop at OUTBOUND_SEEN. One-shot kinds (WearTAK SOS screen, alert API) stop at ADMITTED.
 */
class Outbox(private val config: EngineConfig, private val persist: (List<OutboxItem>) -> Unit) {
    private val items = LinkedHashMap<String, OutboxItem>()
    private val inFlight = HashSet<String>()

    fun restore(list: List<OutboxItem>) {
        items.clear()
        // SOS items are rebuilt from sos.pb by SosController, never trusted from outbox.pb (§5.4).
        list.filter { it.kind != OutKind.SOS && it.kind != OutKind.SOS_CANCEL && !it.state.terminal }
            .forEach { items[it.id] = it.copy(state = if (it.state == OutState.ADMITTED) OutState.PENDING else it.state) }
    }

    fun all(): Collection<OutboxItem> = items.values
    operator fun get(id: String) = items[id]

    fun enqueue(
        kind: OutKind,
        payload: OutPayload,
        matchKey: String,
        now: Long,
        undoMs: Long = 0,
        sosId: String? = null,
        sosPath: SosPath? = null,
        label: String = "",
    ): OutboxItem {
        val forever = kind == OutKind.SOS || kind == OutKind.SOS_CANCEL
        val item = OutboxItem(
            id = UUID.randomUUID().toString(),
            kind = kind,
            createdAtMs = now,
            notBeforeMs = now + undoMs,
            payload = payload,
            nextAttemptAtMs = now + undoMs,
            expiresAtMs = if (forever) null else now + undoMs + config.nonSosExpiryMs,
            matchKey = matchKey,
            sosId = sosId,
            sosPath = sosPath,
            label = label,
        )
        items[item.id] = item
        save()
        return item
    }

    /** Undo inside the window: nothing has left the watch, so just drop it. */
    fun undo(id: String, now: Long): Boolean {
        val it = items[id] ?: return false
        if (it.state != OutState.PENDING || it.attempts > 0 || now >= it.notBeforeMs) return false
        items.remove(id)
        save()
        return true
    }

    fun update(id: String, f: (OutboxItem) -> OutboxItem) {
        val cur = items[id] ?: return
        items[id] = f(cur)
        save()
    }

    fun cancelWhere(pred: (OutboxItem) -> Boolean) {
        var changed = false
        for ((k, v) in items) if (!v.state.terminal && pred(v)) { items[k] = v.copy(state = OutState.CANCELLED); changed = true }
        if (changed) save()
    }

    /** Items whose attempt is due now. Marks them in flight; call [onResult] with the dispatch outcome. */
    fun takeDue(now: Long, hostStarted: Boolean): List<OutboxItem> {
        expire(now)
        if (!hostStarted) return emptyList()
        val due = items.values.filter {
            it.id !in inFlight && it.state == OutState.PENDING && now >= it.notBeforeMs && now >= it.nextAttemptAtMs
        }
        for (d in due) {
            inFlight += d.id
            items[d.id] = d.copy(attempts = d.attempts + 1, admittedAtMs = now) // = last attempt start; match windows count from here
        }
        if (due.isNotEmpty()) save()
        return due.map { items.getValue(it.id) }
    }

    enum class Result { ADMITTED, UNAVAILABLE, FAILED }

    /**
     * @param echoAvailable whether WearTAK has ever forwarded outbound CoT to us. If not, the
     * forwardOutboundCot toggle is off (or unsupported) and ADMITTED is the best evidence we get.
     */
    fun onResult(id: String, result: Result, now: Long, echoAvailable: Boolean): OutboxItem? {
        inFlight -= id
        val cur = items[id] ?: return null
        if (cur.state.terminal) return cur
        val next = when (result) {
            Result.ADMITTED -> {
                val oneShot = cur.kind == OutKind.LAUNCH_WEARTAK_SOS || cur.kind == OutKind.ALERT || cur.kind == OutKind.MARKER_CLEAR
                when {
                    oneShot -> cur.copy(state = OutState.ADMITTED)
                    !echoAvailable && cur.kind != OutKind.SOS && cur.kind != OutKind.SOS_CANCEL ->
                        cur.copy(state = OutState.OUTBOUND_SEEN)
                    else -> cur.copy(nextAttemptAtMs = now + backoff(cur.attempts)) // stays PENDING until seen
                }
            }
            Result.UNAVAILABLE -> cur.copy(attempts = (cur.attempts - 1).coerceAtLeast(0), nextAttemptAtMs = now + 1_000) // schedule not consumed
            Result.FAILED -> cur.copy(nextAttemptAtMs = now + backoff(cur.attempts))
        }
        items[id] = next
        save()
        return next
    }

    private fun backoff(attempts: Int): Long {
        val s = config.retryScheduleMs
        return s[(attempts - 1).coerceIn(0, s.lastIndex)]
    }

    private fun expire(now: Long) {
        var changed = false
        for ((k, v) in items) {
            val exp = v.expiresAtMs
            if (!v.state.terminal && exp != null && now >= exp) { items[k] = v.copy(state = OutState.EXPIRED); changed = true }
        }
        // Prune terminal items older than an hour (S8 keeps the expired count separately).
        val before = items.size
        items.values.removeAll { it.state.terminal && now - it.createdAtMs > 3_600_000 && it.id !in inFlight }
        if (changed || before != items.size) save()
    }

    /** AckTracker (data-contracts §5.2): match one outbound CoT against pending items. */
    fun matchOutbound(env: CotEnvelope, now: Long): List<OutboxItem> {
        val seen = items.values.filter { !it.state.terminal }
            .filter { matches(it, env, now) }
        for (s in seen) items[s.id] = s.copy(state = OutState.OUTBOUND_SEEN)
        if (seen.isNotEmpty()) save()
        return seen.map { items.getValue(it.id) }
    }

    fun nextDueAt(): Long? = items.values.filter { it.state == OutState.PENDING }
        .minOfOrNull { maxOf(it.notBeforeMs, it.nextAttemptAtMs) }

    fun depth() = items.values.count { !it.state.terminal }
    fun expiredCount() = items.values.count { it.state == OutState.EXPIRED }

    private fun save() = persist(items.values.toList())

    companion object {
        fun keyUid(uid: String) = "uid:$uid"
        fun keySosChat(sosId: String) = "sos:#$sosId"
        fun keySosCancelChat(sosId: String) = "soscancel:#$sosId"
        fun keyChat(text: String) = "chat:$text"
        fun keyType(type: String) = "type:$type"
        const val KEY_NONE = "none"

        fun matches(item: OutboxItem, env: CotEnvelope, now: Long): Boolean {
            val key = item.matchKey
            val since = item.admittedAtMs ?: return false // never attempted: can't be ours
            val remarks = env.remarks ?: ""
            return when {
                key.startsWith("uid:") -> env.uid == key.removePrefix("uid:")
                key.startsWith("sos:") -> env.type == "b-t-f" && remarks.contains(key.removePrefix("sos:"), ignoreCase = true) &&
                    !remarks.contains("CANCEL", ignoreCase = true)
                key.startsWith("soscancel:") -> env.type == "b-t-f" && remarks.contains("SOS CANCEL", ignoreCase = true) &&
                    remarks.contains(key.removePrefix("soscancel:"), ignoreCase = true)
                key.startsWith("chat:") -> env.type == "b-t-f" && remarks.trim().equals(key.removePrefix("chat:"), ignoreCase = true) &&
                    now - since <= 60_000
                key.startsWith("type:") -> env.type == key.removePrefix("type:") && now - since <= 60_000
                else -> false
            }
        }
    }
}
