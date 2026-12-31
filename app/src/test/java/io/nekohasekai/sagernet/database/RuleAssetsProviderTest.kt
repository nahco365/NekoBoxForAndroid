package io.nekohasekai.sagernet.database

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RuleAssetsProviderTest {
    @Test fun retiredOrInvalidIdsFallBackToOfficial() {
        for (id in listOf(null, -1, 3, 99)) {
            assertEquals(RuleAssetsProvider.OFFICIAL, RuleAssetsProvider.fromId(id))
        }
        for (provider in RuleAssetsProvider.entries) {
            assertEquals(provider, RuleAssetsProvider.fromId(provider.id))
        }
    }

    @Test fun repositoriesAreSelectedByStableIdAndFile() {
        val meta = RuleAssetsProvider.fromId(4)
        for (file in listOf("geoip.db", "geosite.db")) {
            assertEquals("MetaCubeX/meta-rules-dat", meta.repository(file))
        }
        assertEquals("SagerNet/sing-geoip", RuleAssetsProvider.fromId(0).repository("geoip.db"))
        assertEquals("soffchen/sing-geosite", RuleAssetsProvider.fromId(1).repository("geosite.db"))
        assertEquals("Chocolate4U/Iran-sing-box-rules", RuleAssetsProvider.fromId(2).repository("geoip.db"))
    }

    @Test fun rollingReleaseDetectsBothModifiedAndReplacedAssets() {
        val provider = RuleAssetsProvider.METACUBEX
        val date = "2026-12-31T02:55:05Z"
        val old = provider.version("latest", date, 42)
        assertNotEquals("latest", old)
        assertEquals(old, provider.version("latest", date, 42))
        assertNotEquals(old, provider.version("latest", date, 43))
        assertNotEquals(old, provider.version("latest", "2027-01-01T02:55:05Z", 42))
        assertEquals("20261212", RuleAssetsProvider.OFFICIAL.version("20261212", date, 42))
    }

    @Test fun rejectDamagedDownloadsBeforeReplacement() {
        val file = File.createTempFile("geoip", ".tmp")
        try {
            file.writeText("abc")
            val digest = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            verifyRuleAsset(file, 3, digest)
            verifyRuleAsset(file, 3, null)
            assertTrue(runCatching { verifyRuleAsset(file, 9, digest) }.isFailure)
            file.writeText("abd")
            assertTrue(runCatching { verifyRuleAsset(file, 3, digest) }.isFailure)
        } finally {
            file.delete()
        }
    }
}
