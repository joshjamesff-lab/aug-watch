package net.marshalwatch.launcher.svc.engine

import net.marshalwatch.cot.model.GeoPoint
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.OutKind
import net.marshalwatch.cot.model.OutPayload
import net.marshalwatch.cot.model.SosPhase
import net.marshalwatch.cot.model.SosTrigger
import net.marshalwatch.cot.model.UiEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SosAndOutboxTest {
    private class FakeEffects : Effects {
        val haptics = mutableListOf<HapticPattern>()
        val events = mutableListOf<UiEvent>()
        val logs = mutableListOf<String>()
        var takeovers = 0
        var wearTakSosLaunches = 0
        var wearTakRelaunches = 0
        override fun haptic(p: HapticPattern) { haptics += p }
        override fun startRebuzz(alertId: String) = Unit
        override fun stopRebuzz(alertId: String) = Unit
        override fun takeOverScreen(alertId: String?) { takeovers++ }
        override fun launchWearTakSos(): Boolean { wearTakSosLaunches++; return true }
        override fun relaunchWearTak(): Boolean { wearTakRelaunches++; return true }
        override fun scheduleWake(atMs: Long) = Unit
        override fun wakelock(tag: String, timeoutMs: Long) = Unit
        override fun onSnapshot(s: LauncherSnapshot) = Unit
        override fun uiEvent(e: UiEvent) { events += e }
        override fun log(line: String) { logs += line }
    }

    @Test
    fun `manual SOS transitions countdown to queued with chat, raw CoT, and tethered WearTAK SOS launch`() {
        val cfg = EngineConfig()
        val outbox = Outbox(cfg) {}
        val fx = FakeEffects()
        var persisted: net.marshalwatch.cot.model.SosState? = null
        val ctrl = SosController(cfg, outbox, fx, persist = { persisted = it }, random = Random(42))

        val t0 = 1_000_000L
        fun env(now: Long, takConnected: Boolean = false) = SosEnv(
            now = now,
            selfUid = "SELF-1",
            selfCallsign = "WEAROS-7909",
            selfPos = GeoPoint(51.5, -0.1),
            hostStarted = true,
            takConnected = takConnected,
            lastInboundAtMs = now - 5_000L,
            ackCallsigns = listOf("CONTROL"),
            otherSosActive = false,
        )

        ctrl.enterCountdown(SosTrigger.MANUAL, env(t0))
        assertEquals(SosPhase.COUNTDOWN, ctrl.state?.phase)
        assertEquals(SosPhase.COUNTDOWN, persisted?.phase)

        // Fire after 5s countdown (tethered: takConnected = false -> also enqueues WearTAK SOS screen)
        ctrl.tick(env(t0 + 5_000L, takConnected = false))
        assertEquals(SosPhase.QUEUED, ctrl.state?.phase)
        val items = outbox.all()
        assertTrue(items.any { it.payload is OutPayload.Chat && it.kind == OutKind.SOS })
        assertTrue(items.any { it.payload is OutPayload.CotXml && it.kind == OutKind.SOS })
        assertTrue(items.any { it.payload is OutPayload.LaunchWearTakSos && it.kind == OutKind.LAUNCH_WEARTAK_SOS })

        // Ack from CONTROL marks SOS delivered
        assertTrue(ctrl.onAck(senderCallsign = "CONTROL", sosId = null, isDmToSelf = false, env = env(t0 + 10_000L)))
        assertEquals(SosPhase.DELIVERED, ctrl.state?.phase)
        assertTrue(fx.haptics.contains(HapticPattern.SOS_DELIVERED))
    }

    @Test
    fun `countdown cancel clears SOS without queuing outbox items`() {
        val cfg = EngineConfig()
        val outbox = Outbox(cfg) {}
        val fx = FakeEffects()
        val ctrl = SosController(cfg, outbox, fx, persist = {}, random = Random(7))
        val env = SosEnv(1_000_000L, "SELF-1", "WEAROS-7909", null, true, true, 999_000L, listOf("CONTROL"), false)

        ctrl.enterCountdown(SosTrigger.MAN_DOWN, env)
        assertEquals(1, fx.takeovers)
        ctrl.countdownCancel(env.copy(now = 1_005_000L))
        assertNull(ctrl.state)
        assertTrue(outbox.all().isEmpty())
    }

    @Test
    fun `outbox respects 3s undo window and cancels cleanly`() {
        val cfg = EngineConfig(undoMs = 3_000L)
        val outbox = Outbox(cfg) {}
        val item = outbox.enqueue(OutKind.CHAT, OutPayload.Chat("ON POSITION", null), Outbox.keyChat("ON POSITION"), now = 10_000L, undoMs = 3_000L, label = "ON POSITION")
        assertTrue(outbox.takeDue(now = 11_000L, hostStarted = true).isEmpty())
        assertTrue(outbox.undo(item.id, now = 11_500L))
        assertTrue(outbox.takeDue(now = 15_000L, hostStarted = true).isEmpty())

        val instant = outbox.enqueue(OutKind.CHAT, OutPayload.Chat("CEASE FIRE", null), Outbox.keyChat("CEASE FIRE"), now = 20_000L, undoMs = 0L, label = "CEASE FIRE")
        val due = outbox.takeDue(now = 20_000L, hostStarted = true)
        assertEquals(1, due.size)
        assertEquals(instant.id, due.first().id)
        assertNotNull(due.first().id)
    }
}
