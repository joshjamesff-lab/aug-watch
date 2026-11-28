package net.marshalwatch.launcher.svc.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.marshalwatch.bridge.DeviceStatus
import net.marshalwatch.bridge.Dir
import net.marshalwatch.bridge.Dispatch
import net.marshalwatch.bridge.HostLinkState
import net.marshalwatch.bridge.HostSettingsSnapshot
import net.marshalwatch.bridge.RawCot
import net.marshalwatch.bridge.WearTakGateway
import net.marshalwatch.cot.ChatGrammar
import net.marshalwatch.cot.ClassifyContext
import net.marshalwatch.cot.CotClassifier
import net.marshalwatch.cot.CotParser
import net.marshalwatch.cot.Direction
import net.marshalwatch.cot.DomainEvent
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.AlertKind
import net.marshalwatch.cot.model.AlertRecord
import net.marshalwatch.cot.model.CannedMessage
import net.marshalwatch.cot.model.CheckInView
import net.marshalwatch.cot.model.Counters
import net.marshalwatch.cot.model.GeoPoint
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.MarkerSpec
import net.marshalwatch.cot.model.MemberView
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.OutPayload
import net.marshalwatch.cot.model.OutState
import net.marshalwatch.cot.model.OutboxItem
import net.marshalwatch.cot.model.PendingView
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.cot.model.SelfStatus
import net.marshalwatch.cot.model.SosPhase
import net.marshalwatch.cot.model.SosTrigger
import net.marshalwatch.cot.model.TargetView
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent
import net.marshalwatch.cot.model.Waypoint
import net.marshalwatch.cot.model.WaypointKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the engine reacts to. Only the actor loop consumes these. */
sealed interface Cmd {
    data class Cot(val raw: RawCot) : Cmd
    data class Ui(val command: UiCommand) : Cmd
    data class Link(val state: HostLinkState) : Cmd
    data class Status(val status: DeviceStatus?) : Cmd
    data class HostSettings(val s: HostSettingsSnapshot) : Cmd
    data class DispatchDone(val itemId: String, val result: Dispatch) : Cmd
    data class Hr(val bpm: Int, val atMs: Long) : Cmd
    data object ManDown : Cmd
    data class Battery(val pct: Int, val charging: Boolean, val powerSave: Boolean) : Cmd
    data class Health(val sensorsOff: Boolean, val dozeExempt: Boolean) : Cmd
    data object Tick : Cmd
    data object PersistNow : Cmd
}

/**
 * Single-threaded actor (architecture §4.2): the only writer of launcher state. Consumes WearTAK
 * CoT, UI commands, sensors and timers; emits [snapshot]. Host calls run off-actor and come back
 * as [Cmd.DispatchDone], so a hung Binder call never stalls SOS logic.
 */
