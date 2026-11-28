package net.marshalwatch.bridge

import android.content.Context
import android.os.Bundle
import com.weartak.plugin.sdk.MainUiActionContract
import com.weartak.plugin.sdk.model.MainUiCardParcel
import com.weartak.plugin.sdk.model.MainUiCardTypes
import com.weartak.plugin.sdk.model.PluginMainUiSchemaParcel
import com.weartak.plugin.sdk.model.SettingsFieldParcel
import com.weartak.plugin.sdk.model.SettingsFieldTypes
import com.weartak.plugin.sdk.model.SettingsSchemaParcel

/**
 * Settings + hosted main-UI schema shown in WearTAK > Tool Preferences > Plugins > Marshal launcher.
 *
 * SP0: the host forwards CoT only to plugins whose schema DECLARES the TOGGLE field and whose
 * getSettingsValues() returns true for it (PluginSettingsCoordinator.invokeCotOnPluginsWithSetting).
 * So the values bundle, not just the schema default, must say true. We persist the wearer's choice.
 */
internal class PluginSchema(context: Context) {
    private val prefs = context.getSharedPreferences("mw_plugin_settings", Context.MODE_PRIVATE)

    fun settingsSchema() = SettingsSchemaParcel(
        1,
        "Marshal launcher",
        listOf(
            toggle(SdkKeys.SETTING_RECEIVE_INBOUND_COT, "Share received CoT with launcher", "Squad view, SOS and ACKs need this ON"),
            toggle(SdkKeys.SETTING_FORWARD_OUTBOUND_COT, "Share sent CoT with launcher", "Lets the launcher confirm SOS/chat left the watch"),
        ),
    )

    private fun toggle(id: String, label: String, help: String) = SettingsFieldParcel(
        fieldId = id,
        label = label,
        fieldType = SettingsFieldTypes.TOGGLE,
        defaultValueLiteral = "true",
        helpText = help,
    )

    fun values(): Bundle = Bundle().apply {
        putBoolean(SdkKeys.SETTING_RECEIVE_INBOUND_COT, prefs.getBoolean(SdkKeys.SETTING_RECEIVE_INBOUND_COT, true))
        putBoolean(SdkKeys.SETTING_FORWARD_OUTBOUND_COT, prefs.getBoolean(SdkKeys.SETTING_FORWARD_OUTBOUND_COT, true))
    }

    /** Returns true if anything changed. */
    fun apply(values: Bundle?): Boolean {
        if (values == null) return false
        var changed = false
        val e = prefs.edit()
        for (k in listOf(SdkKeys.SETTING_RECEIVE_INBOUND_COT, SdkKeys.SETTING_FORWARD_OUTBOUND_COT)) {
            if (values.containsKey(k)) {
                val v = values.getBoolean(k, true)
                if (prefs.getBoolean(k, true) != v) { e.putBoolean(k, v); changed = true }
            }
        }
        e.apply()
        return changed
    }

    fun inboundEnabled() = prefs.getBoolean(SdkKeys.SETTING_RECEIVE_INBOUND_COT, true)

    fun mainUi(): PluginMainUiSchemaParcel = PluginMainUiSchemaParcel(
        1,
        listOf(
            MainUiCardParcel(MainUiCardTypes.STATUS, "status", "Marshal launcher", BridgeHub.Hooks.statusLine(), Bundle()),
            MainUiCardParcel(
                MainUiCardTypes.ACTION, "open", "Open launcher", "",
                MainUiActionContract.createContent(SdkKeys.ACTION_OPEN_LAUNCHER, "Open launcher", true, emptyMap()),
            ),
        ),
    )
}
