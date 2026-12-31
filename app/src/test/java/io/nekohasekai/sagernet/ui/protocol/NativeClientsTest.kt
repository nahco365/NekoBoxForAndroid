package io.nekohasekai.sagernet.ui.protocol

import com.google.gson.JsonParser
import io.nekohasekai.sagernet.fmt.OpenVpnImport
import io.nekohasekai.sagernet.fmt.SingBoxProfiles
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NativeClientsTest {
    @Test fun clientRoutingAndDisplayNamesStayCompatible() {
        val endpoints = setOf("openvpn-client", "openconnect", "wireguard", "masque-client")
        assertEquals(endpoints, SingBoxProfiles.endpoints)
        assertEquals(endpoints + "snell", SingBoxProfiles.standaloneTypes)
        assertTrue(SingBoxProfiles.excludedClients.intersect(SingBoxProfiles.standaloneTypes).isEmpty())
        assertEquals("WARP · MASQUE", SingBoxProfiles.displayType("usque"))
        assertEquals("wireguard (sing-box)", SingBoxProfiles.displayType("wireguard"))
        assertEquals("other (sing-box)", SingBoxProfiles.displayType("other"))
        assertEquals("Snell", SingBoxProfiles.displayType("snell"))
        assertEquals("OpenVPN", SingBoxProfiles.displayType("openvpn-client"))
        assertEquals("OpenConnect", SingBoxProfiles.displayType("openconnect"))
        assertEquals("MASQUE", SingBoxProfiles.displayType("masque-client"))
    }

    private fun template(type: String) = OutboundTemplate.parse(
        File("src/main/assets/protocols/outbound-$type.json").readText()
    )

    @Test fun createAndReopenClients() {
        for (type in listOf("openvpn-client", "openconnect", "snell", "masque-client")) {
            val form = template(type)
            val json = form.initialJson()
            val input = form.values(json).toMutableMap()
            for ((key, value) in mapOf("server" to "vpn.example", "server_port" to "8443",
                "psk" to "test", "auth_key" to "example", "username" to "user")) {
                if (key in input) input[key] = value
            }
            val result = form.apply(json, input)
            assertEquals(type, OutboundTemplate.typeOf(result))
            assertEquals(input, form.values(result))
            assertEquals(type in SingBoxProfiles.endpoints, type != "snell")
        }
    }

    @Test fun importsMixedAndEndpointOnlyDocuments() {
        val root = JsonParser.parseString("""{"outbounds":[{"type":"snell"},{"type":"direct"},{"type":"naive"}],
            "endpoints":[{"type":"openvpn-client"},{"type":"openconnect"},{"type":"masque-client"},{"type":"masque-server"},{"type":"tailscale"},{"type":"openvpn-server"}]}""").asJsonObject
        assertEquals(listOf("snell","openvpn-client","openconnect","masque-client"),
            SingBoxProfiles.entries(root).map { it["type"].asString })
        root.remove("outbounds")
        assertEquals(3, SingBoxProfiles.entries(root).size)
    }

    @Test fun snellSwitchDropsIncompatibleFields() {
        val form = template("snell")
        val json = SingBoxProfiles.snell(mapOf("version" to 4, "server" to "example.org", "port" to 443,
            "psk" to "sample", "obfs-opts" to mapOf("mode" to "tls", "host" to "example.org")))!!.toString()
        val converted = form.apply(json, form.values(json) + mapOf("version" to "6", "mode" to "default"))
        val item = JsonParser.parseString(converted).asJsonObject
        assertEquals(6, item["version"].asInt)
        assertFalse(item.has("obfs_host"))
        assertFalse(item.has("obfs_mode"))
        assertEquals("default", item["mode"].asString)
    }

    @Test fun openVpnPreservesAdditionalRemotesAndInlineData() {
        val form = template("openvpn-client")
        val root = OpenVpnImport.parse("""
            client
            dev tun
            remote first.example 443 tcp-client
            remote second.example 1194 udp
            cipher AES-256-GCM
            keepalive 10 60
            redirect-gateway def1
            reneg-sec 0
            <ca>
            line1
            line2
            </ca>
        """.trimIndent())
        val values = form.values(root.toString())
        assertEquals("line1\nline2", values["tls.certificate"])
        val changed = JsonParser.parseString(form.apply(root.toString(), values + ("server" to "new.example"))).asJsonObject
        assertFalse(changed.has("server"))
        assertFalse(changed.has("cipher"))
        assertEquals("60s", changed["ping_restart"].asString)
        assertTrue(changed["renegotiate_disabled"].asBoolean)
        assertEquals("def1", changed["redirect_gateway_flags"].asJsonArray[0].asString)
        assertEquals("second.example", changed["servers"].asJsonArray[1].asJsonObject["server"].asString)
        assertEquals("new.example", changed["servers"].asJsonArray[0].asJsonObject["server"].asString)
        for (line in listOf("key file.key", "<ca>\nmissing-end", "up script", "remote host 65536")) {
            assertTrue(runCatching { OpenVpnImport.parse("remote host\n$line") }.isFailure)
        }
    }
}
