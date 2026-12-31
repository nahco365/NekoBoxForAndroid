package io.nekohasekai.sagernet.ui

import org.junit.Assert.*
import org.junit.Test

class BetaVersionTest {
    @Test fun comparesNumbersAcrossDatesAndBaseVersions() {
        val beta2 = BetaVersion.parse("1.4.5-20261231-Beta2")!!
        val beta10 = BetaVersion.parse("v1.4.5-20261231-Beta10")!!
        assertTrue(beta10 > beta2)
        assertTrue(BetaVersion.parse("v1.4.5-20270101-Beta11")!! > beta10)
        assertTrue(BetaVersion.parse("v1.4.6-20270101-Beta1")!! > beta10)
        assertEquals(beta2, BetaVersion.parse("v1.4.5-20261231-Beta2"))
    }

    @Test fun ignoresStableAndUnrelatedTags() {
        for (name in listOf("v1.4.5", "v1.4.5-beta.7", "v1.4.5-20261231-Beta0", "nightly")) {
            assertNull(BetaVersion.parse(name))
        }
    }
}
