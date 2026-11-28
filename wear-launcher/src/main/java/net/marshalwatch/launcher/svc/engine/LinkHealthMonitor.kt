package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.bridge.HostLinkState
import net.marshalwatch.cot.model.HostLinkStateDto
import net.marshalwatch.cot.model.LinkHealth
import net.marshalwatch.cot.model.LinkLevel

/**
 * Derives [LinkHealth] (lifecycle §4.2, §6). Companion BLE health is not exposed by WearTAK, so in
 * tethered mode the only evidence is inbound CoT age: STALE at 90 s, LOST at 180 s.
 */
class LinkHealthMonitor(private val config: EngineConfig) {
    var hostState: HostLinkState = HostLinkState.UNBOUND
        private set
    private var hostStateSinceMs = 0L
    var takConnected: Boolean? = null
    var cotConnected: Boolean? = null
    var lastInboundAtMs: Long? = null
    private var lastLevel: LinkLevel? = null

    fun onHostState(s: HostLinkState, now: Long) {
        if (s != hostState) { hostState = s; hostStateSinceMs = now }
    }

    fun hostStateAgeMs(now: Long) = now - hostStateSinceMs

    fun level(now: Long): LinkLevel = when (hostState) {
        HostLinkState.NOT_INSTALLED, HostLinkState.DEAD, HostLinkState.UNBOUND -> LinkLevel.WEARTAK_DOWN
        HostLinkState.BOUND, HostLinkState.INITIALIZED ->
            if (now - hostStateSinceMs > config.weartakStartGraceMs) LinkLevel.WEARTAK_DOWN else LinkLevel.STALE
        HostLinkState.STOPPED -> LinkLevel.PLUGIN_OFF
        HostLinkState.STARTED -> when {
            takConnected == true -> LinkLevel.OK
            lastInboundAtMs == null -> LinkLevel.STALE
            now - lastInboundAtMs!! >= config.lostInboundMs -> LinkLevel.LOST
            now - lastInboundAtMs!! >= config.staleInboundMs -> LinkLevel.STALE
            else -> LinkLevel.OK
        }
    }

    fun health(now: Long) = LinkHealth(
        weartak = HostLinkStateDto.valueOf(hostState.name),
        takConnected = takConnected,
        cotConnected = cotConnected,
        lastInboundAgeS = lastInboundAtMs?.let { ((now - it) / 1000).toInt() },
        level = level(now),
    )

    /** True once per transition into LOST / WEARTAK_DOWN (one "low-high" buzz per loss, P2). */
    fun enteredLoss(now: Long): Boolean {
        val l = level(now)
        val prev = lastLevel
        lastLevel = l
        val bad = l == LinkLevel.LOST || l == LinkLevel.WEARTAK_DOWN
        val wasBad = prev == LinkLevel.LOST || prev == LinkLevel.WEARTAK_DOWN
        return bad && !wasBad && prev != null
    }

    fun nextTransitionAt(now: Long): Long? {
        if (hostState != HostLinkState.STARTED || takConnected == true) return null
        val last = lastInboundAtMs ?: return null
        return listOf(last + config.staleInboundMs, last + config.lostInboundMs).firstOrNull { it > now }
    }
}

/**
 * WearTAK relaunch policy (lifecycle §4.2): after DEAD/UNBOUND for 30 s, relaunch WearTAK; max 3
 * attempts per 30 min with backoff 30 s / 2 min / 10 min. Never while S2/S10 is the home state.
 * Crash-loop guard: ≥3 deaths in 10 min stops the watchdog.
 */
class WearTakWatchdog(private val config: EngineConfig) {
    private val deaths = ArrayDeque<Long>()
    private val attempts = ArrayDeque<Long>()
    private val backoff = listOf(30_000L, 120_000L, 600_000L)
    var crashLoop = false
        private set
    var relaunches = 0
        private set

    fun onDeath(now: Long) {
        deaths.addLast(now)
        while (deaths.isNotEmpty() && now - deaths.first() > 10 * 60_000) deaths.removeFirst()
        if (deaths.size >= 3) crashLoop = true
    }

    fun shouldRelaunch(state: HostLinkState, stateAgeMs: Long, now: Long, takeoverActive: Boolean): Boolean {
        if (crashLoop || takeoverActive) return false
        if (state != HostLinkState.DEAD && state != HostLinkState.UNBOUND) return false
        if (stateAgeMs < config.watchdogDelayMs) return false
        while (attempts.isNotEmpty() && now - attempts.first() > 30 * 60_000) attempts.removeFirst()
        if (attempts.size >= 3) return false
        val last = attempts.lastOrNull()
        if (last != null && now - last < backoff[(attempts.size - 1).coerceIn(0, 2)]) return false
        attempts.addLast(now)
        relaunches++
        return true
    }
}
