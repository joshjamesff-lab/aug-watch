package net.marshalwatch.bridge

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.weartak.plugin.sdk.aidl.IWearTakHostCallback
import com.weartak.plugin.sdk.aidl.IWearTakPlugin
import com.weartak.plugin.sdk.aidl.IWearTakPluginControl
import com.weartak.plugin.sdk.model.HostSettingsParcel
import com.weartak.plugin.sdk.model.PluginCapabilitiesParcel
import com.weartak.plugin.sdk.model.PluginInfoParcel
import com.weartak.plugin.sdk.model.PluginInitParcel
import com.weartak.plugin.sdk.model.PluginLifecycleState
import com.weartak.plugin.sdk.model.PluginStatusParcel
import com.weartak.plugin.sdk.model.SettingsApplyResultParcel
import com.weartak.plugin.sdk.v2.aidl.IWearTakPluginHostControlV2
import com.weartak.plugin.sdk.v3.WearTakPluginV3Contract
import com.weartak.plugin.sdk.v3.aidl.IWearTakPluginHostControlV3

/**
 * IWearTakPlugin implementation. Method set read from the SDK AAR in SP0 (all 21 methods).
 *
 * Admission [WA §2.2]: getPluginInfo().pluginId == packageName == our calling package, a fleet-wide
 * signing key (TOFU pin), init must return fast (host timeout 10 s; we do no I/O here).
 *
 * TODO(verify-on-device): the host at the pinned SDK commit a4402855 also calls buildPliDetails(),
 * which is newer than this AAR, but only for the HAIL package. If WearTAK logs an unknown
 * transaction for us, rebuild against the SDK at that commit (ci/build_plugin_sdk.py).
 */
internal class PluginBinder(private val context: Context) : IWearTakPlugin.Stub() {
    private val tag = "MW-PluginBinder"
    private val schema = PluginSchema(context)
    @Volatile private var lifecycle = PluginLifecycleState.BOUND
    @Volatile private var callback: IWearTakHostCallback? = null

    /** Only WearTAK (or ourselves, for smoke tests) may drive the plugin. */
    private fun checkHost() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val pkgs = context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (SdkKeys.WEARTAK_PACKAGE !in pkgs && pkgs.none { it.startsWith(SdkKeys.WEARTAK_PACKAGE + ".") }) {
            Log.w(tag, "rejecting caller uid=$uid pkgs=$pkgs")
            throw SecurityException("Marshal launcher plugin only accepts WearTAK")
        }
    }

    override fun getPluginInfo(): PluginInfoParcel = PluginInfoParcel(
        context.packageName, // pluginId must equal packageName
        "Marshal launcher",
        versionName(),
        context.packageName,
        "Safety-marshal quick actions: SOS, squad, comms",
    )

    private fun versionName(): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    override fun getCapabilities() = PluginCapabilitiesParcel(
        hostedSettingsUi = true,
        externalSettingsActivity = false,
        hostedMainUi = true,
        externalMainActivity = false,
        cotReadyEvents = false,
        mapLayers = false,
        deviceIntegration = false,
        sharedMemory = false,
    )

    override fun getApiVersion(): Int = WearTakPluginV3Contract.CONTRACT_API_VERSION

    override fun getStatus() = PluginStatusParcel(lifecycle, BridgeHub.Hooks.statusLine(), 0, Bundle())

    override fun initializePlugin(init: PluginInitParcel?, control: IWearTakPluginControl?) = initialize(1, init, control)

    override fun initializePluginV2(init: PluginInitParcel?, control: IWearTakPluginControl?, controlV2: IWearTakPluginHostControlV2?) =
        initialize(2, init, control)

    override fun initializePluginV3(
        init: PluginInitParcel?,
        control: IWearTakPluginControl?,
        controlV2: IWearTakPluginHostControlV2?,
        controlV3: IWearTakPluginHostControlV3?,
    ) = initialize(3, init, control)

    private fun initialize(version: Int, init: PluginInitParcel?, control: IWearTakPluginControl?) {
        checkHost()
        if (init != null && init.pluginIdExpected != context.packageName) {
            Log.w(tag, "host expected plugin id ${init.pluginIdExpected}, we are ${context.packageName}")
        }
        BridgeHub.onInitialized(version, init, control)
        lifecycle = PluginLifecycleState.READY
    }

    override fun startPlugin() { checkHost(); lifecycle = PluginLifecycleState.RUNNING; BridgeHub.onStarted() }
    override fun stopPlugin() { checkHost(); lifecycle = PluginLifecycleState.STOPPED; BridgeHub.onStopped() }
    override fun shutdownPlugin() { checkHost(); lifecycle = PluginLifecycleState.SHUTDOWN; BridgeHub.onStopped() }

    override fun registerHostCallback(cb: IWearTakHostCallback?) { checkHost(); callback = cb }
    override fun unregisterHostCallback(cb: IWearTakHostCallback?) { checkHost(); if (callback?.asBinder() == cb?.asBinder()) callback = null }

    override fun getSettingsSchema() = schema.settingsSchema()
    override fun getSettingsValues(): Bundle = schema.values()
    override fun applySettings(values: Bundle?) { checkHost(); if (schema.apply(values)) notifyValuesChanged() }

    override fun applySettingsWithResult(values: Bundle?, applyMode: Int): SettingsApplyResultParcel {
        checkHost()
        val changed = schema.apply(values)
        if (changed) notifyValuesChanged()
        return SettingsApplyResultParcel(true, applyMode, schema.values(), false, changed, emptyList(), emptyList())
    }

    override fun onHostSettingsChanged(hostSettings: HostSettingsParcel?) {
        checkHost()
        hostSettings?.let(BridgeHub::onHostSettings)
    }

    override fun getMainUiSchema() = schema.mainUi()
    override fun getMainUiState() = Bundle()

    override fun invokeMainUiAction(actionId: String?, args: Bundle?) {
        checkHost()
        when (actionId) {
            SdkKeys.ACTION_COT_INBOUND -> if (schema.inboundEnabled()) BridgeHub.onCot(Dir.INBOUND, args)
            SdkKeys.ACTION_COT_OUTBOUND -> BridgeHub.onCot(Dir.OUTBOUND, args)
            SdkKeys.ACTION_OPEN_LAUNCHER -> BridgeHub.openLauncher()
            else -> Log.d(tag, "unknown main UI action $actionId")
        }
    }

    /** Tell WearTAK the main-UI card text changed (outbox depth, link). Cheap, oneway-ish. */
    fun notifyMainUiChanged() { runCatching { callback?.onPluginMainUiSchemaChanged() } }
    private fun notifyValuesChanged() { runCatching { callback?.onPluginSettingsValuesChanged() } }
}
