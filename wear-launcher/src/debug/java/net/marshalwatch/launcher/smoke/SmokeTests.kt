package net.marshalwatch.launcher.smoke

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import net.marshalwatch.bridge.AlertSeverity
import net.marshalwatch.bridge.BridgeHub
import net.marshalwatch.bridge.Dispatch
import net.marshalwatch.bridge.Dir
import net.marshalwatch.bridge.HostLinkState
import net.marshalwatch.bridge.RawCot
import net.marshalwatch.cot.model.MarkerSpec
import net.marshalwatch.launcher.svc.CoreGraph
import net.marshalwatch.launcher.svc.CoreService
import net.marshalwatch.launcher.svc.complication.TacticalComplicationService

/**
 * The 8 Phase 4 integration smoke tests (SP0–SP7 gate). Each logs exactly one verdict line:
 *   MW-SMOKE T<n> PASS|FAIL|MANUAL <detail>
 * MANUAL = the watch side passed but a human must confirm the far end (ATAK on the phone / server).
 * Runs inside :svc so it talks to the same BridgeHub WearTAK bound. Run with smoke/run-smoke.sh.
 */
class SmokeTests(private val ctx: Context, private val out: (String) -> Unit) {
    private val tag = SmokeHooks.TAG
    private val stamp get() = System.currentTimeMillis()

    private fun verdict(n: Int, v: String, detail: String) {
        val line = "T$n $v $detail"
        if (v == "FAIL") Log.e(tag, line) else Log.i(tag, line)
        out(line)
    }

    private fun info(n: Int, msg: String) { Log.i(tag, "T$n .. $msg"); out("T$n .. $msg") }

    suspend fun run(which: List<Int>) {
        CoreService.start(ctx, "smoke")
        Log.i(tag, "START tests=$which pid=${Process.myPid()} weartak=${BridgeHub.hostVersionName()}")
        for (n in which) {
            runCatching {
                when (n) {
                    1 -> t1Registration(); 2 -> t2Chat(); 3 -> t3Waypoint(); 4 -> t4Alert()
                    5 -> t5HeartRate(); 6 -> t6ScreenOff(); 7 -> t7DoubleHome(); 8 -> t8Complications()
                    else -> verdict(n, "FAIL", "no such test")
                }
            }.onFailure { verdict(n, "FAIL", "threw $it") }
        }
        Log.i(tag, "DONE")
    }

    private suspend fun awaitCot(dir: Dir, timeoutMs: Long, pred: (RawCot) -> Boolean): RawCot? =
        withTimeoutOrNull(timeoutMs) { (if (dir == Dir.INBOUND) BridgeHub.inbound else BridgeHub.outbound).filter(pred).first() }

    private fun Dispatch.ok() = this == Dispatch.Admitted

