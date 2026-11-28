package net.marshalwatch.cot

import net.marshalwatch.cot.model.GeoPoint
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * Early-exit CoT parser. Reads the root <event> first and returns null for uninteresting types
 * without touching <detail>. Never throws: bad input returns null and bumps [parseErrors].
 *
 * Uses the XmlPullParser API (built into Android; kxml2 on the JVM for tests).
 */
object CotParser {
    val parseErrors = AtomicLong(0)

    private val factory: XmlPullParserFactory by lazy {
        XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
    }

    fun parse(xml: String, interest: (String) -> Boolean = Interest::matches): CotEnvelope? =
        try {
            parseOrThrow(xml, interest)
        } catch (e: Exception) {
            parseErrors.incrementAndGet()
            null
        }

    private fun parseOrThrow(xml: String, interest: (String) -> Boolean): CotEnvelope? {
        val p = factory.newPullParser()
        p.setInput(StringReader(xml))
        var ev = p.next()
        while (ev != XmlPullParser.START_TAG) {
            if (ev == XmlPullParser.END_DOCUMENT) return null
            ev = p.next()
        }
        if (p.name != "event") return null
        val type = p.attr("type") ?: return null
        if (!interest(type)) return null
        val uid = p.attr("uid") ?: return null
        val time = parseTime(p.attr("time")) ?: parseTime(p.attr("start")) ?: 0L
        val stale = parseTime(p.attr("stale")) ?: (time + 120_000L)

        var b = Builder(uid, type, time, stale)
        var depth = 1
        var inChat = false
        var inRemarks = false
        val remarks = StringBuilder()
        var inEmergency = false
        val emergencyText = StringBuilder()

        while (depth > 0) {
            ev = p.next()
            when (ev) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.START_TAG -> {
                    depth++
                    when (p.name) {
                        "point" -> b.point = point(p)
                        "contact" -> {
                            b.callsign = p.attr("callsign") ?: b.callsign
                            if (p.attr("endpoint") != null) b.hasEndpoint = true
                        }
                        "takv" -> b.hasEndpoint = true
                        "__group" -> { b.team = p.attr("name"); b.role = p.attr("role") }
                        "track" -> { b.course = p.attr("course")?.toDoubleOrNull(); b.speed = p.attr("speed")?.toDoubleOrNull() }
                        "status" -> b.battery = p.attr("battery")?.toDoubleOrNull()?.toInt()
                        "physiology" -> b.hr = p.attr("hr")?.toDoubleOrNull()?.toInt()
                        "link" -> if (inChat) {
                            b.chatSenderUid = b.chatSenderUid ?: p.attr("uid")
                        } else if (b.linkUid == null) {
                            b.linkUid = p.attr("uid"); b.linkRelation = p.attr("relation")
                        }
                        "emergency" -> {
                            b.emergencyType = p.attr("type")
                            b.emergencyCancel = p.attr("cancel").equals("true", ignoreCase = true)
                            inEmergency = true
                        }
                        "__chat" -> {
                            inChat = true
                            b.chatSenderCallsign = p.attr("senderCallsign")
                            b.chatRoom = p.attr("chatroom")
                            b.chatId = p.attr("id")
                            b.chatMessageId = p.attr("messageId")
                        }
                        "chatgrp" -> {
                            b.chatSenderUid = b.chatSenderUid ?: p.attr("uid0")
                            b.chatDestUid = p.attr("uid1")
                        }
                        "remarks" -> {
                            inRemarks = true
                            // GeoChat puts the sender in remarks@source="BAO.F.ATAK.<uid>"
                            p.attr("source")?.let { src ->
                                if (b.chatSenderUid == null && src.startsWith("BAO.F.")) {
                                    b.chatSenderUid = src.substringAfter("BAO.F.").substringAfter('.', "").ifEmpty { null }
                                }
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inRemarks && remarks.length < MAX_TEXT) remarks.append(p.text)
                    if (inEmergency && emergencyText.length < MAX_TEXT) emergencyText.append(p.text)
                }
                XmlPullParser.END_TAG -> {
                    depth--
                    when (p.name) {
                        "remarks" -> inRemarks = false
                        "emergency" -> inEmergency = false
                        "__chat" -> inChat = false
                    }
                }
            }
        }
        return b.build(
            remarks.toString().trim().take(MAX_TEXT).ifEmpty { null },
            emergencyText.toString().trim().ifEmpty { null },
        )
    }

    private const val MAX_TEXT = 200

    private fun XmlPullParser.attr(name: String): String? = getAttributeValue(null, name)

    private fun point(p: XmlPullParser): GeoPoint? {
        val lat = p.attr("lat")?.toDoubleOrNull() ?: return null
        val lon = p.attr("lon")?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (lat == 0.0 && lon == 0.0) return null // ATAK's "no fix"
        val hae = p.attr("hae")?.toDoubleOrNull()?.takeIf { it < 9_999_999.0 }
        val ce = p.attr("ce")?.toDoubleOrNull()?.takeIf { it < 9_999_999.0 }
        return GeoPoint(lat, lon, hae, ce)
    }

    fun parseTime(s: String?): Long? =
        if (s.isNullOrBlank()) null else runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()

    private class Builder(val uid: String, val type: String, val time: Long, val stale: Long) {
        var point: GeoPoint? = null
        var callsign: String? = null
        var hasEndpoint = false
        var team: String? = null
        var role: String? = null
        var course: Double? = null
        var speed: Double? = null
        var battery: Int? = null
        var hr: Int? = null
        var linkUid: String? = null
        var linkRelation: String? = null
        var emergencyType: String? = null
        var emergencyCancel = false
        var chatSenderCallsign: String? = null
        var chatRoom: String? = null
        var chatId: String? = null
        var chatMessageId: String? = null
        var chatSenderUid: String? = null
        var chatDestUid: String? = null

        fun build(remarks: String?, emergencyText: String?) = CotEnvelope(
            uid = uid, type = type, timeMs = time, staleMs = stale, point = point,
            callsign = callsign, hasEndpoint = hasEndpoint, team = team, role = role,
            courseDeg = course, speedMps = speed, batteryPct = battery, hrBpm = hr,
            linkUid = linkUid, linkRelation = linkRelation,
            emergencyType = emergencyType, emergencyText = emergencyText, emergencyCancel = emergencyCancel,
            chatSenderCallsign = chatSenderCallsign, chatRoom = chatRoom, chatId = chatId,
            chatMessageId = chatMessageId, chatSenderUid = chatSenderUid, chatDestUid = chatDestUid,
            remarks = remarks,
        )
    }
}
