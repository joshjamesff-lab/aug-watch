package net.marshalwatch.bridge

/**
 * Wire keys WearTAK reads or writes that are NOT constants in the checked-in SDK AAR (468136c).
 * Taken from the host source (HostControlImpl, PluginCotIngress/Egress, HostServicesContract)
 * during spike SP0. See phase4/sp0-sdk-findings.md.
 */
internal object SdkKeys {
    const val WEARTAK_PACKAGE = "com.aitech.weartak_civ"

    // Settings fields the host looks for by id (TOGGLE type), and the actions it then invokes.
    const val SETTING_RECEIVE_INBOUND_COT = "receiveInboundCot"
    const val SETTING_FORWARD_OUTBOUND_COT = "forwardOutboundCot"
    const val ACTION_COT_INBOUND = "cot.inbound"
    const val ACTION_COT_OUTBOUND = "cot.outbound"
    const val KEY_XML = "xml"
    const val KEY_SOURCE = "source"
    const val KEY_RECEIVED_AT = "receivedAt"

    // requestCotDispatch payloads
    const val FORMAT_CHAT = "chat"
    const val FORMAT_COT_XML = "cot_xml"
    const val KEY_CHAT_MESSAGE = "message"
    const val KEY_CHAT_ROOM_UID = "roomUid"
    const val KEY_CHAT_ROOM_TITLE = "roomTitle"
    const val KEY_INGEST_LOCAL = "ingestLocal"          // host default: true
    const val KEY_RELAY_TO_NETWORK = "relayToNetwork"   // host default: true (direct TAK servers only)
    const val MAX_CHAT_LENGTH = 4000

    // PluginInitParcel.hostExtras flags
    const val HOST_EXTRA_CHAT_DISPATCH_V1 = "chatDispatchV1"
    const val HOST_EXTRA_COT_ROUTING_V1 = "cotDispatchRoutingV1"
    const val HOST_EXTRA_SERVICES_BINDER = "com.weartak.plugin.host.services.v1"
    const val HOST_EXTRA_SERVICES_VERSION = "com.weartak.plugin.host.services.version"

    /** In DeviceStatusParcel.telemetry. In SDK source since cfbab36, not in the 468136c AAR constants. */
    const val KEY_TAK_UID = "takUid"

    // IWearTakHostServices.requestMapAction
    const val MAP_ACTION = "action"
    const val MAP_UID = "uid"
    const val MAP_LABEL = "label"
    const val MAP_LAT = "latitude"
    const val MAP_LON = "longitude"
    const val MAP_BLOODHOUND = "bloodhound"
    const val MAP_BLOODHOUND_STOP = "bloodhound.stop"
    const val MAP_TARGET = "target"
    const val MAP_STATUS = "status"
    const val MAP_STATUS_OK = "ok"

    /** Our own main-UI action id, shown as a button on WearTAK's plugin page. */
    const val ACTION_OPEN_LAUNCHER = "open"
}
