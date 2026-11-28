@file:OptIn(ExperimentalSerializationApi::class)

package net.marshalwatch.cot

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.serializer
import net.marshalwatch.cot.model.LauncherSnapshot
import net.marshalwatch.cot.model.UiCommand
import net.marshalwatch.cot.model.UiEvent

/** One protobuf configuration for IPC payloads and persisted files. Never throws on decode. */
object ProtoCodec {
    val proto: ProtoBuf = ProtoBuf { encodeDefaults = false }

    fun <T> encode(serializer: KSerializer<T>, value: T): ByteArray = proto.encodeToByteArray(serializer, value)

    fun <T> decodeOrNull(serializer: KSerializer<T>, bytes: ByteArray?): T? =
        if (bytes == null || bytes.isEmpty()) null else runCatching { proto.decodeFromByteArray(serializer, bytes) }.getOrNull()

    inline fun <reified T> encode(value: T): ByteArray = encode(serializer<T>(), value)
    inline fun <reified T> decodeOrNull(bytes: ByteArray?): T? = decodeOrNull(serializer<T>(), bytes)

    /** Protobuf has no top-level repeated type, so lists are wrapped. */
    fun <T> encodeList(element: KSerializer<T>, list: List<T>): ByteArray =
        proto.encodeToByteArray(ListWrapper.serializer(element), ListWrapper(list))

    fun <T> decodeList(element: KSerializer<T>, bytes: ByteArray?): List<T>? =
        if (bytes == null) null else runCatching { proto.decodeFromByteArray(ListWrapper.serializer(element), bytes).items }.getOrNull()

    fun snapshot(bytes: ByteArray?): LauncherSnapshot? = decodeOrNull(LauncherSnapshot.serializer(), bytes)
    fun command(bytes: ByteArray?): UiCommand? = decodeOrNull(UiCommand.serializer(), bytes)
    fun event(bytes: ByteArray?): UiEvent? = decodeOrNull(UiEvent.serializer(), bytes)
}

@kotlinx.serialization.Serializable
data class ListWrapper<T>(@kotlinx.serialization.protobuf.ProtoNumber(1) val items: List<T> = emptyList())
