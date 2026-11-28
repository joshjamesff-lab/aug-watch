package net.marshalwatch.bridge

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Exported service WearTAK binds (action PLUGIN_SERVICE, permission BIND_PLUGIN). Runs in :svc. */
class WearTakPluginService : Service() {
    private lateinit var binder: PluginBinder

    override fun onCreate() {
        super.onCreate()
        BridgeHub.attach(applicationContext)
        binder = PluginBinder(applicationContext)
        BridgeHub.binder = binder
        // Ask the launcher to bring up CoreService (FGS). Relies on the watch4-kit Doze allowlist
        // for the background-start exemption (lifecycle §2.1).
        BridgeHub.Hooks.onPluginServiceCreated?.invoke(this)
    }

    override fun onBind(intent: Intent?): IBinder {
        BridgeHub.onBound()
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        BridgeHub.onUnbound()
        return false
    }
}
