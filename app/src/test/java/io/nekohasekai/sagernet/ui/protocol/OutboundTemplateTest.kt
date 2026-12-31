package io.nekohasekai.sagernet.ui.protocol

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class OutboundTemplateTest {
    private val source = checkNotNull(javaClass.getResourceAsStream("/protocols/socks.json"))
        .bufferedReader().use { it.readText() }
    private val template = OutboundTemplate.parse(source)

    private fun bundled(): Map<String, ProtocolSpec> {
        val files = java.io.File("src/main/assets/protocols").listFiles().orEmpty()
        val definitions = files.filter { it.extension == "json" }.map { file ->
            file.inputStream().use(ProtocolSpec::read).also { assertEquals(file.name, it.filename) }
        }
        return definitions.associateBy { it.filename }.also { assertEquals(definitions.size, it.size) }
    }

    @Test fun packagedTemplatesAreValidAndUnique() {
        val native = bundled().values.filter { it.editor != null }.sortedBy { it.order }
        assertEquals(listOf("socks", "http", "shadowsocks", "vmess", "vless", "trojan", "trojan-go",
            "mieru", "naive", "hysteria", "tuic", "shadowtls", "anytls", "ssh", "wireguard", "config", "chain"),
            native.map { it.type })
        assertTrue(native.all { it.fieldOrder.isNotEmpty() })
        assertEquals("vless", native.single { it.type == "vless" }.variant)
        assertEquals("vmess", native.single { it.type == "vless" }.editor)
    }

    @Test fun importedFormCanCoexistWithNativeEditorAndBeRemoved() {
        val base = bundled()
        val spec = ProtocolSpec.read(source.byteInputStream())
        val initial = ProtocolSnapshot(base, emptyMap())
        initial.validate(spec)
        val added = ProtocolSnapshot(base, mapOf(spec.filename to spec))
        assertEquals(2, added.entries.count { it.type == "socks" })
        assertSame(spec.template, added.templates["socks"])
        assertFalse(initial.templates.containsKey("socks"))
        val removed = ProtocolSnapshot(base, added.local - spec.filename)
        assertEquals(initial.entries, removed.entries)
    }

    @Test fun overridePreservesAdapterAndRestoresOriginal() {
        val base = bundled()
        val initial = ProtocolSnapshot(base, emptyMap())
        val changed = ProtocolSpec.parse(base.getValue("socks.json").source.replace("SOCKS", "Alternate"))
        initial.validate(changed)
        val replaced = ProtocolSnapshot(base, mapOf(changed.filename to changed))
        assertEquals("Alternate", replaced.entries.single { it.type == "socks" }.title)
        assertEquals("SOCKS", initial.entries.single { it.type == "socks" }.title)
        val badOrder = ProtocolSpec.parse(base.getValue("socks.json").source.replace("serverPort", "unknown"))
        assertTrue(runCatching { initial.validate(badOrder) }.isFailure)
        val unknown = ProtocolSpec.parse("""{"version":1,"type":"arbitrary","editor":"arbitrary","title":"X"}""")
        assertTrue(runCatching { initial.validate(unknown) }.isFailure)
    }

    @Test fun rejectsBadFilesAndAmbiguousDefinitions() {
        for (bad in listOf(
            source.replace("\"socks\"", "\"../evil\""),
            source.replace("\"version\": 1", "\"version\": 1, \"version\": 1"),
            source.replace("\"version\": 1", "\"version\": 1, \"editor\": \"socks\""),
            source.replace("\"version\": 1", "\"version\": 1, \"command\": \"x\""),
            source + "{}",
            "[".repeat(100) + "]".repeat(100),
            source + " ".repeat(65537)
        )) assertTrue(runCatching { ProtocolSpec.read(bad.byteInputStream()) }.isFailure)
        assertTrue(runCatching { ProtocolSpec.read(byteArrayOf(-1).inputStream()) }.isFailure)
    }

    @Test fun exampleBuildsTypedOutbound() {
        val json = template.initialJson()
        val fields = template.values(json) + mapOf("server" to "example.org", "password" to "a\"b")
        val out = JsonParser.parseString(template.apply(json, fields)).asJsonObject
        assertTrue(out["server_port"].asJsonPrimitive.isNumber)
        assertEquals(1080, out["server_port"].asInt)
        assertEquals("a\"b", out["password"].asString)
        assertFalse(out.has("username"))
        assertEquals("socks", out["type"].asString)
    }

    @Test fun httpExampleImportsAlongsideNativeAndRemovesHiddenSni() {
        val spec = requireNotNull(javaClass.getResourceAsStream("/protocols/outbound-http.json"))
            .use(ProtocolSpec::read)
        val base = bundled()
        ProtocolSnapshot(base, emptyMap()).validate(spec)
        val installed = ProtocolSnapshot(base, mapOf(spec.filename to spec))
        assertEquals(listOf("http.json", "outbound-http.json"),
            installed.entries.filter { it.type == "http" }.map { it.filename })
        val form = installed.templates.getValue("http")
        val json = form.initialJson()
        val values = form.values(json) + mapOf("server" to "proxy.example", "tls.server_name" to "proxy.example")
        val enabled = form.apply(json, values)
        assertEquals(values, form.values(enabled))
        val disabled = form.apply(enabled, values + ("tls.enabled" to "false"))
        val tls = JsonParser.parseString(disabled).asJsonObject.getAsJsonObject("tls")
        assertFalse(tls["enabled"].asBoolean)
        assertFalse(tls.has("server_name"))
    }

    @Test fun managedWarpTemplateCannotBeOverridden() {
        val base = bundled()
        val warp = base.getValue("outbound-usque.json")
        assertTrue(runCatching { ProtocolSnapshot(base, emptyMap()).validate(warp) }.isFailure)
    }

    @Test fun invalidPortsAndMissingRequiredFieldsAreRejected() {
        val json = template.initialJson()
        val defaults = template.values(json)
        assertTrue(runCatching { template.apply(json, defaults) }.isFailure)
        for (port in listOf("0", "65536", "1.5", "abc", "")) {
            val values = defaults + mapOf("server" to "example.org", "server_port" to port)
            assertTrue(runCatching { template.apply(json, values) }.isFailure)
        }
    }

    @Test fun nestedFieldsPreserveUnknownOptions() {
        val spec = OutboundTemplate.parse("""{"version":1,"type":"test","title":"Test","fields":[
            {"path":"tls.enabled","kind":"boolean","label":"TLS"},
            {"path":"count","kind":"integer","label":"Count"}]}""")
        val json = """{"type":"test","tls":{"enabled":false,"other":1},"tag":"x"}"""
        val result = spec.apply(json, mapOf("tls.enabled" to "true", "count" to "9"))
        val out = JsonParser.parseString(result).asJsonObject
        assertEquals("x", out["tag"].asString)
        assertEquals(1, out["tls"].asJsonObject["other"].asInt)
        assertTrue(out["tls"].asJsonObject["enabled"].asBoolean)
        assertEquals(9, out["count"].asInt)
    }

    @Test fun malformedDefinitionsFailClosed() {
        for (bad in listOf("type", "tag", "username", "username.child", "a..b")) {
            assertTrue(runCatching { OutboundTemplate.parse(source.replace("\"server\"", "\"$bad\"")) }.isFailure)
        }
        assertTrue(runCatching { OutboundTemplate.parse(source.replace("\"port\"", "\"code\"")) }.isFailure)
        assertTrue(runCatching { template.values("""{"type":"other"}""") }.isFailure)
    }
}
