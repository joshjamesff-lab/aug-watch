package net.marshalwatch.cot

import net.marshalwatch.cot.model.GeoPoint
import java.time.Instant
import java.util.Locale

/**
 * Deterministic CoT XML for the raw SOS path (ATAK-compatible 911 emergency). Golden-file tested.
 * Only used on the RAW_COT path, which WearTAK relays to direct TAK servers only (not Companion).
 */
object CotBuilder {
    /** Raw SOS is refreshed every 5 min, so stale = 10 min (data-contracts §1.7). */
    const val SOS_STALE_MS = 10 * 60_000L

    fun sosUid(selfUid: String) = "$selfUid-9-1-1"

    fun sos911(
        selfUid: String,
        callsign: String,
        pos: GeoPoint?,
        nowMs: Long,
        sosId: String,
        manDown: Boolean,
        selfType: String = "a-f-G-U-C",
    ): String {
        val p = pos ?: GeoPoint(0.0, 0.0)
        val t = iso(nowMs)
        val remark = if (manDown) "MAN DOWN #$sosId (auto, fall detect)" else "SOS #$sosId"
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<event version=\"2.0\" uid=\"").append(esc(sosUid(selfUid))).append("\" type=\"b-a-o-tbl\"")
            append(" time=\"").append(t).append("\" start=\"").append(t).append("\" stale=\"").append(iso(nowMs + SOS_STALE_MS))
            append("\" how=\"h-e\">")
            append(point(p))
            append("<detail>")
            append("<link uid=\"").append(esc(selfUid)).append("\" type=\"").append(esc(selfType)).append("\" relation=\"p-p\"/>")
            append("<contact callsign=\"").append(esc(callsign)).append("-Alert\"/>")
            append("<emergency type=\"911 Alert\">").append(esc(callsign)).append("</emergency>")
            append("<remarks>").append(esc(remark)).append("</remarks>")
            append("</detail></event>")
        }
    }

    fun sosCancel(selfUid: String, callsign: String, pos: GeoPoint?, nowMs: Long, selfType: String = "a-f-G-U-C"): String {
        val p = pos ?: GeoPoint(0.0, 0.0)
        val t = iso(nowMs)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<event version=\"2.0\" uid=\"").append(esc(sosUid(selfUid))).append("\" type=\"b-a-o-can\"")
            append(" time=\"").append(t).append("\" start=\"").append(t).append("\" stale=\"").append(iso(nowMs + 60_000L))
            append("\" how=\"h-e\">")
            append(point(p))
            append("<detail>")
            append("<link uid=\"").append(esc(selfUid)).append("\" type=\"").append(esc(selfType)).append("\" relation=\"p-p\"/>")
            append("<contact callsign=\"").append(esc(callsign)).append("-Alert\"/>")
            append("<emergency cancel=\"true\" type=\"911 Alert\">").append(esc(callsign)).append("</emergency>")
            append("</detail></event>")
        }
    }

    private fun point(p: GeoPoint) = String.format(
        Locale.ROOT,
        "<point lat=\"%.7f\" lon=\"%.7f\" hae=\"%s\" ce=\"%s\" le=\"9999999.0\"/>",
        p.lat, p.lon,
        p.hae?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "9999999.0",
        p.ce?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "9999999.0",
    )

    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString().let {
        // ATAK expects millisecond precision with Z; Instant.toString drops ".000".
        if (it.contains('.')) it else it.removeSuffix("Z") + ".000Z"
    }

    private fun esc(s: String) = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> append(c)
        }
    }
}
