package net.marshalwatch.launcher.svc

import android.content.Context
import android.util.AtomicFile
import kotlinx.serialization.KSerializer
import net.marshalwatch.cot.ProtoCodec
import net.marshalwatch.cot.model.OutboxItem
import net.marshalwatch.cot.model.SelfStatus
import net.marshalwatch.cot.model.SosState
import net.marshalwatch.launcher.svc.engine.EngineSettings
import net.marshalwatch.launcher.svc.engine.EngineStore
import net.marshalwatch.launcher.svc.engine.SquadFile
import java.io.File

/**
 * AtomicFile + protobuf (data-contracts §7). Write-temp-then-rename; a corrupt file logs and
 * starts empty, never crashes. sos.pb is written synchronously before the engine step returns.
 */
class FileStore(ctx: Context, private val log: EventLog) : EngineStore {
    private val dir = ctx.filesDir

    private fun <T> read(name: String, ser: KSerializer<T>): T? {
        val f = AtomicFile(File(dir, name))
        if (!f.baseFile.exists()) return null
        return try {
            ProtoCodec.decodeOrNull(ser, f.readFully()) ?: null.also { log.append("corrupt $name, starting empty") }
        } catch (e: Exception) {
            log.append("read $name failed: $e"); null
        }
    }

    private fun <T> write(name: String, ser: KSerializer<T>, value: T) {
        val f = AtomicFile(File(dir, name))
        val out = f.startWrite()
        try {
            out.write(ProtoCodec.encode(ser, value))
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out); log.append("write $name failed: $e")
        }
    }

    private fun delete(name: String) { AtomicFile(File(dir, name)).delete() }

    override fun loadSos() = read("sos.pb", SosState.serializer())
    override fun saveSos(s: SosState?) = if (s == null) delete("sos.pb") else write("sos.pb", SosState.serializer(), s)

    override fun loadOutbox(): List<OutboxItem> {
        val f = AtomicFile(File(dir, "outbox.pb"))
        if (!f.baseFile.exists()) return emptyList()
        return runCatching { ProtoCodec.decodeList(OutboxItem.serializer(), f.readFully()) }.getOrNull() ?: emptyList()
    }

    override fun saveOutbox(items: List<OutboxItem>) {
        val f = AtomicFile(File(dir, "outbox.pb"))
        val out = f.startWrite()
        try { out.write(ProtoCodec.encodeList(OutboxItem.serializer(), items)); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out) }
    }

    override fun loadSquad() = read("squad.pb", SquadFile.serializer())
    override fun saveSquad(f: SquadFile) = write("squad.pb", SquadFile.serializer(), f)
    override fun loadSelf() = read("self.pb", SelfStatus.serializer())
    override fun saveSelf(s: SelfStatus) = write("self.pb", SelfStatus.serializer(), s)
    override fun loadSettings() = read("settings.pb", EngineSettings.serializer())
    override fun saveSettings(s: EngineSettings) = write("settings.pb", EngineSettings.serializer(), s)
}

/**
 * events.log: text ring buffer (≤2 000 lines) for the post-trial false-trigger review
 * (SOS arm/abort/cancel, man-down, binder deaths, governor changes). Pull with `adb shell run-as`.
 */
class EventLog(ctx: Context) {
    private val file = File(ctx.filesDir, "events.log")
    private var lines = 0

    @Synchronized
    fun append(line: String) {
        android.util.Log.i("MW-Event", line)
        runCatching {
            file.appendText("${java.time.Instant.now()} $line\n")
            if (++lines % 200 == 0) trim()
        }
    }

    private fun trim() {
        val all = file.readLines()
        if (all.size > MAX) file.writeText(all.takeLast(MAX).joinToString("\n", postfix = "\n"))
    }

    fun tail(n: Int): List<String> = runCatching { file.readLines().takeLast(n) }.getOrDefault(emptyList())

    companion object { const val MAX = 2_000 }
}