    /** T1: WearTAK binds + initialises + starts our plugin, reports host API, and a PLI arrives via cot.inbound. */
    private suspend fun t1Registration() {
        val st = withTimeoutOrNull(60_000) { BridgeHub.link.filter { it == HostLinkState.STARTED }.first() }
        if (st == null) {
            verdict(1, "FAIL", "plugin not STARTED in 60 s (state=${BridgeHub.link.value}). Is WearTAK installed and the plugin enabled? " +
                "Signed with the fleet key?"); return
        }
        val api = BridgeHub.hostApi.value
        info(1, "host api=${api?.hostVersion} chat=${api?.chatDispatch} routing=${api?.cotRouting} services=${api?.hasHostServices} extras=${api?.extrasKeys}")
        info(1, "hostSettings=${BridgeHub.hostSettings.value}")
        val pli = awaitCot(Dir.INBOUND, 120_000) { it.xml.contains("type=\"a-f-") && it.xml.contains("<contact") }
        if (pli == null) verdict(1, "FAIL", "STARTED but no inbound PLI in 120 s. Check plugin settings toggle 'receiveInboundCot' is ON and a teammate is reporting")
        else verdict(1, "PASS", "PLI from source=${pli.source} bytes=${pli.xml.length} uid=${Regex("uid=\"([^\"]+)\"").find(pli.xml)?.groupValues?.get(1)}")
    }

    /** T2: chat dispatch is admitted and seen on cot.outbound. Far-end receipt needs a human on ATAK. */
    private suspend fun t2Chat() {
        val text = "MW SMOKE T2 ${stamp % 100000}"
        val d = BridgeHub.sendChat(text)
        if (!d.ok()) { verdict(2, "FAIL", "sendChat -> $d"); return }
        val echo = awaitCot(Dir.OUTBOUND, 30_000) { it.xml.contains(text) }
        if (echo == null) verdict(2, "FAIL", "Admitted but no outbound echo in 30 s (is 'forwardOutboundCot' ON?)")
        else verdict(2, "MANUAL", "outbound seen (${echo.xml.length} B). CONFIRM in ATAK All Chat Rooms: \"$text\"")
    }

    /** T3: drop-waypoint via the marker API; outbound shows our uid; then clear it. */
    private suspend fun t3Waypoint() {
        val uid = "mw-smoke-wp-${stamp % 100000}"
        val d = BridgeHub.publishMarker(MarkerSpec(uid, "SMOKE RV", "FRIENDLY", remark = "MW smoke T3"))
        if (!d.ok()) { verdict(3, "FAIL", "publishMarker -> $d"); return }
        val echo = awaitCot(Dir.OUTBOUND, 30_000) { it.xml.contains(uid) }
        val type = echo?.let { Regex("type=\"([^\"]+)\"").find(it.xml)?.groupValues?.get(1) }
        // TODO(verify-on-device): does WearTAK keep our markerId as the CoT uid (SP0 says yes) and emit a-f-G?
        if (echo == null) verdict(3, "FAIL", "Admitted, no outbound with uid=$uid in 30 s")
        else verdict(3, "MANUAL", "outbound uid=$uid type=$type. CONFIRM marker 'SMOKE RV' on ATAK map, then it is cleared in 60 s")
        delay(60_000)
        info(3, "clearMarker -> ${BridgeHub.clearMarker(uid)}")
    }

    /** T4: raise-alert API admitted; records whether WearTAK emits any CoT for it (EngineConfig.alertApiEmitsCot). */
    private suspend fun t4Alert() {
        val d = BridgeHub.raiseAlert("MW SMOKE T4", "smoke test, ignore", AlertSeverity.INFO, "mw-smoke")
        if (!d.ok()) { verdict(4, "FAIL", "raiseAlert -> $d"); return }
        val echo = awaitCot(Dir.OUTBOUND, 20_000) { it.xml.contains("SMOKE") || it.xml.contains("b-a-") }
        verdict(4, "PASS", "Admitted. emitsCot=${echo != null}" + (echo?.let { " type=${Regex("type=\"([^\"]+)\"").find(it.xml)?.groupValues?.get(1)}" } ?: "") +
            ". Watch WearTAK for the alert UI; set EngineConfig.alertApiEmitsCot to emitsCot")
    }

    /** T5: Health Services HR without Samsung Health (debloated watch). */
    private suspend fun t5HeartRate() {
        val shealth = listOf("com.samsung.android.wear.shealth", "com.samsung.android.shealth").any { pkg ->
            runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
        info(5, "Samsung Health installed=$shealth (expected false on debloated fleet)")
        val g = CoreGraph.get(ctx)
        if (!g.hr.hasPermission()) { verdict(5, "FAIL", "BODY_SENSORS / READ_HEART_RATE not granted: grant in launcher settings or via adb pm grant"); return }
        info(5, "wear the watch snugly; measuring up to 45 s")
        val (supported, bpm) = g.hr.probe(45_000)
        when {
            !supported -> verdict(5, "FAIL", "Health Services reports no HEART_RATE_BPM measure capability")
            bpm == null -> verdict(5, "FAIL", "capability present but no sample in 45 s (on wrist?)")
            else -> verdict(5, "PASS", "bpm=$bpm shealth=$shealth")
        }
    }

    /** T6: CoreService survives 10 min with the screen off: same pid, FGS still running, engine still ticking. */
    private suspend fun t6ScreenOff() {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val pid = Process.myPid()
        info(6, "PALM-COVER the screen now (or press Home → face, then wait for AOD off). Test runs 10 min")
        val start = SystemClock.elapsedRealtime()
        // Screen-off time comes from SCREEN_ON/OFF broadcasts, not from polling: delay() runs on
        // uptime, which stops while the CPU sleeps, so a poll mostly lands just after the screen
        // wakes the CPU and would book the whole sleep as screen-on.
        val screen = object {
            var offMs = 0L
            var offSince: Long? = if (pm.isInteractive) null else start
            @Synchronized fun on(now: Long) { offSince?.let { offMs += now - it }; offSince = null }
            @Synchronized fun off(now: Long) { if (offSince == null) offSince = now }
            @Synchronized fun total(now: Long) = offMs + (offSince?.let { now - it } ?: 0L)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val now = SystemClock.elapsedRealtime()
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> screen.off(now)
                    Intent.ACTION_SCREEN_ON -> screen.on(now)
                }
            }
        }
        ctx.registerReceiver(
            receiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) },
            Context.RECEIVER_NOT_EXPORTED,
        )
        var maxGap = 0L
        var last = start
        val seq0 = CoreGraph.get(ctx).engine.snapshot.value.seq
        val end: Long
        try {
            while (SystemClock.elapsedRealtime() - start < 10 * 60_000L) {
                delay(15_000)
                val now = SystemClock.elapsedRealtime()
                maxGap = maxOf(maxGap, now - last)
                last = now
            }
        } finally {
            end = SystemClock.elapsedRealtime()
            ctx.unregisterReceiver(receiver)
        }
        val running = CoreService.isRunning
        val seq1 = CoreGraph.get(ctx).engine.snapshot.value.seq
        val offPct = screen.total(end) * 100 / (end - start)
        val detail = "pid=$pid->${Process.myPid()} fgs=$running screenOff=$offPct% maxTickGap=${maxGap / 1000}s snapshots=${seq1 - seq0} " +
            "dozeExempt=${pm.isIgnoringBatteryOptimizations(ctx.packageName)}"
        when {
            offPct < 80 -> verdict(6, "FAIL", "screen was on too long to count. $detail")
            !running -> verdict(6, "FAIL", "CoreService not running. $detail")
            maxGap > 120_000 -> verdict(6, "FAIL", "process frozen >2 min. $detail")
            else -> verdict(6, "PASS", detail)
        }
    }

    /** T7: Samsung "double press Home" bound to our app lands on MainActivity (SmokeHooks writes the verdict). */
    private suspend fun t7DoubleHome() {
        SmokeHooks.t7Result(ctx).delete()
        SmokeHooks.t7Armed(ctx).writeText("$stamp")
        info(7, "Settings > Advanced features > Customise keys > Double press: Marshal. Now DOUBLE-PRESS HOME within 60 s")
        val end = stamp + 60_000
        while (stamp < end && !SmokeHooks.t7Result(ctx).exists()) delay(500)
        val r = SmokeHooks.t7Result(ctx).takeIf { it.exists() }?.readText()
        SmokeHooks.t7Armed(ctx).delete()
        if (r == null) verdict(7, "FAIL", "no launcher intent in 60 s (key not bound, or Samsung opened something else)")
        else verdict(7, r.substringBefore(' '), r.substringAfter(' '))
    }

    /** T8: pushing complication updates makes the system call our data sources (needs our face or any slot bound). */
    private suspend fun t8Complications() {
        val before = TacticalComplicationService.requests.mapValues { it.value.get() }
        CoreGraph.get(ctx).complications.pushAll()
        delay(10_000)
        val after = TacticalComplicationService.requests.mapValues { it.value.get() }
        val bumped = after.filter { (k, v) -> v > (before[k] ?: 0) }
        if (bumped.isEmpty()) verdict(8, "FAIL", "no complication requests in 10 s. Is the Marshal WFF face active with its slots bound? before=$before")
        else verdict(8, "PASS", "updated: ${bumped.keys.joinToString()}. CHECK the face shows the new values")
    }

}
