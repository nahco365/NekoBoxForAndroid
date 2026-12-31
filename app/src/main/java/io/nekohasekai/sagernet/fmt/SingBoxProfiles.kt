package io.nekohasekai.sagernet.fmt

import com.google.gson.JsonObject

/** The core keeps endpoints and ordinary outbounds in separate registries. */
internal object SingBoxProfiles {
    // Metadata for ConfigBean nodes only. Adding a form never enables a core protocol.
    private data class Client(
        val title: String? = null,
        val endpoint: Boolean = false,
        val standalone: Boolean = true
    )

    private val registry = mapOf(
        "snell" to Client("Snell"),
        "openvpn-client" to Client("OpenVPN", endpoint = true),
        "openconnect" to Client("OpenConnect", endpoint = true),
        "wireguard" to Client(endpoint = true),
        "masque-client" to Client("MASQUE", endpoint = true),
        "usque" to Client("WARP · MASQUE", standalone = false)
    )

    val endpoints = registry.filterValues { it.endpoint }.keys
    val standaloneTypes = registry.filterValues { it.standalone }.keys
    val excludedClients = setOf("naive", "tailscale", "openvpn-server", "masque-server", "bridge")
    private val nonProfiles = excludedClients + setOf("dns", "block", "direct", "selector", "urltest")

    @JvmStatic
    fun displayType(type: String): String = registry[type]?.title ?: "$type (sing-box)"

    fun entries(root: JsonObject): List<JsonObject> {
        fun entriesIn(key: String) = root[key]?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
            .filter { it.isJsonObject }.map { it.asJsonObject }
        return (entriesIn("outbounds") + entriesIn("endpoints").filter {
            it["type"]?.takeIf { v -> v.isJsonPrimitive }?.asString in endpoints
        }).filter {
            val type = it["type"]?.takeIf { v -> v.isJsonPrimitive }?.asString
            !type.isNullOrBlank() && type !in nonProfiles
        }
    }

    fun snell(proxy: Map<String, Any?>): JsonObject? {
        val version = proxy["version"]?.toString()?.toIntOrNull() ?: return null
        if (version != 4 && version != 6) return null
        val host = proxy["server"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val port = proxy["port"]?.toString()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val psk = proxy["psk"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        return JsonObject().apply {
            addProperty("type", "snell")
            addProperty("version", version)
            addProperty("server", host)
            addProperty("server_port", port)
            addProperty("psk", psk)
            proxy["name"]?.let { addProperty("tag", it.toString()) }
            proxy["userkey"]?.let { addProperty("userkey", it.toString()) }
            (proxy["reuse"] as? Boolean)?.let { addProperty("reuse", it) }
            if (version == 4) {
                val obfs = proxy["obfs-opts"] as? Map<*, *>
                obfs?.get("mode")?.let { addProperty("obfs_mode", it.toString()) }
                obfs?.get("host")?.let { addProperty("obfs_host", it.toString()) }
            } else proxy["mode"]?.let { addProperty("mode", it.toString()) }
        }
    }
}
