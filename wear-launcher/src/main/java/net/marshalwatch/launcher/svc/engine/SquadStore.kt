package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.cot.model.Freshness
import net.marshalwatch.cot.model.SquadMember
import net.marshalwatch.cot.model.Waypoint

/** uid -> member, LRU cap 64, prune LOST > 30 min (architecture §4.2). */
class SquadStore(private val cap: Int = 64, private val pruneLostMs: Long = 30 * 60_000) {
    private val members = object : LinkedHashMap<String, SquadMember>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SquadMember>?) = size > cap
    }

    fun upsert(m: SquadMember): SquadMember {
        val prev = members[m.uid]
        // Ignore out-of-order PLI (older event time than what we hold), keep emergency/peer flags.
        if (prev != null && m.eventTimeMs < prev.eventTimeMs) return prev
        val merged = m.copy(
            emergencyActive = prev?.emergencyActive ?: false,
            isLauncherPeer = prev?.isLauncherPeer ?: false,
            hrBpm = m.hrBpm ?: prev?.hrBpm,
            batteryPct = m.batteryPct ?: prev?.batteryPct,
        )
        members[m.uid] = merged
        return merged
    }

    fun setEmergency(uid: String?, on: Boolean) {
        val m = uid?.let { members[it] } ?: return
        members[uid] = m.copy(emergencyActive = on)
    }

    fun markPeer(uid: String?) {
        val m = uid?.let { members[it] } ?: return
        if (!m.isLauncherPeer) members[uid] = m.copy(isLauncherPeer = true)
    }

    fun prune(now: Long) {
        members.values.removeAll { it.freshness(now) == Freshness.LOST && now - it.receivedAtMs > pruneLostMs }
    }

    operator fun get(uid: String) = members[uid]
    fun all(): List<SquadMember> = members.values.toList()
    fun restore(list: List<SquadMember>) { list.forEach { members[it.uid] = it } }
}

/** Own + inbound markers, cap 50. */
class WaypointStore(private val cap: Int = 50) {
    private val wps = LinkedHashMap<String, Waypoint>()

    fun upsert(w: Waypoint) {
        wps.remove(w.uid)
        wps[w.uid] = w
        while (wps.size > cap) wps.remove(wps.keys.first())
    }

    fun clear(uid: String) { wps[uid]?.let { wps[uid] = it.copy(cleared = true) } }
    operator fun get(uid: String) = wps[uid]
    fun all(): List<Waypoint> = wps.values.filter { !it.cleared }
    fun restore(list: List<Waypoint>) = list.forEach { wps[it.uid] = it }
}
