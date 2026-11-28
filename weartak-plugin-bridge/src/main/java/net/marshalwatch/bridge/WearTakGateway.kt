package net.marshalwatch.bridge

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.marshalwatch.cot.model.MarkerSpec

/** What :wear-launcher sees of WearTAK (architecture §3.2). No SDK types cross this line. */
interface WearTakGateway {
    val link: StateFlow<HostLinkState>
    val inbound: Flow<RawCot>
    val outbound: Flow<RawCot>
    val hostApi: StateFlow<HostApi?>
    val counters: StateFlow<BridgeCounters>

    suspend fun deviceStatus(sosLane: Boolean = false): DeviceStatus?
    suspend fun isCotConnected(): Boolean?
    suspend fun sendChat(text: String, roomUid: String? = null, roomTitle: String? = null, sosLane: Boolean = false): Dispatch
    suspend fun sendCotXml(xml: String, ingestLocal: Boolean, relayToNetwork: Boolean, sosLane: Boolean = false): Dispatch
    suspend fun publishMarker(m: MarkerSpec): Dispatch
    suspend fun updateMarker(m: MarkerSpec): Dispatch
    suspend fun clearMarker(markerId: String): Dispatch
    suspend fun raiseAlert(title: String, message: String, severity: AlertSeverity, channelId: String): Dispatch
    suspend fun mapAction(a: MapAction): Dispatch
    suspend fun toast(text: String): Dispatch
}

enum class HostLinkState { NOT_INSTALLED, UNBOUND, BOUND, INITIALIZED, STARTED, STOPPED, DEAD }

enum class Dir { INBOUND, OUTBOUND }

data class RawCot(val xml: String, val source: String?, val receivedAtMs: Long, val direction: Dir)

data class HostApi(
    val hostVersion: Int,             // v1/v2/v3 initialise path the host used
    val hostPackage: String,
    val chatDispatch: Boolean,        // hostExtras["chatDispatchV1"]
    val cotRouting: Boolean,          // hostExtras["cotDispatchRoutingV1"]: ingestLocal/relayToNetwork honoured
    val hasHostServices: Boolean,
    val extrasKeys: Set<String>,      // logged by smoke test 1 for SP0
)

/** DeviceStatusParcel(online, summary, telemetry). SP0: the Phase 3 doc's flat Bundle was wrong. */
data class DeviceStatus(
    val online: Boolean,
    val summary: String?,
    val batteryPercent: Int?,
    val takConnected: Boolean?,
    val sitxConnected: Boolean?,
    val heartRateBpm: Int?,
    val locationAvailable: Boolean?,
    val lat: Double?,
    val lon: Double?,
    val callsign: String?,
    val takUid: String?,
    val snapshotTimeMs: Long?,
)

/** INFO/WARNING/CRITICAL. TODO(verify-on-device): host passes severity through as an int "priority"; SP2. */
enum class AlertSeverity(val sdkValue: Int) { INFO(0), WARNING(1), CRITICAL(2) }

sealed interface MapAction {
    data class Bloodhound(val uid: String, val label: String, val lat: Double, val lon: Double) : MapAction
    data class Target(val uid: String, val label: String, val lat: Double, val lon: Double) : MapAction
    data object BloodhoundStop : MapAction
}

sealed interface Dispatch {
    /** Host accepted the call. NOT delivery: WearTAK's control calls are void and fire-and-forget. */
    data object Admitted : Dispatch
    data class Rejected(val reason: String) : Dispatch
    data object HostUnavailable : Dispatch
    data object Timeout : Dispatch
    data class Failed(val error: String) : Dispatch
}

data class BridgeCounters(
    val droppedInbound: Long = 0,
    val binderDeaths: Int = 0,
    val inboundTotal: Long = 0,
    val outboundTotal: Long = 0,
    val lastInboundAtMs: Long? = null,
    val lastBindAtMs: Long? = null,
)
