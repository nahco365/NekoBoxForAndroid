package io.nekohasekai.sagernet.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubscriptionWebsiteTest {
    @Test fun absentOrInvalidWebsiteHasNoSubtitle() {
        for (input in listOf("", "   ", "https://", "bad host", "file:///tmp/test")) {
            assertNull(subscriptionWebsite(input))
        }
    }

    @Test fun bareDomainUsesHttps() {
        val site = subscriptionWebsite("  Portal.Example.org/help  ")
        assertEquals("portal.example.org", site?.host)
        assertEquals("https", site?.scheme)
    }

    @Test fun subtitleExcludesPortPathAndQuery() {
        val site = subscriptionWebsite("http://portal.example.org:8080/account?ref=x#billing")
        assertEquals("portal.example.org", site?.host)
        assertEquals(8080, site?.port)
        assertEquals("/account", site?.encodedPath)
    }
}
