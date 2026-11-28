package net.marshalwatch.cot

import net.marshalwatch.cot.model.AlertKind
import net.marshalwatch.cot.model.CannedMessage
import net.marshalwatch.cot.model.GeoPoint
import net.marshalwatch.cot.model.Screen
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CotProtocolTest {
    @Test
    fun `chat grammar parses and formats SOS, cancel, ack, check-in, HR, and canned messages`() {
        val pos = GeoPoint(51.50070, -0.12460)
        val sosWire = ChatGrammar.sos("WEAROS 7909", "a1b2", manDown = false, pos = pos)
        assertEquals("SOS SOS SOS WEAROS_7909 #A1B2 51.50070,-0.12460", sosWire)

        val parsedSos = ChatGrammar.parse(sosWire) as ChatSemantic.SosChat
        assertEquals("WEAROS 7909", parsedSos.callsign)
        assertEquals("A1B2", parsedSos.sosId)
        assertFalse(parsedSos.manDown)
        assertNotNull(parsedSos.pos)
        assertEquals(51.50070, parsedSos.pos!!.lat, 1e-5)

        val mdWire = ChatGrammar.sos("MARSHAL 2", "FF01", manDown = true, pos = null)
        val parsedMd = ChatGrammar.parse(mdWire) as ChatSemantic.SosChat
        assertTrue(parsedMd.manDown)
        assertNull(parsedMd.pos)

        val cancelWire = ChatGrammar.sosCancel("WEAROS 7909", "A1B2")
        val parsedCancel = ChatGrammar.parse(cancelWire) as ChatSemantic.SosCancelChat
        assertEquals("WEAROS 7909", parsedCancel.callsign)
        assertEquals("A1B2", parsedCancel.sosId)

        assertEquals(ChatSemantic.Ack("A1B2"), ChatGrammar.parse("ack #a1b2"))
        assertEquals(ChatSemantic.Ack(null), ChatGrammar.parse("ACK"))
        assertEquals(ChatSemantic.CheckInOk, ChatGrammar.parse("CHECK-IN OK"))
        assertEquals(ChatSemantic.CheckInRequest, ChatGrammar.parse("check-in?"))
        assertEquals(ChatSemantic.HrAlert(188), ChatGrammar.parse("HR ALERT 188"))
        assertEquals(ChatSemantic.Canned(CannedMessage.CEASE_FIRE), ChatGrammar.parse("CEASE FIRE"))
        assertEquals(ChatSemantic.Other, ChatGrammar.parse("roger that"))
    }

    @Test
    fun `CotBuilder generates valid 911 SOS and cancel XML parsed cleanly by CotParser`() {
        val now = 1_764_364_800_000L
        val pos = GeoPoint(51.5007, -0.1246, hae = 12.5, ce = 4.0)
        val xml = CotBuilder.sos911("UID-1", "WEAROS-7909", pos, now, "BEEF", manDown = false)
        val env = CotParser.parse(xml)
        assertNotNull(env)
        assertEquals("UID-1-9-1-1", env!!.uid)
        assertEquals("b-a-o-tbl", env.type)
        assertEquals("UID-1", env.linkUid)
        assertEquals("WEAROS-7909-Alert", env.callsign)
        assertEquals("WEAROS-7909", env.emergencyText)
        assertFalse(env.emergencyCancel)
        assertEquals("SOS #BEEF", env.remarks)

        val cancelXml = CotBuilder.sosCancel("UID-1", "WEAROS-7909", pos, now + 5_000L)
        val cancelEnv = CotParser.parse(cancelXml)
        assertNotNull(cancelEnv)
        assertEquals("b-a-o-can", cancelEnv!!.type)
        assertTrue(cancelEnv.emergencyCancel)
    }

    @Test
    fun `CotClassifier filters self events and emits ServerEcho for own SOS`() {
        val now = 1_764_364_800_000L
        val xml = CotBuilder.sos911("SELF-UID", "WEAROS-7909", GeoPoint(51.5, -0.1), now, "1234", manDown = false)
        val env = CotParser.parse(xml)!!
        val ctx = ClassifyContext(Direction.INBOUND, now, selfUid = "SELF-UID", selfCallsign = "WEAROS-7909")
        val events = CotClassifier.classify(env, ctx)
        assertEquals(listOf(DomainEvent.ServerEcho), events)

        val peerCtx = ClassifyContext(Direction.INBOUND, now, selfUid = "OTHER-UID", selfCallsign = "CONTROL")
        val peerEvents = CotClassifier.classify(env, peerCtx)
        assertEquals(1, peerEvents.size)
        val raised = peerEvents.first() as DomainEvent.AlertRaised
        assertEquals(AlertKind.SOS_911, raised.record.kind)
        assertEquals("1234", raised.record.sosId)
    }

    @Test
    fun `Geo calculates bearing, distance, and compact labels`() {
        val a = GeoPoint(51.5000, -0.1000)
        val north = GeoPoint(51.5010, -0.1000)
        val bearing = Geo.bearingDeg(a, north)
        assertEquals(0.0, bearing, 0.5)
        val dist = Geo.distanceM(a, north)
        assertTrue(dist in 105.0..118.0)
        assertEquals("000°", Geo.formatBearing(0.0))
        assertEquals("1.5km", Geo.formatDistance(1500.0))
        assertEquals("45m", Geo.formatDistance(46.0))
        assertEquals(-90.0, Geo.relativeDeg(0.0, 90.0), 0.1)
    }

    @Test
    fun `ProtoCodec round-trips UiCommand and UiEvent including OpenWearTak`() {
        val cmdBytes = ProtoCodec.encode(UiCommand.serializer(), UiCommand.OpenWearTak("map"))
        assertEquals(UiCommand.OpenWearTak("map"), ProtoCodec.command(cmdBytes))

        val navBytes = ProtoCodec.encode(UiEvent.serializer(), UiEvent.Navigate(Screen.S2))
        assertEquals(UiEvent.Navigate(Screen.S2), ProtoCodec.event(navBytes))

        val openBytes = ProtoCodec.encode(UiEvent.serializer(), UiEvent.OpenWearTak("map", 51.5, -0.1))
        assertEquals(UiEvent.OpenWearTak("map", 51.5, -0.1), ProtoCodec.event(openBytes))
    }
}
