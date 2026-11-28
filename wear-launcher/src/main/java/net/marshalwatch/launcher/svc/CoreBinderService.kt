package net.marshalwatch.launcher.svc

import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import net.marshalwatch.core.ICoreListener
import net.marshalwatch.core.ILauncherCore
import net.marshalwatch.cot.ProtoCodec
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent
import net.marshalwatch.launcher.svc.engine.Cmd

/**
 * Bound by the UI process. Kept apart from CoreService so binding never implicitly starts the FGS.
 * Snapshots are pushed coalesced (≤1 Hz, ≤0.5 Hz in LOW/CRITICAL); UiEvents go out immediately.
 */
class CoreBinderService : Service() {
    private lateinit var graph: CoreGraph
    private var pushJob: Job? = null

    private val binder = object : ILauncherCore.Stub() {
        override fun snapshot(): ByteArray = ProtoCodec.encode(LauncherSnapshot.serializer(), graph.engine.snapshot.value)
        override fun register(l: ICoreListener?) { l?.let { graph.listeners.register(it) } }
        override fun unregister(l: ICoreListener?) {
            l?.let { graph.listeners.unregister(it) }
            if (graph.listeners.registeredCallbackCount == 0) graph.uiForeground = false
        }
        override fun command(uiCommand: ByteArray?) {
            ProtoCodec.command(uiCommand)?.let { cmd ->
                if (cmd is UiCommand.UiVisible) graph.uiForeground = cmd.visible && !cmd.ambient
                graph.engine.send(Cmd.Ui(cmd))
            }
        }
    }

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        graph = CoreGraph.get(this)
        pushJob = graph.scope.launch {
            graph.engine.snapshot.sample(1_000).collect { s ->
                if (s.profile >= PowerProfile.LOW && s.seq % 2 == 0L) return@collect
                broadcastSnapshot(graph, s)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        pushJob?.cancel()
        super.onDestroy()
    }

    companion object {
        fun broadcastSnapshot(graph: CoreGraph, s: LauncherSnapshot) {
            val bytes = ProtoCodec.encode(LauncherSnapshot.serializer(), s)
            graph.listeners.broadcastSafely { it.onSnapshot(bytes) }
        }

        fun broadcastEvent(graph: CoreGraph, e: UiEvent) {
            val bytes = ProtoCodec.encode(UiEvent.serializer(), e)
            graph.listeners.broadcastSafely { it.onEvent(bytes) }
        }

        private inline fun android.os.RemoteCallbackList<ICoreListener>.broadcastSafely(f: (ICoreListener) -> Unit) {
            synchronized(this) {
                val n = beginBroadcast()
                try {
                    for (i in 0 until n) runCatching { f(getBroadcastItem(i)) }
                } finally {
                    finishBroadcast()
                }
            }
        }
    }
}
