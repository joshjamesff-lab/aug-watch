package net.marshalwatch.launcher.svc

import android.content.Context
import android.os.RemoteCallbackList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import net.marshalwatch.bridge.BridgeHub
import net.marshalwatch.core.ICoreListener
import net.marshalwatch.cot.model.LinkLevel
import net.marshalwatch.launcher.svc.engine.Cmd
import net.marshalwatch.launcher.svc.engine.Engine

/**
 * Manual DI root, one per :svc process (D14). Plugin service, complication services, receivers
 * and CoreService may each be the first thing to start; all go through [get].
 */
class CoreGraph private constructor(val app: Context) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val eventLog = EventLog(app)
    val store = FileStore(app, eventLog)
    val listeners = RemoteCallbackList<ICoreListener>()
    @Volatile var uiForeground: Boolean = false
    val haptics = Haptics(app)
    val complications = ComplicationPublisher(app)
    val notifier = OngoingNotifier(app)
    val effects = AndroidEffects(app, this)
    val engine = Engine(BridgeHub, store, effects)
    val hr = HrMonitor(app) { bpm, at -> engine.send(Cmd.Hr(bpm, at)) }
    val fall = FallDetector(app, eventLog) { engine.send(Cmd.ManDown) }
    val governor = BatteryGovernor(app) { engine.send(it) }

    private fun start() {
        BridgeHub.attach(app)
        engine.start(scope, BridgeHub.hostSettings)
        governor.start()
        fall.observe(scope, engine.snapshot)
        hr.start(scope, engine.snapshot)
        eventLog.append("CoreGraph started pid=${android.os.Process.myPid()}")
    }

    fun statusLine(): String {
        val s = engine.snapshot.value
        val fresh = s.members.count { it.freshness == net.marshalwatch.cot.model.Freshness.FRESH }
        val link = when (s.link.level) { LinkLevel.OK -> "LINK OK"; LinkLevel.STALE -> "LINK ?"; else -> "LINK LOST" }
        val sos = s.sos?.let { " · SOS ${it.phase}" } ?: ""
        return "SQD $fresh/${s.members.size} · $link · OUT ${s.outboxDepth}$sos"
    }

    companion object {
        @Volatile private var instance: CoreGraph? = null

        fun get(context: Context): CoreGraph = instance ?: synchronized(this) {
            instance ?: CoreGraph(context.applicationContext).also { instance = it; it.start() }
        }

        fun peek(): CoreGraph? = instance
    }
}