class Engine(
    private val gateway: WearTakGateway,
    private val store: EngineStore,
    private val effects: Effects,
    private val config: EngineConfig = EngineConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val commands = Channel<Cmd>(Channel.UNLIMITED)
    private val _snapshot = MutableStateFlow(LauncherSnapshot())
    val snapshot: StateFlow<LauncherSnapshot> = _snapshot.asStateFlow()

    val outbox = Outbox(config) { store.saveOutbox(it) }
    val sos = SosController(config, outbox, effects, persist = { store.saveSos(it) })
    val alerts = AlertStore()
    val squad = SquadStore()
    val waypoints = WaypointStore()
    val link = LinkHealthMonitor(config)
    private val watchdog = WearTakWatchdog(config)

    private var self = SelfStatus()
    private var settings = EngineSettings()
    private var profile = PowerProfile.PATROL
    private var batteryLow = false
    private var batteryCritical = false
    private var uiVisible = false
    private var ambient = false
    private var target: Pair<String, String>? = null // kind, id
    private var checkInRoundUntil = 0L
    private val checkedIn = LinkedHashSet<String>()
    private var checkInSentAt: Long? = null
    private var chatUnread = 0
    private val hrHistory = ArrayDeque<Int>()
    private var hrOutOfRangeSince: Long? = null
    private var hrAlertRaised = false
    private var sensorsOff = false
    private var dozeExempt = true
    private var nextStatusPollAt = 0L
    private var nextSquadPersistAt = 0L
    private var seq = 0L
    private var echoAvailable = false
    private var loop: Job? = null

    fun send(cmd: Cmd) { commands.trySend(cmd) }

    /** Restore persisted state and start the actor plus the gateway collectors. Idempotent. */
    fun start(scope: CoroutineScope, hostSettings: Flow<HostSettingsSnapshot?>? = null) {
        if (loop != null) return
        val now = clock()
        settings = store.loadSettings() ?: EngineSettings()
        self = store.loadSelf() ?: SelfStatus()
        store.loadSquad()?.let { squad.restore(it.members); waypoints.restore(it.waypoints) }
        outbox.restore(store.loadOutbox())
        sos.restore(store.loadSos(), sosEnv(now))
        scope.launch { gateway.inbound.collect { send(Cmd.Cot(it)) } }
        scope.launch { gateway.outbound.collect { send(Cmd.Cot(it)) } }
        scope.launch { gateway.link.collect { send(Cmd.Link(it)) } }
        hostSettings?.let { f -> scope.launch { f.collect { s -> if (s != null) send(Cmd.HostSettings(s)) } } }
        loop = scope.launch { run(scope) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun run(scope: CoroutineScope) {
        while (true) {
            val now = clock()
            val wait = (nextWakeAt(now) - now).coerceIn(50, 60_000)
            val cmd = withTimeoutOrNull(wait) { commands.receive() } ?: Cmd.Tick
            try {
                handle(cmd, scope)
                // Drain whatever else is queued before emitting one snapshot.
                while (true) handle(commands.tryReceive().getOrNull() ?: break, scope)
                step(scope)
            } catch (e: Exception) {
                effects.log("engine error on ${cmd::class.simpleName}: $e")
            }
            emit()
        }
    }

    /** Deterministic single step for tests: handle [cmd], run timers and outbox, emit snapshot. */
    fun handleForTest(cmd: Cmd, scope: CoroutineScope) {
        handle(cmd, scope)
        while (true) handle(commands.tryReceive().getOrNull() ?: break, scope)
        step(scope)
        emit()
    }

    private fun nextWakeAt(now: Long): Long = listOfNotNull(
        outbox.nextDueAt(), sos.nextWakeAt(), link.nextTransitionAt(now), nextStatusPollAt,
        if (checkInRoundUntil > now) checkInRoundUntil else null, now + 60_000,
    ).filter { it > now - 1 }.minOrNull() ?: (now + 60_000)

    private fun sosEnv(now: Long) = SosEnv(
        now = now, selfUid = self.uid, selfCallsign = self.callsign, selfPos = self.pos,
        hostStarted = link.hostState == HostLinkState.STARTED, takConnected = link.takConnected,
        lastInboundAtMs = link.lastInboundAtMs, ackCallsigns = settings.ackCallsigns,
        otherSosActive = alerts.anyActiveSos(),
    )

    private fun handle(cmd: Cmd, scope: CoroutineScope) {
        val now = clock()
        when (cmd) {
            is Cmd.Cot -> onCot(cmd.raw, now)
            is Cmd.Ui -> onUi(cmd.command, now)
            is Cmd.Link -> onLink(cmd.state, now)
            is Cmd.Status -> onStatus(cmd.status, now)
            is Cmd.HostSettings -> {
                cmd.s.callsign?.let { if (it != self.callsign) self = self.copy(callsign = it).also(store::saveSelf) }
                link.takConnected = cmd.s.takConnected || cmd.s.sitxConnected
                link.cotConnected = cmd.s.cotConnected
            }
            is Cmd.DispatchDone -> onDispatchDone(cmd, now)
            is Cmd.Hr -> onHr(cmd.bpm, cmd.atMs)
            Cmd.ManDown -> if (settings.fallDetect) sos.enterCountdown(SosTrigger.MAN_DOWN, sosEnv(now)) else effects.log("man-down ignored: fall detect off")
            is Cmd.Battery -> onBattery(cmd, now)
            is Cmd.Health -> { sensorsOff = cmd.sensorsOff; dozeExempt = cmd.dozeExempt }
            Cmd.Tick -> Unit
            Cmd.PersistNow -> persistSquad(now)
        }
    }

    // ---- CoT ----

    private fun onCot(raw: RawCot, now: Long) {
        val dir = if (raw.direction == Dir.INBOUND) Direction.INBOUND else Direction.OUTBOUND
        if (dir == Direction.INBOUND) link.lastInboundAtMs = now else echoAvailable = true
        val env = CotParser.parse(raw.xml) ?: return
        val ctx = ClassifyContext(dir, if (dir == Direction.INBOUND) now else raw.receivedAtMs, self.uid, self.callsign, raw.source)
        for (ev in CotClassifier.classify(env, ctx)) onDomain(ev, now)
    }

    private fun onDomain(ev: DomainEvent, now: Long) {
        when (ev) {
            is DomainEvent.PliUpsert -> squad.upsert(ev.member)
            is DomainEvent.SelfLearnt -> if (self.uid != ev.uid) {
                self = self.copy(uid = ev.uid, callsign = self.callsign ?: ev.callsign).also(store::saveSelf)
                effects.log("self uid learnt ${ev.uid}")
            }
            is DomainEvent.OutboundSeen -> for (item in outbox.matchOutbound(ev.envelope, now)) {
                item.sosPath?.let { p -> if (item.kind == OutKind.SOS || item.kind == OutKind.LAUNCH_WEARTAK_SOS) sos.onPathSeen(p, sosEnv(now)) }
            }
            DomainEvent.ServerEcho -> sos.onServerEcho(sosEnv(now))
            is DomainEvent.AlertRaised -> onAlert(ev.record, now)
            is DomainEvent.AlertCancelled -> alerts.cancel(ev.id, ev.fromUid)?.let { r ->
                effects.stopRebuzz(r.id)
                squad.setEmergency(r.fromUid, false)
                effects.log("inbound alert cancelled ${r.kind} from ${r.fromCallsign}")
            }
            is DomainEvent.AckCandidate -> {
                squad.markPeer(ev.senderUid)
                sos.onAck(ev.senderCallsign, ev.sosId, ev.isDmToSelf, sosEnv(now))
            }
            is DomainEvent.CheckInSeen -> { checkedIn += ev.senderCallsign; squad.markPeer(ev.senderUid) }
            is DomainEvent.ChatSeen -> {
                chatUnread++
                if (ev.isDmToSelf && profile <= PowerProfile.CONTACT) effects.haptic(HapticPattern.INBOUND_CHAT)
            }
            is DomainEvent.WaypointUpsert -> waypoints.upsert(ev.waypoint)
            is DomainEvent.WaypointClear -> waypoints.clear(ev.uid)
        }
    }

    private fun onAlert(r: AlertRecord, now: Long) {
        when (val u = alerts.upsert(r)) {
            is AlertStore.Upsert.Merged -> Unit // same incident on another path: no new buzz
            is AlertStore.Upsert.New -> {
                val rec = u.record
                if (rec.kind == AlertKind.CHECKIN_REQUEST) { checkInRoundUntil = now + config.checkInRoundMs; checkedIn.clear(); checkInSentAt = null }
                if (rec.kind.isEmergency) {
                    squad.setEmergency(rec.fromUid, true)
                    effects.haptic(HapticPattern.INBOUND_SOS)
                    effects.startRebuzz(rec.id)
                } else {
                    effects.haptic(HapticPattern.INBOUND_CHAT)
                }
                if (rec.kind.takesOver) {
                    if (uiVisible && !ambient) effects.uiEvent(UiEvent.Navigate(Screen.S10)) else effects.takeOverScreen(rec.id)
                }
                effects.log("inbound alert ${rec.kind} from ${rec.fromCallsign} id=${rec.id}")
            }
        }
    }

    // ---- UI ----

    private fun onUi(c: UiCommand, now: Long) {
        val env = sosEnv(now)
        when (c) {
            UiCommand.SosArmComplete -> sos.enterCountdown(SosTrigger.MANUAL, env)
            UiCommand.SosCountdownCancel -> sos.countdownCancel(env)
            UiCommand.SosCancelSent -> sos.cancelSent(env)
            is UiCommand.SendCanned -> CannedMessage.entries.getOrNull(c.index)?.let { m ->
                val item = outbox.enqueue(OutKind.CHAT, OutPayload.Chat(m.wire, config.chatRoomUid), Outbox.keyChat(m.wire), now,
                    undoMs = if (m.instant) 0 else config.undoMs, label = m.wire)
                effects.uiEvent(UiEvent.OutboxQueued(item.id, item.notBeforeMs, m.wire))
            }
            is UiCommand.UndoOutbox -> {
                val markerId = pendingMarkerId(c.outboxId)
                if (outbox.undo(c.outboxId, now)) {
                    markerId?.let { waypoints.clear(it); if (target?.second == it) target = null }
                    effects.uiEvent(UiEvent.Toast("Cancelled"))
                }
            }
            is UiCommand.DropWaypoint -> dropWaypoint(c.kind, now)
            is UiCommand.ChangePendingWaypointKind -> changeWaypointKind(c.outboxId, c.kind, now)
            UiCommand.CheckIn -> {
                val item = outbox.enqueue(OutKind.CHECKIN, OutPayload.Chat(ChatGrammar.CHECKIN_OK, config.chatRoomUid),
                    Outbox.keyChat(ChatGrammar.CHECKIN_OK), now, undoMs = config.undoMs, label = "CHECK-IN OK")
                checkInSentAt = now
                self.callsign?.let { checkedIn += it }
                effects.uiEvent(UiEvent.OutboxQueued(item.id, item.notBeforeMs, "CHECK-IN OK"))
            }
            is UiCommand.AckAlert -> ackAlert(c.alertId, now)
            is UiCommand.PinTarget -> target = c.kind to c.id
            is UiCommand.SetMode -> saveSettings(settings.copy(mode = c.mode))
            is UiCommand.SetProfile -> saveSettings(settings.copy(userProfile = c.profile, contactSinceMs = if (c.profile == PowerProfile.CONTACT) now else null))
            is UiCommand.OpenWearTak -> openWearTak(c.where)
            is UiCommand.UiVisible -> {
                val becameVisible = c.visible && !uiVisible
                uiVisible = c.visible; ambient = c.ambient
                if (c.visible && !c.ambient) chatUnread = 0
                if (becameVisible) nextStatusPollAt = now // one immediate deviceStatus() refresh on wake
            }
            UiCommand.HapticsTest -> HapticPattern.entries.forEach(effects::haptic)
            is UiCommand.SetFallDetect -> saveSettings(settings.copy(fallDetect = c.armed))
            is UiCommand.SetAckCallsigns -> saveSettings(settings.copy(ackCallsigns = c.callsigns.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("CONTROL") }))
        }
    }

    private val hhmm = DateTimeFormatter.ofPattern("HHmm")

    private fun dropWaypoint(kind: WaypointKind, now: Long) {
        val cs = self.callsign ?: "MW"
        val markerId = "MW-${ChatGrammar.toWireCallsign(cs)}-${now / 1000}"
        val title = "${kind.label} ${hhmm.format(Instant.ofEpochMilli(now).atZone(zone))}"
        val pos = self.pos // phone position at tap time, if WearTAK has given us one
        val spec = MarkerSpec(markerId, title, kind.markerType, "${kind.label} by $cs", pos?.lat, pos?.lon)
        val item = outbox.enqueue(OutKind.MARKER_PUBLISH, OutPayload.Marker(spec), Outbox.keyUid(markerId), now, undoMs = config.undoMs, label = title)
        if (pos != null) {
            waypoints.upsert(Waypoint(markerId, title, kind, kind.markerType, pos, now, own = true, fromCallsign = cs))
            target = "WAYPOINT" to markerId
        }
        effects.haptic(HapticPattern.WAYPOINT_DROPPED)
        effects.uiEvent(UiEvent.OutboxQueued(item.id, item.notBeforeMs, title))
    }

    private fun pendingMarkerId(outboxId: String): String? =
        (outbox[outboxId]?.payload as? OutPayload.Marker)?.spec?.markerId

    private fun changeWaypointKind(outboxId: String, kind: WaypointKind, now: Long) {
        val item = outbox[outboxId] ?: return
        val p = item.payload as? OutPayload.Marker ?: return
        if (item.state != OutState.PENDING || item.attempts > 0 || now >= item.notBeforeMs) return
        val title = kind.label + " " + p.spec.title.substringAfterLast(' ')
        val spec = p.spec.copy(title = title, markerType = kind.markerType, remark = "${kind.label} by ${self.callsign ?: "MW"}")
        outbox.update(outboxId) { it.copy(payload = OutPayload.Marker(spec), label = title) }
        waypoints[spec.markerId]?.let { waypoints.upsert(it.copy(title = title, kind = kind, cotType = kind.markerType)) }
    }

    private fun ackAlert(alertId: String, now: Long) {
        val r = alerts.ack(alertId, now) ?: return
        effects.stopRebuzz(r.id)
        // Peer launchers' SOS carry an id; an "ACK #id" tells the sender's launcher it was DELIVERED.
        if (r.sosId != null && (r.kind == AlertKind.SOS_911 || r.kind == AlertKind.MAN_DOWN)) {
            val text = ChatGrammar.ack(r.sosId)
            outbox.enqueue(OutKind.CHAT, OutPayload.Chat(text, config.chatRoomUid), Outbox.keyChat(text), now, label = text)
        }
        if (r.pos != null) target = "ALERT" to r.id
        effects.uiEvent(UiEvent.Navigate(if (r.kind == AlertKind.CHECKIN_REQUEST) Screen.S5 else if (r.pos != null) Screen.S6 else Screen.S0))
    }

    private fun openWearTak(where: String) {
        effects.log("open WearTAK $where")
        (effects as? WearTakOpener)?.openWearTak(where, targetPos())
    }

    // ---- link / status ----

    private fun onLink(s: HostLinkState, now: Long) {
        val prev = link.hostState
        link.onHostState(s, now)
        if (s == HostLinkState.DEAD && prev != HostLinkState.DEAD) watchdog.onDeath(now)
        if (s == HostLinkState.STARTED && prev != HostLinkState.STARTED) nextStatusPollAt = now
        effects.log("WearTAK link $prev -> $s")
    }

    private fun onStatus(d: DeviceStatus?, now: Long) {
        if (d == null) return
        link.takConnected = (d.takConnected ?: false) || (d.sitxConnected ?: false)
        var s = self
        d.callsign?.let { s = s.copy(callsign = it) }
        d.takUid?.let { if (it.isNotBlank()) s = s.copy(uid = it) } // SDK >= cfbab36: no need to learn from outbound PLI
        val lat = d.lat; val lon = d.lon
        if (d.locationAvailable == true && lat != null && lon != null) s = s.copy(pos = GeoPoint(lat, lon), posAtMs = d.snapshotTimeMs ?: now)
        if (s != self) { self = s; store.saveSelf(s) }
    }

    private fun onDispatchDone(c: Cmd.DispatchDone, now: Long) {
        val res = when (c.result) {
            Dispatch.Admitted -> Outbox.Result.ADMITTED
            Dispatch.HostUnavailable -> Outbox.Result.UNAVAILABLE
            else -> Outbox.Result.FAILED
        }
        if (c.result !is Dispatch.Admitted) effects.log("dispatch ${c.itemId.take(8)} -> ${c.result}")
        val item = outbox.onResult(c.itemId, res, now, echoAvailable) ?: return
        // No outbound echo at all (forwardOutboundCot off): Admitted + a live TAK link is the best
        // SENT evidence we can get (data-contracts §1.5), so stop retrying that path.
        if (item.kind == OutKind.SOS && !echoAvailable && res == Outbox.Result.ADMITTED && link.takConnected == true) {
            outbox.update(item.id) { it.copy(state = OutState.OUTBOUND_SEEN) }
            item.sosPath?.let { sos.onPathSeen(it, sosEnv(now)) }
        }
    }

    // ---- sensors / power ----

    private fun onHr(bpm: Int, at: Long) {
        self = self.copy(hrBpm = bpm, hrAtMs = at)
        hrHistory.addLast(bpm); while (hrHistory.size > 20) hrHistory.removeFirst()
        val out = bpm > settings.hrHigh || bpm < settings.hrLow
        if (!out) { hrOutOfRangeSince = null; hrAlertRaised = false; return }
        val since = hrOutOfRangeSince ?: at.also { hrOutOfRangeSince = it }
        if (!hrAlertRaised && at - since >= settings.hrSustainS * 1000L) {
            hrAlertRaised = true
            val rec = AlertRecord(id = "hr-$at", kind = AlertKind.HR_ALERT, fromCallsign = self.callsign ?: "SELF", text = "HR $bpm",
                createdAtMs = at, updatedAtMs = at)
            onAlert(rec, at)
            val text = ChatGrammar.hrAlert(bpm)
            val item = outbox.enqueue(OutKind.CHAT, OutPayload.Chat(text, config.chatRoomUid), Outbox.keyChat(text), at, undoMs = config.hrUndoMs, label = text)
            effects.uiEvent(UiEvent.OutboxQueued(item.id, item.notBeforeMs, text))
        }
    }

    private fun onBattery(b: Cmd.Battery, now: Long) {
        self = self.copy(batteryPct = b.pct)
        batteryCritical = !b.charging && (if (batteryCritical) b.pct < 15 else b.pct <= 10)
        batteryLow = !b.charging && (b.powerSave || if (batteryLow) b.pct < 25 else b.pct <= 20)
    }

    private fun effectiveProfile(now: Long): PowerProfile {
        val contactExpired = settings.userProfile == PowerProfile.CONTACT && (settings.contactSinceMs ?: now) + 30 * 60_000 < now
        if (contactExpired) saveSettings(settings.copy(userProfile = PowerProfile.PATROL, contactSinceMs = null))
        val p = when {
            batteryCritical -> PowerProfile.CRITICAL
            batteryLow -> PowerProfile.LOW
            else -> settings.userProfile
        }
        // Own SOS or an active inbound SOS never degrades below PATROL cadence (lifecycle §5.1).
        return if ((sos.active || alerts.anyActiveSos()) && p > PowerProfile.PATROL) PowerProfile.PATROL else p
    }

    private fun saveSettings(s: EngineSettings) { settings = s; store.saveSettings(s) }

    // ---- periodic step ----

    private fun step(scope: CoroutineScope) {
        val now = clock()
        profile = effectiveProfile(now)
        sos.tick(sosEnv(now))
        for (item in outbox.takeDue(now, link.hostState == HostLinkState.STARTED)) dispatch(item, scope)
        alerts.expire(now).forEach { effects.stopRebuzz(it.id) }
        if (checkInRoundUntil in 1..now) checkInRoundUntil = 0
        if (link.enteredLoss(now)) effects.haptic(HapticPattern.LINK_LOST)
        val takeover = sos.active || alerts.active().any { it.kind.takesOver }
        if (watchdog.shouldRelaunch(link.hostState, link.hostStateAgeMs(now), now, takeover)) {
            effects.log("watchdog: relaunching WearTAK (state ${link.hostState})")
            effects.relaunchWearTak()
        }
        if (now >= nextStatusPollAt && link.hostState == HostLinkState.STARTED) {
            nextStatusPollAt = now + watchdogIntervalMs()
            scope.launch { send(Cmd.Status(gateway.deviceStatus(sosLane = sos.active))) }
        }
        if (now >= nextSquadPersistAt) { nextSquadPersistAt = now + 60_000; squad.prune(now); persistSquad(now) }
        val wake = listOfNotNull(outbox.nextDueAt(), sos.nextWakeAt()).minOrNull()
        if (wake != null) effects.scheduleWake(wake)
    }

    private fun watchdogIntervalMs(): Long {
        val on = uiVisible && !ambient
        val sosActive = sos.active || alerts.anyActiveSos()
        val p = if (sosActive && profile > PowerProfile.PATROL) PowerProfile.PATROL else profile
        return when (p) {
            PowerProfile.PATROL -> if (on) 60_000 else 120_000
            PowerProfile.CONTACT -> if (on) 30_000 else 60_000
            PowerProfile.LOW -> if (on) 120_000 else 240_000
            PowerProfile.CRITICAL -> if (on) 120_000 else 300_000
        }
    }

    private fun dispatch(item: OutboxItem, scope: CoroutineScope) {
        val sosLane = item.kind == OutKind.SOS || item.kind == OutKind.SOS_CANCEL
        if (sosLane) effects.wakelock("mw:sos-dispatch", 10_000)
        scope.launch {
            val r: Dispatch = when (val p = item.payload) {
                is OutPayload.Chat -> gateway.sendChat(p.text, p.roomUid, sosLane = sosLane)
                is OutPayload.CotXml -> gateway.sendCotXml(p.xml, p.ingestLocal, p.relayToNetwork, sosLane = sosLane)
                is OutPayload.Marker -> gateway.publishMarker(p.spec)
                is OutPayload.MarkerClear -> gateway.clearMarker(p.markerId)
                is OutPayload.Alert -> gateway.raiseAlert(p.title, p.message, net.marshalwatch.bridge.AlertSeverity.CRITICAL, "mw-sos")
                is OutPayload.LaunchWearTakSos -> if (effects.launchWearTakSos()) Dispatch.Admitted else Dispatch.Failed("launch failed")
            }
            send(Cmd.DispatchDone(item.id, r))
        }
    }

    private fun persistSquad(now: Long) = store.saveSquad(SquadFile(squad.all(), waypoints.all()))

    // ---- snapshot ----

    private fun targetPos(): GeoPoint? = buildTarget(clock())?.pos

    private fun buildTarget(now: Long): TargetView? {
        val (kind, id) = target ?: return null
        val me = self.pos
        fun tv(label: String, pos: GeoPoint, ageS: Int) =
            TargetView(kind, id, label, pos, me?.let { Geo.bearingDeg(it, pos) }, me?.let { Geo.distanceM(it, pos) }, ageS)
        return when (kind) {
            "MEMBER" -> squad[id]?.let { tv(it.callsign, it.pos, ((now - it.receivedAtMs) / 1000).toInt()) }
            "WAYPOINT" -> waypoints[id]?.let { w -> w.pos?.let { tv(w.title, it, ((now - w.createdAtMs) / 1000).toInt()) } }
            "ALERT" -> alerts.resolve(id)?.let { a ->
                // Prefer the sender's live PLI position over the alert's fire-time position.
                val pos = a.fromUid?.let { squad[it]?.pos } ?: a.pos
                pos?.let { tv(a.fromCallsign, it, ((now - a.updatedAtMs) / 1000).toInt()) }
            }
            else -> null
        }
    }

    private fun emit() {
        val now = clock()
        val me = self.pos
        val members = squad.all().map { m ->
            MemberView(
                uid = m.uid, callsign = m.callsign,
                bearingDeg = me?.let { Geo.bearingDeg(it, m.pos) }, distanceM = me?.let { Geo.distanceM(it, m.pos) },
                ageS = ((now - m.receivedAtMs) / 1000).toInt(), freshness = m.freshness(now),
                emergency = m.emergencyActive, batteryPct = m.batteryPct, hrBpm = m.hrBpm,
            )
        }.sortedWith(compareByDescending<MemberView> { it.emergency }.thenBy { it.distanceM ?: Double.MAX_VALUE })
        val active = alerts.active()
        val sosState = sos.state
        val home = when {
            sosState != null && sosState.phase != SosPhase.IDLE -> Screen.S2
            active.any { it.kind.takesOver } -> Screen.S10
            else -> Screen.S0
        }
        val pending = outbox.all().filter { it.state == OutState.PENDING && it.attempts == 0 && it.notBeforeMs > now }
            .map { PendingView(it.id, it.label, it.notBeforeMs, it.kind) }
        val bc = gateway.counters.value
        val s = LauncherSnapshot(
            seq = ++seq, atMs = now, self = self, members = members, alerts = active, sos = sosState,
            target = buildTarget(now), link = link.health(now), outboxDepth = outbox.depth(), outboxExpired = outbox.expiredCount(),
            mode = settings.mode, profile = profile, homeScreen = home,
            counters = Counters(bc.droppedInbound, CotParser.parseErrors.get(), bc.binderDeaths, watchdog.relaunches, sensorsOff, dozeExempt, watchdog.crashLoop),
            waypoints = waypoints.all(),
            checkIn = CheckInView(checkInRoundUntil > now, checkedIn.toList(), checkInSentAt),
            pending = pending, chatUnread = chatUnread, hrHistory = hrHistory.toList(),
            fallDetectArmed = settings.fallDetect, ackCallsigns = settings.ackCallsigns,
        )
        _snapshot.value = s
        effects.onSnapshot(s)
    }
}

/** Optional effect: opening WearTAK screens from S1 (10 o'clock) or S6. */
interface WearTakOpener {
    fun openWearTak(where: String, targetPos: GeoPoint?)
}
