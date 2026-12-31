package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.ui.protocol.OutboundTemplate
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class WarpSettingsTest {
    private val form = OutboundTemplate.parse(File("src/main/assets/protocols/outbound-usque.json").readText())
    private val values = form.values(form.initialJson()) + ("account" to "0".repeat(32))

    @Test fun profileRoundTrip() {
        assertNull(WarpSettings.invalid(form, values))
        val edited = values + mapOf("congestion" to "bbr", "connections" to "8", "sni" to "example.org")
        val json = form.apply(form.initialJson(), edited)
        assertEquals(edited, form.values(json))
        assertFalse(json.contains("private_key"))
        assertFalse(json.contains("access_token"))
    }

    @Test fun validateNetworkAndAccount() {
        for ((key, bad) in mapOf("port" to "0", "mtu" to "1500", "connections" to "9", "account" to "x",
            "sni" to "https://invalid", "timeout" to "1", "keep_alive" to "abc", "endpoint" to "localhost")) {
            assertEquals(key, WarpSettings.invalid(form, values + (key to bad))?.path)
        }
        val ipv6 = values + mapOf("ip_version" to "6", "http_version" to "h2")
        assertEquals("endpoint", WarpSettings.invalid(form, ipv6)?.path)
        assertEquals("endpoint", WarpSettings.invalid(form, ipv6 + ("endpoint" to "192.0.2.1"))?.path)
        assertNull(WarpSettings.invalid(form, ipv6 + ("endpoint" to "2001:db8::1")))
    }
}
