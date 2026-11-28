package net.marshalwatch.bridge

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.weartak.plugin.sdk.DeviceStatusContract
import com.weartak.plugin.sdk.MarkerContract
import com.weartak.plugin.sdk.aidl.IWearTakPluginControl
import com.weartak.plugin.sdk.host.v1.IWearTakHostServices
import com.weartak.plugin.sdk.model.AlertRequestParcel
import com.weartak.plugin.sdk.model.CotRequestParcel
import com.weartak.plugin.sdk.model.HostSettingsParcel
import com.weartak.plugin.sdk.model.MarkerParcel
import com.weartak.plugin.sdk.model.PluginInitParcel
import com.weartak.plugin.sdk.model.ToastRequestParcel
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import net.marshalwatch.cot.model.MarkerSpec
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

/** What WearTAK last told us about itself via onHostSettingsChanged (pushed, no polling). */
data class HostSettingsSnapshot(
    val callsign: String?,
    val team: String?,
    val role: String?,
    val takConnected: Boolean,
    val sitxConnected: Boolean,
    val cotConnected: Boolean,
    val reportingIntervalSecs: Int,
    val atMs: Long,
)

/**
 * Process singleton in :svc. Owns the host binders, the link state and the CoT streams, and
 * implements [WearTakGateway] for the engine. Never lets a RemoteException escape.
 *
 * Threading (architecture §3.2): Binder threads only enqueue. Outbound host calls run on two lanes,
 * SOS (single thread, SOS dispatch + deviceStatus during SOS only) and general (2 threads), so a hung
 * Binder transaction can't block an SOS. Each call is awaited ≤3 s; a late result is logged and dropped.
 */
object BridgeHub : WearTakGateway {
    private const val TAG = "MW-Bridge"
    private const val CALL_TIMEOUT_MS = 3_000L

    /** Hooks installed by :wear-launcher's MarshalApp (the bridge can't see launcher classes). */
    object Hooks {
        @Volatile var onPluginServiceCreated: ((Context) -> Unit)? = null
        @Volatile var onOpenLauncher: ((Context) -> Unit)? = null
        @Volatile var statusLine: () -> String = { "Starting" }
    }

    @Volatile private var appContext: Context? = null
    @Volatile private var host: HostLink? = null
    @Volatile internal var binder: PluginBinder? = null

    /** Ask WearTAK to re-read our plugin card (status line changed). */
    fun refreshPluginCard() { binder?.notifyMainUiChanged() }

    private val _link = MutableStateFlow(HostLinkState.UNBOUND)
    override val link: StateFlow<HostLinkState> = _link.asStateFlow()

    private val _hostApi = MutableStateFlow<HostApi?>(null)
    override val hostApi: StateFlow<HostApi?> = _hostApi.asStateFlow()

    private val _hostSettings = MutableStateFlow<HostSettingsSnapshot?>(null)
    val hostSettings: StateFlow<HostSettingsSnapshot?> = _hostSettings.asStateFlow()

    private val _counters = MutableStateFlow(BridgeCounters())
    override val counters: StateFlow<BridgeCounters> = _counters.asStateFlow()

    // SharedFlow (not a Channel) so the engine and the smoke tests can both observe the stream.
    private val _inbound = MutableSharedFlow<RawCot>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val inbound: Flow<RawCot> = _inbound.asSharedFlow()
    private val _outbound = MutableSharedFlow<RawCot>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val outbound: Flow<RawCot> = _outbound.asSharedFlow()

    private val sosLane = Executors.newSingleThreadExecutor { r -> Thread(r, "mw-bridge-sos") }
    private val generalLane = Executors.newFixedThreadPool(2) { r -> Thread(r, "mw-bridge-gen") }

    fun attach(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        refreshInstalled()
    }

    fun refreshInstalled() {
        val ctx = appContext ?: return
        val installed = WearTakPresence.isInstalled(ctx)
        _link.update { cur ->
            when {
                !installed -> HostLinkState.NOT_INSTALLED
                cur == HostLinkState.NOT_INSTALLED -> HostLinkState.UNBOUND
                else -> cur
            }
        }
    }

    // ---- lifecycle, called from PluginBinder / WearTakPluginService ----

