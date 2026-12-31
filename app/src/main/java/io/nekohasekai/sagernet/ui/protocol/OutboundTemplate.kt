package io.nekohasekai.sagernet.ui.protocol

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.nekohasekai.sagernet.ui.protocol.ProtocolSpec.Companion.string

/** A template describes a single sing-box outbound. No class names or scripts are evaluated. */
internal class OutboundTemplate private constructor(
    val type: String,
    val title: String,
    val fields: List<Field>,
    private val defaults: JsonObject
) {
    enum class Kind { TEXT, SECRET, PORT, INTEGER, BOOLEAN }

    data class Field(val path: String, val label: String, val kind: Kind, val required: Boolean) {
        fun valid(value: String): Boolean = when {
            value.isEmpty() -> !required
            kind == Kind.PORT -> value.toIntOrNull()?.let { it in 1..65535 } == true
            kind == Kind.INTEGER -> value.toLongOrNull() != null
            kind == Kind.BOOLEAN -> value == "true" || value == "false"
            else -> !required || value.isNotBlank()
        }
    }

    companion object {
        private val key = Regex("[a-zA-Z_][a-zA-Z0-9_-]*")

        fun parse(text: String): OutboundTemplate = requireNotNull(ProtocolSpec.parse(text).template)

        internal fun fromJson(root: JsonObject): OutboundTemplate {
            require(root["version"].asInt == 1)
            val type = root["type"].asString
            val title = root["title"].asString
            require(key.matches(type) && title.isNotBlank())
            require(root["fields"].asJsonArray.size() in 1..64)
            val fields = root["fields"].asJsonArray.map { element ->
                val spec = element.asJsonObject
                require((spec.keySet() - setOf("path", "label", "kind", "required")).isEmpty())
                val path = spec.string("path")
                val label = spec.string("label")
                require(path.length <= 160 && path.count { it == '.' } < 12 && label.length <= 96)
                if (spec.has("required")) require(spec["required"].asJsonPrimitive.isBoolean)
                require(path.split('.').all(key::matches) && path.substringBefore('.') !in setOf("type", "tag"))
                require(label.isNotBlank())
                Field(path, label, Kind.valueOf(spec.string("kind").uppercase()),
                    spec["required"]?.asBoolean ?: false)
            }
            require(fields.isNotEmpty())
            val paths = fields.map { it.path }
            require(paths.distinct().size == paths.size)
            require(paths.none { parent -> paths.any { it.startsWith("$parent.") } })
            val defaults = root["defaults"]?.asJsonObject ?: JsonObject()
            require(!defaults.has("tag") && !defaults.has("type"))
            defaults.addProperty("type", type)
            val template = OutboundTemplate(type, title, fields, defaults)
            val initial = template.values(template.initialJson())
            fields.forEach { field ->
                val value = initial.getValue(field.path)
                require(field.kind != Kind.BOOLEAN || !field.required || value.isNotEmpty()) {
                    "Required switches need an explicit default"
                }
                require(value.isEmpty() || (field.kind != Kind.SECRET && field.valid(value)))
            }
            return template
        }

        fun typeOf(json: String): String? = runCatching {
            JsonParser.parseString(json).asJsonObject["type"].asString
        }.getOrNull()
    }

    fun initialJson() = defaults.toString()

    private fun outbound(json: String) = JsonParser.parseString(json).asJsonObject.apply {
        require(get("type").asString == type)
    }

    fun values(json: String): Map<String, String> {
        val root = outbound(json)
        return fields.associate { field ->
            var current = root
            val parts = field.path.split('.')
            for (part in parts.dropLast(1)) {
                current = current[part]?.asJsonObject ?: return@associate field.path to ""
            }
            val value = current[parts.last()]?.asJsonPrimitive
            if (value != null) require(when (field.kind) {
                Kind.TEXT, Kind.SECRET -> value.isString
                Kind.BOOLEAN -> value.isBoolean
                else -> value.isNumber
            })
            field.path to value?.asString.orEmpty()
        }
    }

    // Merge changes into the original JSON so options unknown to the form survive editing.
    fun apply(json: String, input: Map<String, String>): String {
        val original = values(json)
        val root = outbound(json)
        for (field in fields) {
            val value = input.getValue(field.path)
            require(field.valid(value)) { field.label }
            if (value == original[field.path]) continue
            val parts = field.path.split('.')
            var current = root
            for (part in parts.dropLast(1)) {
                current = current[part]?.asJsonObject ?: JsonObject().also { current.add(part, it) }
            }
            if (value.isEmpty()) current.remove(parts.last())
            else current.add(parts.last(), when (field.kind) {
                Kind.PORT, Kind.INTEGER -> JsonPrimitive(value.toLong())
                Kind.BOOLEAN -> JsonPrimitive(value.toBooleanStrict())
                else -> JsonPrimitive(value)
            })
        }
        return root.toString()
    }
}
