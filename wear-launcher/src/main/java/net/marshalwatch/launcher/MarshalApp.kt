package net.marshalwatch.launcher

import android.app.Application
import net.marshalwatch.bridge.BridgeHub
import net.marshalwatch.launcher.svc.CoreGraph
import net.marshalwatch.launcher.svc.CoreService

/**
 * Runs in both processes (D14). Only :svc builds the CoreGraph; the UI process stays light.
 * Application.onCreate runs before any component, so the bridge hooks are in place before
 * WearTAK can bind the plugin service.
 */
class MarshalApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!isSvcProcess()) return
        BridgeHub.Hooks.onPluginServiceCreated = { ctx -> CoreService.start(ctx, "plugin-bind") }
        BridgeHub.Hooks.onOpenLauncher = { ctx -> CoreGraph.get(ctx).effects.openSelfLauncher() }
        BridgeHub.Hooks.statusLine = { CoreGraph.peek()?.statusLine() ?: "Starting" }
        CoreGraph.get(this)
    }

    private fun isSvcProcess() = getProcessName().endsWith(":svc")
}