    internal fun onBound() {
        _counters.update { it.copy(lastBindAtMs = System.currentTimeMillis()) }
        _link.value = HostLinkState.BOUND
        Log.i(TAG, "bound by WearTAK")
    }

    internal fun onInitialized(
        version: Int,
        init: PluginInitParcel?,
        control: IWearTakPluginControl?,
    ) {
        if (control == null) {
            Log.w(TAG, "initialize v$version without control binder")
            return
        }
        val extras: Bundle = init?.hostExtras ?: Bundle()
        val servicesBinder: IBinder? = runCatching { extras.getBinder(SdkKeys.HOST_EXTRA_SERVICES_BINDER) }.getOrNull()
        val services = servicesBinder?.let { IWearTakHostServices.Stub.asInterface(it) }
        val newHost = HostLink(control, services) { onBinderDied() }
        host?.unlink()
        host = newHost
        newHost.link()
        _hostApi.value = HostApi(
            hostVersion = version,
            hostPackage = init?.hostPackageName ?: SdkKeys.WEARTAK_PACKAGE,
            chatDispatch = extras.getBoolean(SdkKeys.HOST_EXTRA_CHAT_DISPATCH_V1, false),
            cotRouting = extras.getBoolean(SdkKeys.HOST_EXTRA_COT_ROUTING_V1, false),
            hasHostServices = services != null,
            extrasKeys = extras.keySet().toSet(),
        )
        _link.value = HostLinkState.INITIALIZED
        Log.i(TAG, "initialized v$version extras=${extras.keySet()}")
    }

    internal fun onStarted() { _link.value = HostLinkState.STARTED; Log.i(TAG, "started") }
    internal fun onStopped() { _link.value = HostLinkState.STOPPED; Log.i(TAG, "stopped") }

    internal fun onUnbound() {
        host?.unlink()
        host = null
        _link.value = if (appContext?.let { WearTakPresence.isInstalled(it) } == false) HostLinkState.NOT_INSTALLED else HostLinkState.UNBOUND
        Log.i(TAG, "unbound -> ${_link.value}")
    }

    private fun onBinderDied() {
        Log.w(TAG, "WearTAK control binder died")
        host = null
        _counters.update { it.copy(binderDeaths = it.binderDeaths + 1) }
        _link.value = HostLinkState.DEAD
    }

    internal fun onHostSettings(s: HostSettingsParcel) {
        _hostSettings.value = HostSettingsSnapshot(
            callsign = s.callsign.ifBlank { null }, team = s.team.ifBlank { null }, role = s.role.ifBlank { null },
            takConnected = s.takConnected, sitxConnected = s.sitxConnected, cotConnected = s.cotConnected,
            reportingIntervalSecs = s.reportingIntervalSecs, atMs = System.currentTimeMillis(),
        )
    }

    /** Binder thread. Enqueue only, never parse here. */
    internal fun onCot(direction: Dir, args: Bundle?) {
        val xml = args?.getString(SdkKeys.KEY_XML) ?: return
        val now = System.currentTimeMillis()
        val raw = RawCot(
            xml = xml,
            source = args.getString(SdkKeys.KEY_SOURCE),
            receivedAtMs = args.getLong(SdkKeys.KEY_RECEIVED_AT, now).takeIf { it > 0 } ?: now,
            direction = direction,
        )
        val flow = if (direction == Dir.INBOUND) _inbound else _outbound
        val lost = flow.subscriptionCount.value == 0
        flow.tryEmit(raw)
        _counters.update {
            if (direction == Dir.INBOUND) {
                it.copy(inboundTotal = it.inboundTotal + 1, lastInboundAtMs = now, droppedInbound = it.droppedInbound + if (lost) 1 else 0)
            } else {
                it.copy(outboundTotal = it.outboundTotal + 1)
            }
        }
    }

    internal fun openLauncher() {
        val ctx = appContext ?: return
        Hooks.onOpenLauncher?.invoke(ctx)
    }

    // ---- outbound calls ----

