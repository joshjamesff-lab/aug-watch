package net.marshalwatch.launcher.svc

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.PowerProfile
import net.marshalwatch.launcher.svc.complication.AlertComplicationService
import net.marshalwatch.launcher.svc.complication.HrComplicationService
import net.marshalwatch.launcher.svc.complication.LinkComplicationService
import net.marshalwatch.launcher.svc.complication.SquadComplicationService
import net.marshalwatch.launcher.svc.complication.TargetComplicationService

/**
 * Push-only complications (UPDATE_PERIOD_SECONDS = 0). Alert and link push immediately on change;
 * squad/target/HR at most 1/min (1/5 min LOW, 1/10 min CRITICAL). Pushes only when the rendered
 * value would change, so an idle squad costs nothing.
 */
class ComplicationPublisher(private val ctx: Context) {
    private data class Slot(val cls: Class<*>, val urgent: Boolean, val key: (LauncherSnapshot) -> String)

    private val slots = listOf(
        Slot(AlertComplicationService::class.java, true) { AlertComplicationService.render(it).toString() },
        Slot(LinkComplicationService::class.java, true) { it.link.level.name },
        Slot(SquadComplicationService::class.java, false) { SquadComplicationService.text(it) },
        Slot(TargetComplicationService::class.java, false) { TargetComplicationService.text(it).toString() },
        Slot(HrComplicationService::class.java, false) { HrComplicationService.text(it) },
    )
    private val lastKey = HashMap<Class<*>, String>()
    private val lastPush = HashMap<Class<*>, Long>()

    fun onSnapshot(s: LauncherSnapshot) {
        val now = System.currentTimeMillis()
        val minGap = when (s.profile) {
            PowerProfile.LOW -> 5 * 60_000L
            PowerProfile.CRITICAL -> 10 * 60_000L
            else -> 60_000L
        }
        for (slot in slots) {
            val k = slot.key(s)
            if (k == lastKey[slot.cls]) continue
            if (!slot.urgent && now - (lastPush[slot.cls] ?: 0) < minGap) continue
            lastKey[slot.cls] = k
            lastPush[slot.cls] = now
            push(slot.cls)
        }
    }

    fun push(cls: Class<*>) {
        runCatching { ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, cls)).requestUpdateAll() }
    }

    fun pushAll() = slots.forEach { push(it.cls) }
}
