package net.marshalwatch.bridge

import android.os.IBinder
import android.util.Log
import com.weartak.plugin.sdk.aidl.IWearTakPluginControl
import com.weartak.plugin.sdk.host.v1.IWearTakHostServices

/** The host binders we got in initializePlugin*, plus a death watch on the control binder. */
internal class HostLink(
    val control: IWearTakPluginControl,
    val services: IWearTakHostServices?,
    private val onDied: () -> Unit,
) {
    private val recipient = IBinder.DeathRecipient { onDied() }
    @Volatile private var linked = false

    fun link() {
        linked = runCatching { control.asBinder().linkToDeath(recipient, 0); true }
            .onFailure { Log.w("MW-Bridge", "linkToDeath failed: host already dead", it); onDied() }
            .getOrDefault(false)
    }

    fun unlink() {
        if (linked) runCatching { control.asBinder().unlinkToDeath(recipient, 0) }
        linked = false
    }
}
