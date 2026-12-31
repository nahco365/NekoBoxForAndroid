package io.nekohasekai.sagernet.ui.protocol

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/** Both the packaged registry and user files use this format and identity. */
internal class ProtocolSpec private constructor(
    val type: String,
    val title: String,
    val order: Int,
    val editor: String?,
    val variant: String?,
    val fieldOrder: List<String>,
    val template: OutboundTemplate?,
    val source: String
) {
    val filename = if (editor == null) "outbound-$type.json" else "$type.json"

    companion object {
        const val MAX_BYTES = 65536
        private val identifier = Regex("[a-zA-Z_][a-zA-Z0-9_-]{0,63}")

        fun read(input: InputStream): ProtocolSpec {
            val bytes = ByteArray(MAX_BYTES + 1)
            var offset = 0
            while (offset < bytes.size) {
                val count = input.read(bytes, offset, bytes.size - offset)
                if (count < 0) break
                require(count > 0)
                offset += count
            }
            require(offset in 1..MAX_BYTES)
            val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, offset))
            return parse(text.toString().removePrefix("\uFEFF"))
        }

        // Reject duplicate keys and deeply nested input before building the JSON tree.
        private fun checkValue(reader: JsonReader, depth: Int) {
            require(depth <= 16)
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val keys = mutableSetOf<String>()
                    while (reader.hasNext()) {
                        require(keys.add(reader.nextName()))
                        checkValue(reader, depth + 1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) checkValue(reader, depth + 1)
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }

        fun parse(text: String): ProtocolSpec {
            require(text.toByteArray().size <= MAX_BYTES)
            JsonReader(text.reader()).use {
                it.strictness = Strictness.STRICT
                checkValue(it, 0)
                require(it.peek() == JsonToken.END_DOCUMENT)
            }
            val root = JsonParser.parseString(text).asJsonObject
            require(root["version"].toString() == "1")
            val type = root.string("type")
            val title = root.string("title")
            require(identifier.matches(type) && title.length <= 96)
            val order = root["order"]?.toString()?.toIntOrNull() ?: run {
                require(!root.has("order"))
                155
            }
            require(order in 0..9999)
            val editor = if (root.has("editor")) root.string("editor") else null
            val variant = if (root.has("variant")) root.string("variant") else null
            val common = setOf("version", "type", "title", "order")
            val fieldOrder = root["fieldOrder"]?.asJsonArray?.map {
                require(it.asJsonPrimitive.isString)
                it.asString.also { key -> require(key.length in 1..96) }
            }.orEmpty()
            require(fieldOrder.size <= 128 && fieldOrder.distinct().size == fieldOrder.size)
            val template = if (editor != null) {
                require((root.keySet() - common - setOf("editor", "variant", "fieldOrder")).isEmpty())
                require(identifier.matches(editor))
                if (type == "vless") require(editor == "vmess" && variant == "vless")
                else require(editor == type && variant == null)
                null
            } else {
                require((root.keySet() - common - setOf("fields", "defaults")).isEmpty())
                OutboundTemplate.fromJson(root.deepCopy())
            }
            return ProtocolSpec(type, title, order, editor, variant, fieldOrder, template, text)
        }

        fun JsonObject.string(key: String): String {
            val value = getAsJsonPrimitive(key)
            require(value.isString)
            return value.asString.also { s ->
                require(s.isNotBlank() && s.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
            }
        }
    }
}

internal class ProtocolSnapshot(
    val bundled: Map<String, ProtocolSpec>,
    val local: Map<String, ProtocolSpec>
) {
    val entries = (bundled + local).values.sortedWith(compareBy({ it.order }, { it.filename }))
    val templates = entries.mapNotNull { it.template }.associateBy { it.type }

    fun validate(spec: ProtocolSpec) {
        require(spec.type != "usque") // Local device identity is managed by the WARP tool.
        val original = bundled[spec.filename]
        if (spec.editor != null) {
            require(original != null && original.editor == spec.editor && original.variant == spec.variant)
            require(original.fieldOrder.containsAll(spec.fieldOrder))
        } else {
            require(original?.editor == null)
        }
        require(spec.filename in local || local.size < 128)
    }
}
