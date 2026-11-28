package net.marshalwatch.launcher.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import net.marshalwatch.core.ICoreListener
import net.marshalwatch.core.ILauncherCore
import net.marshalwatch.cot.ProtoCodec
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent
import net.marshalwatch.launcher.svc.CoreBinderService

/**
 * UI-process side of ILauncherCore. On disconnect the last snapshot stays (shown greyed) and we
 * rebind with backoff 0.5 / 1 / 2 s (architecture §4.3). UI code never imports bridge or SDK types.
 */
class CoreClient(private val ctx: Context) {
    private val _snapshot = MutableStateFlow<LauncherSnapshot?>(null)
    val snapshot: StateFlow<LauncherSnapshot?> = _snapshot
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<UiEvent> = _events

    private var core: ILauncherCore? = null
    private val main = Handler(Looper.getMainLooper())
    private var backoffMs = 500L
    private var wanted = false

    private val listener = object : ICoreListener.Stub() {
        override fun onSnapshot(snapshot: ByteArray?) { ProtoCodec.snapshot(snapshot)?.let { _snapshot.value = it } }
        override fun onEvent(uiEvent: ByteArray?) { ProtoCodec.event(uiEvent)?.let { _events.tryEmit(it) } }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val c = ILauncherCore.Stub.asInterface(binder)
            core = c
            backoffMs = 500
            runCatching {
                ProtoCodec.snapshot(c.snapshot())?.let { _snapshot.value = it }
                c.register(listener)
            }
            _connected.value = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            core = null
            _connected.value = false
            if (wanted) main.postDelayed({ rebind() }, backoffMs.also { backoffMs = (it * 2).coerceAtMost(2_000) })
        }
    }

    fun bind() {
        wanted = true
        ctx.bindService(Intent(ctx, CoreBinderService::class.java), conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
    }

    private fun rebind() {
        if (!wanted) return
        runCatching { ctx.unbindService(conn) }
        bind()
    }

    fun unbind() {
        wanted = false
        runCatching { core?.unregister(listener) }
        runCatching { ctx.unbindService(conn) }
        core = null
        _connected.value = false
    }

    fun send(c: UiCommand) {
        val bytes = ProtoCodec.encode(UiCommand.serializer(), c)
        runCatching { core?.command(bytes) }
    }

    /** A0 pulls once per onUpdateAmbient instead of being pushed to. */
    fun pull() { runCatching { core?.snapshot() }.getOrNull()?.let { ProtoCodec.snapshot(it)?.let { s -> _snapshot.value = s } } }
}