    private suspend fun dispatch(sos: Boolean = false, what: String, block: (HostLink) -> Unit): Dispatch {
        val h = host
        if (h == null || _link.value != HostLinkState.STARTED) return Dispatch.HostUnavailable
        val future = CompletableFuture.supplyAsync({
            try {
                block(h); Dispatch.Admitted
            } catch (e: android.os.DeadObjectException) {
                onBinderDied(); Dispatch.Failed("dead: $what")
            } catch (e: RemoteException) {
                Dispatch.Failed("remote: ${e.message}")
            } catch (e: SecurityException) {
                Dispatch.Rejected("security: ${e.message}")
            } catch (e: IllegalArgumentException) {
                Dispatch.Rejected("invalid: ${e.message}")
            } catch (e: RuntimeException) {
                Dispatch.Failed("${e.javaClass.simpleName}: ${e.message}")
            }
        }, if (sos) sosLane else generalLane)
        return try {
            withTimeout(CALL_TIMEOUT_MS) { future.await() }
        } catch (e: TimeoutCancellationException) {
            future.whenComplete { r, _ -> Log.w(TAG, "late result for $what: $r (ignored)") }
            Dispatch.Timeout
        }
    }

    private suspend fun <T> query(sos: Boolean = false, block: (HostLink) -> T): T? {
        val h = host ?: return null
        if (_link.value != HostLinkState.STARTED && _link.value != HostLinkState.INITIALIZED) return null
        val future = CompletableFuture.supplyAsync({
            try { block(h) } catch (e: android.os.DeadObjectException) { onBinderDied(); null } catch (e: Exception) { Log.w(TAG, "query failed", e); null }
        }, if (sos) sosLane else generalLane)
        return try { withTimeout(CALL_TIMEOUT_MS) { future.await() } } catch (e: TimeoutCancellationException) { null }
    }

    override suspend fun deviceStatus(sosLane: Boolean): DeviceStatus? = query(sosLane) { h ->
        val p = h.control.deviceStatus ?: return@query null
        val t = p.telemetry ?: Bundle()
        fun <T> opt(key: String, get: (String) -> T): T? = if (t.containsKey(key)) get(key) else null
        DeviceStatus(
            online = p.online,
            summary = p.summary,
            batteryPercent = opt(DeviceStatusContract.KEY_BATTERY_PERCENT) { t.getInt(it) },
            takConnected = opt(DeviceStatusContract.KEY_TAK_CONNECTED) { t.getBoolean(it) },
            sitxConnected = opt(DeviceStatusContract.KEY_SITX_CONNECTED) { t.getBoolean(it) },
            heartRateBpm = opt(DeviceStatusContract.KEY_HEART_RATE_BPM) { t.getInt(it) },
            locationAvailable = opt(DeviceStatusContract.KEY_LOCATION_AVAILABLE) { t.getBoolean(it) },
            lat = opt(DeviceStatusContract.KEY_LAT) { t.getDouble(it) },
            lon = opt(DeviceStatusContract.KEY_LON) { t.getDouble(it) },
            callsign = opt(DeviceStatusContract.KEY_CALLSIGN) { t.getString(it) },
            takUid = opt(SdkKeys.KEY_TAK_UID) { t.getString(it) },
            snapshotTimeMs = opt(DeviceStatusContract.KEY_SNAPSHOT_TIME_MS) { t.getLong(it) },
        )
    }

    override suspend fun isCotConnected(): Boolean? = query { it.control.isCotConnected }

    override suspend fun sendChat(text: String, roomUid: String?, roomTitle: String?, sosLane: Boolean): Dispatch {
        val msg = text.trim()
        if (msg.isEmpty() || msg.length > SdkKeys.MAX_CHAT_LENGTH) return Dispatch.Rejected("chat length ${msg.length}")
        if (_hostApi.value?.chatDispatch == false) return Dispatch.Rejected("host lacks chatDispatchV1")
        val payload = Bundle().apply {
            putString(SdkKeys.KEY_CHAT_MESSAGE, msg)
            roomUid?.let { putString(SdkKeys.KEY_CHAT_ROOM_UID, it) } // null = All Chat Rooms
            roomTitle?.let { putString(SdkKeys.KEY_CHAT_ROOM_TITLE, it) }
        }
        // priority int: host ignores it today. TODO(verify-on-device): confirm no priority semantics in SP1.
        return dispatch(sosLane, "chat") { it.control.requestCotDispatch(CotRequestParcel(SdkKeys.FORMAT_CHAT, payload, if (sosLane) 1 else 0)) }
    }

