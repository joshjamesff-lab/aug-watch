package net.marshalwatch.cot

import net.marshalwatch.cot.model.CannedMessage
import net.marshalwatch.cot.model.GeoPoint
import java.util.Locale
import kotlin.random.Random

/** What a chat line means to a launcher (data-contracts §5.3). */
sealed interface ChatSemantic {
    data class Canned(val message: CannedMessage) : ChatSemantic
    data object CheckInOk : ChatSemantic
    data object CheckInRequest : ChatSemantic
    data class SosChat(val callsign: String, val sosId: String, val manDown: Boolean, val pos: GeoPoint?) : ChatSemantic
    data class SosCancelChat(val callsign: String, val sosId: String) : ChatSemantic
    data class Ack(val sosId: String?) : ChatSemantic
    data class HrAlert(val bpm: Int?) : ChatSemantic
    data object Other : ChatSemantic
}

/**
 * Wire grammar for launcher chat. Case-insensitive, trimmed. Callsigns go on the wire with spaces
 * as '_' and come back with '_' as spaces. Lat/lon at 5 dp. Ids are 4 upper-case hex chars.
 */
object ChatGrammar {
    const val CHECKIN_OK = "CHECK-IN OK"
    const val CHECKIN_REQUEST = "CHECK-IN?"

    private val SOS = Regex("""^(SOS SOS SOS|MAN DOWN) (.+?) #([0-9A-F]{4})(?: (-?\d+\.\d+),(-?\d+\.\d+))?""", RegexOption.IGNORE_CASE)
    private val SOS_CANCEL = Regex("""^SOS CANCEL (.+?) #([0-9A-F]{4})""", RegexOption.IGNORE_CASE)
    private val ACK = Regex("""^ACK(?: #([0-9A-F]{4}))?\b""", RegexOption.IGNORE_CASE)
    private val CHECKIN = Regex("""^CHECK-?IN OK$""", RegexOption.IGNORE_CASE)
    private val CHECKIN_REQ = Regex("""^CHECK-?IN\?$""", RegexOption.IGNORE_CASE)
    private val HR = Regex("""^HR ALERT(?: (\d{1,3}))?""", RegexOption.IGNORE_CASE)

    fun parse(raw: String?): ChatSemantic {
        val text = raw?.trim() ?: return ChatSemantic.Other
        if (text.isEmpty()) return ChatSemantic.Other
        // Order matters: SOS CANCEL must be tested before SOS.
        SOS_CANCEL.find(text)?.let { m ->
            return ChatSemantic.SosCancelChat(fromWireCallsign(m.groupValues[1]), m.groupValues[2].uppercase(Locale.ROOT))
        }
        SOS.find(text)?.let { m ->
            val lat = m.groupValues[4].toDoubleOrNull()
            val lon = m.groupValues[5].toDoubleOrNull()
            val pos = if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
            return ChatSemantic.SosChat(
                callsign = fromWireCallsign(m.groupValues[2]),
                sosId = m.groupValues[3].uppercase(Locale.ROOT),
                manDown = m.groupValues[1].equals("MAN DOWN", ignoreCase = true),
                pos = pos,
            )
        }
        ACK.find(text)?.let { m -> return ChatSemantic.Ack(m.groupValues[1].ifEmpty { null }?.uppercase(Locale.ROOT)) }
        if (CHECKIN.matches(text)) return ChatSemantic.CheckInOk
        if (CHECKIN_REQ.matches(text)) return ChatSemantic.CheckInRequest
        HR.find(text)?.let { m -> return ChatSemantic.HrAlert(m.groupValues[1].toIntOrNull()) }
        CannedMessage.fromWire(text)?.let { return ChatSemantic.Canned(it) }
        return ChatSemantic.Other
    }

    fun sos(callsign: String, sosId: String, manDown: Boolean, pos: GeoPoint?): String {
        val head = if (manDown) "MAN DOWN" else "SOS SOS SOS"
        val where = pos?.let { " " + fmt5(it.lat) + "," + fmt5(it.lon) } ?: ""
        return "$head ${toWireCallsign(callsign)} #${sosId.uppercase(Locale.ROOT)}$where"
    }

    fun sosCancel(callsign: String, sosId: String): String = "SOS CANCEL ${toWireCallsign(callsign)} #${sosId.uppercase(Locale.ROOT)}"
    fun ack(sosId: String?): String = if (sosId == null) "ACK" else "ACK #${sosId.uppercase(Locale.ROOT)}"
    fun hrAlert(bpm: Int): String = "HR ALERT $bpm"

    /** Short id a human can type back in an ACK. */
    fun newSosId(random: Random = Random.Default): String = "%04X".format(random.nextInt(0x10000))

    fun toWireCallsign(cs: String): String = cs.trim().replace(Regex("\\s+"), "_").ifEmpty { "UNKNOWN" }
    fun fromWireCallsign(cs: String): String = cs.replace('_', ' ').trim()

    /** Normalised callsign for fallback merges: strip "-Alert", '_' to space, case-insensitive. */
    fun normaliseCallsign(cs: String?): String =
        (cs ?: "").removeSuffix("-Alert").replace('_', ' ').trim().lowercase(Locale.ROOT)

    private fun fmt5(d: Double) = String.format(Locale.ROOT, "%.5f", d)
}
