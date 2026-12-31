package io.nekohasekai.sagernet.fmt

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Self-contained OpenVPN client profiles only. Never open referenced paths or run scripts. */
internal object OpenVpnImport {
    private val blocks = mapOf("ca" to "certificate", "cert" to "client_certificate", "key" to "client_key")
    private val wraps = setOf("tls-auth", "tls-crypt", "tls-crypt-v2")
    private val whitespace = Regex("\\s+")

    fun parse(text: String): JsonObject {
        val root = JsonObject().apply { addProperty("type", "openvpn-client") }
        val tls = JsonObject()
        val wrap = JsonObject()
        val lines = text.removePrefix("\uFEFF").lineSequence().iterator()
        val remotes = mutableListOf<List<String>>()
        var port = "1194"
        var protocol = "udp"
        fun network(value: String) = value.removeSuffix("-client").also {
            require(it in setOf("udp", "tcp", "tcp4", "tcp6", "udp4", "udp6"))
        }
        fun direction(value: String) = when (value) {
            "0" -> "server"
            "1" -> "client"
            else -> error("Unsupported OpenVPN key direction")
        }
        while (lines.hasNext()) {
            val line = lines.next().trim()
            if (line.isEmpty() || line.startsWith('#') || line.startsWith(';')) continue
            val words = line.split(whitespace).takeWhile { !it.startsWith('#') && !it.startsWith(';') }
            val key = words.first().removePrefix("--")
            val value = words.getOrNull(1).orEmpty()
            if (key.startsWith('<')) {
                val name = key.removeSurrounding("<", ">")
                val body = mutableListOf<String>()
                var closed = false
                while (lines.hasNext()) {
                    val next = lines.next()
                    if (next.trim() == "</$name>") {
                        closed = true
                        break
                    }
                    body += next
                }
                require(closed && body.isNotEmpty())
                val data = body.joinToString("\n").trim()
                when (name) {
                    in blocks -> tls.addProperty(blocks.getValue(name), data)
                    in wraps -> {
                        wrap.addProperty("type", name.replace('-', '_'))
                        wrap.addProperty("key", data)
                    }
                    "auth-user-pass" -> {
                        require(body.size == 2)
                        root.addProperty("username", body[0])
                        root.addProperty("password", body[1])
                    }
                    else -> error("Unsupported OpenVPN inline block")
                }
                continue
            }
            when (key) {
                "remote" -> { require(words.size in 2..4); remotes += words.drop(1) }
                "port", "rport" -> port = value
                "proto" -> protocol = network(value)
                "dev" -> require(value.startsWith("tun"))
                "auth-user-pass" -> require(value.isEmpty() || value == "[inline]")
                "ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2" -> {
                    require(value == "[inline]") { "OpenVPN requires inline credentials" }
                    if (key == "tls-auth" && words.size > 2) wrap.addProperty("direction", direction(words[2]))
                }
                "key-direction" -> wrap.addProperty("direction", direction(value))
                "cipher" -> if (!root.has("data_ciphers_fallback")) root.addProperty("data_ciphers_fallback", value)
                "auth" -> root.addProperty("auth", value)
                "auth-retry" -> root.addProperty("auth_retry", value)
                "tls-cipher", "tls-groups" -> tls.addProperty(key.removePrefix("tls-"), value)
                "tls-cert-profile" -> tls.addProperty("certificate_profile", value)
                "ns-cert-type" -> tls.addProperty("ns_certificate_type", value)
                "keepalive" -> {
                    require(words.size == 3)
                    root.addProperty("ping_interval", "${value.toUInt()}s")
                    root.addProperty("ping_restart", "${words[2].toUInt()}s")
                }
                "ping" -> root.addProperty("ping_interval", "${value.toUInt()}s")
                "ping-restart", "reneg-sec" -> {
                    val ping = key == "ping-restart"
                    if (value.toUInt() == 0u) root.addProperty(if (ping) "ping_restart_disabled" else "renegotiate_disabled", true)
                    else root.addProperty(if (ping) "ping_restart" else "renegotiate_interval", "${value}s")
                }
                "redirect-gateway" -> {
                    root.addProperty("redirect_gateway", true)
                    root.add("redirect_gateway_flags", JsonArray().apply { words.drop(1).forEach { add(it) } })
                }
                "block-ipv6" -> root.addProperty("block_ipv6", true)
                "explicit-exit-notify" -> root.addProperty("explicit_exit_notify", value.ifBlank { "1" }.toInt())
                "mssfix" -> {
                    if (value == "0") root.addProperty("mss_fix_disabled", true)
                    else if (value.isNotEmpty()) root.addProperty("mss_fix", value.toInt())
                    words.getOrNull(2)?.let { root.addProperty("mss_fix_mode", it) }
                }
                "data-ciphers", "ncp-ciphers" -> root.add("data_ciphers", JsonArray().apply {
                    value.split(':').forEach { add(it) }
                })
                "data-ciphers-fallback" -> root.addProperty("data_ciphers_fallback", value)
                "remote-cert-tls" -> tls.addProperty("remote_certificate_tls", value)
                "tls-version-min", "tls-version-max" -> tls.addProperty(key.removePrefix("tls-").replace('-', '_'), value)
                "verify-x509-name" -> {
                    require(words.size in 2..3)
                    tls.addProperty("server_name", value.removeSurrounding("\""))
                    tls.addProperty("server_name_type", words.getOrNull(2) ?: "subject")
                }
                "peer-fingerprint" -> tls.addProperty("peer_fingerprint", value)
                "tun-mtu" -> root.addProperty("mtu", value.toInt())
                "remote-random" -> root.addProperty("remote_random", true)
                "route-nopull" -> root.addProperty("route_no_pull", true)
                "client", "pull", "tls-client", "nobind", "persist-key", "persist-tun", "verb",
                "resolv-retry", "auth-nocache", "mute", "mute-replay-warnings",
                "connect-retry", "connect-retry-max", "connect-timeout", "fast-io", "sndbuf", "rcvbuf" -> Unit
                else -> error("Unsupported OpenVPN directive")
            }
        }
        require(remotes.isNotEmpty())
        val servers = remotes.map { remote ->
            JsonObject().apply {
                addProperty("server", remote[0].removeSurrounding("\""))
                addProperty("server_port", (remote.getOrNull(1) ?: port).toInt().also { require(it in 1..65535) })
                addProperty("network", network(remote.getOrNull(2) ?: protocol))
            }
        }
        if (servers.size == 1) servers.first().entrySet().forEach { root.add(it.key, it.value) }
        else root.add("servers", JsonArray().apply { servers.forEach { add(it) } })
        if (wrap.has("type")) tls.add("control_wrap", wrap)
        root.add("tls", tls)
        return root
    }
}