    override suspend fun sendCotXml(xml: String, ingestLocal: Boolean, relayToNetwork: Boolean, sosLane: Boolean): Dispatch {
        val payload = Bundle().apply {
            putString(SdkKeys.KEY_XML, xml)
            putBoolean(SdkKeys.KEY_INGEST_LOCAL, ingestLocal)
            putBoolean(SdkKeys.KEY_RELAY_TO_NETWORK, relayToNetwork)
        }
        return dispatch(sosLane, "cot_xml") { it.control.requestCotDispatch(CotRequestParcel(SdkKeys.FORMAT_COT_XML, payload, if (sosLane) 1 else 0)) }
    }

    private fun markerParcel(m: MarkerSpec) = MarkerParcel(
        m.markerId, m.title,
        Bundle().apply {
            putString(MarkerContract.ATTR_MARKER_TYPE, m.markerType)
            m.remark?.let { putString(MarkerContract.ATTR_REMARK, it) }
            // Host requires lat and lon together or neither; neither = WearTAK uses its own position.
            val lat = m.lat
            val lon = m.lon
            if (lat != null && lon != null) {
                putDouble(MarkerContract.ATTR_LAT, lat)
                putDouble(MarkerContract.ATTR_LON, lon)
            }
        },
    )

    override suspend fun publishMarker(m: MarkerSpec) = dispatch(what = "marker.publish") { it.control.requestMarkerPublish(markerParcel(m)) }
    override suspend fun updateMarker(m: MarkerSpec) = dispatch(what = "marker.update") { it.control.requestMarkerUpdate(markerParcel(m)) }
    override suspend fun clearMarker(markerId: String) =
        dispatch(what = "marker.clear") { it.control.requestMarkerClear(MarkerParcel(markerId, markerId, Bundle())) }

    override suspend fun raiseAlert(title: String, message: String, severity: AlertSeverity, channelId: String) =
        dispatch(what = "alert") { it.control.requestAlert(AlertRequestParcel(title, message, severity.sdkValue, channelId)) }

    override suspend fun toast(text: String) =
        dispatch(what = "toast") { it.control.requestToast(ToastRequestParcel(text.take(200), ToastRequestParcel.DURATION_SHORT, "mw")) }

    override suspend fun mapAction(a: MapAction): Dispatch {
        if (host?.services == null) return Dispatch.Rejected("no host services")
        val req = Bundle().apply {
            when (a) {
                is MapAction.Bloodhound -> { putString(SdkKeys.MAP_ACTION, SdkKeys.MAP_BLOODHOUND); putString(SdkKeys.MAP_UID, a.uid); putString(SdkKeys.MAP_LABEL, a.label); putDouble(SdkKeys.MAP_LAT, a.lat); putDouble(SdkKeys.MAP_LON, a.lon) }
                is MapAction.Target -> { putString(SdkKeys.MAP_ACTION, SdkKeys.MAP_TARGET); putString(SdkKeys.MAP_UID, a.uid); putString(SdkKeys.MAP_LABEL, a.label); putDouble(SdkKeys.MAP_LAT, a.lat); putDouble(SdkKeys.MAP_LON, a.lon) }
                MapAction.BloodhoundStop -> putString(SdkKeys.MAP_ACTION, SdkKeys.MAP_BLOODHOUND_STOP)
            }
        }
        var status: String? = null
        val d = dispatch(what = "map") { status = it.services?.requestMapAction(req)?.getString(SdkKeys.MAP_STATUS) }
        return if (d == Dispatch.Admitted && status != null && status != SdkKeys.MAP_STATUS_OK) Dispatch.Rejected(status!!) else d
    }

    /** For the plugin card and S8. */
    fun hostVersionName(): String? = appContext?.let { WearTakPresence.versionName(it) }

    internal fun isInstalled(pm: PackageManager): Boolean =
        runCatching { pm.getPackageInfo(SdkKeys.WEARTAK_PACKAGE, 0); true }.getOrDefault(false)
}
