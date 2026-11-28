package net.marshalwatch.launcher.svc.complication

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import net.marshalwatch.cot.Geo
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.LinkLevel
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.launcher.R
import net.marshalwatch.launcher.svc.CoreGraph
import net.marshalwatch.launcher.svc.CoreService
import net.marshalwatch.launcher.ui.MainActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Base for the 5 complication data sources the WFF face binds (architecture §6.3). Runs in :svc,
 * reads the latest snapshot from CoreGraph (no I/O), push-only. Tap opens MainActivity at [tapScreen].
 */
abstract class TacticalComplicationService : SuspendingComplicationDataSourceService() {
    abstract val tapScreen: Screen
    abstract fun build(s: LauncherSnapshot, type: ComplicationType): ComplicationData?
    abstract fun preview(type: ComplicationType): ComplicationData?

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        requests.computeIfAbsent(javaClass.simpleName) { AtomicInteger() }.incrementAndGet() // smoke test 8
        val g = CoreGraph.get(this)
        CoreService.start(this, "complication")
        return build(g.engine.snapshot.value, request.complicationType) ?: NoDataComplicationData()
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = preview(type)

    protected fun tap(): PendingIntent = PendingIntent.getActivity(
        this, tapScreen.ordinal,
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, tapScreen.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    protected fun shortText(text: String, title: String?, desc: String) =
        ShortTextComplicationData.Builder(PlainComplicationText.Builder(text).build(), PlainComplicationText.Builder(desc).build())
            .apply { title?.let { setTitle(PlainComplicationText.Builder(it).build()) } }
            .setTapAction(tap())
            .build()

    protected fun mono(res: Int, desc: String) =
        MonochromaticImageComplicationData.Builder(
            MonochromaticImage.Builder(Icon.createWithResource(this, res)).build(),
            PlainComplicationText.Builder(desc).build(),
        ).setTapAction(tap()).build()

    companion object {
        /** Per-service request counter, read by smoke test 8 in the same process. */
        val requests = ConcurrentHashMap<String, AtomicInteger>()
    }
}

class AlertComplicationService : TacticalComplicationService() {
    override val tapScreen = Screen.S10
    override fun build(s: LauncherSnapshot, type: ComplicationType) =
        if (render(s)) mono(R.drawable.ic_alert, "Alert active") else NoDataComplicationData()
    override fun preview(type: ComplicationType) = mono(R.drawable.ic_alert, "Alert")

    companion object {
        fun render(s: LauncherSnapshot) = s.sos != null || s.alerts.any { it.kind.takesOver }
    }
}

class SquadComplicationService : TacticalComplicationService() {
    override val tapScreen = Screen.S0
    override fun build(s: LauncherSnapshot, type: ComplicationType) = shortText(text(s), "SQD", "Squad fresh of total")
    override fun preview(type: ComplicationType) = shortText("4/5", "SQD", "Squad")

    companion object {
        fun text(s: LauncherSnapshot) = "${s.members.count { it.freshness == net.marshalwatch.cot.model.Freshness.FRESH }}/${s.members.size}"
    }
}

class TargetComplicationService : TacticalComplicationService() {
    override val tapScreen = Screen.S6
    override fun build(s: LauncherSnapshot, type: ComplicationType) =
        text(s)?.let { (b, d) -> shortText(b, d, "Bearing and distance to target") } ?: NoDataComplicationData()
    override fun preview(type: ComplicationType) = shortText("045°", "320m", "Target")

    companion object {
        /** North-relative in ambient: no compass polling on the face. */
        fun text(s: LauncherSnapshot): Pair<String, String>? = s.target?.let { Geo.formatBearing(it.bearingDeg) to Geo.formatDistance(it.distanceM) }
    }
}

class HrComplicationService : TacticalComplicationService() {
    override val tapScreen = Screen.S7
    override fun build(s: LauncherSnapshot, type: ComplicationType) = shortText(text(s), "♥", "Heart rate")
    override fun preview(type: ComplicationType) = shortText("92", "♥", "Heart rate")

    companion object {
        fun text(s: LauncherSnapshot): String {
            val at = s.self.hrAtMs ?: return "--"
            return if (System.currentTimeMillis() - at > 10 * 60_000) "--" else (s.self.hrBpm?.toString() ?: "--")
        }
    }
}

class LinkComplicationService : TacticalComplicationService() {
    override val tapScreen = Screen.S8
    override fun build(s: LauncherSnapshot, type: ComplicationType) = when (s.link.level) {
        LinkLevel.OK -> mono(R.drawable.ic_link_ok, "Link OK")
        LinkLevel.STALE -> mono(R.drawable.ic_link_stale, "Link stale")
        else -> mono(R.drawable.ic_link_lost, "Link lost")
    }
    override fun preview(type: ComplicationType) = mono(R.drawable.ic_link_ok, "Link")
}
