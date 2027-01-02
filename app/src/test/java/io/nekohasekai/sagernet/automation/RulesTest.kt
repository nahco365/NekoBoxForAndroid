package io.nekohasekai.sagernet.automation

import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    private val home = Rule(name = "Home", ssid = "Home")
    private val wifi = Rule(name = "Other wifi", action = Action.CURRENT)
    private val sample = Conditions(Link.WIFI, "Home", null, 60, false)

    @Test fun priorityAndDisabled() {
        assertEquals(home, Plan(rules = listOf(home, wifi)).firstMatch(sample))
        assertEquals(wifi, Plan(rules = listOf(wifi, home)).firstMatch(sample))
        assertEquals(wifi, Plan(rules = listOf(home.copy(enabled = false), wifi)).firstMatch(sample))
        assertEquals(wifi, Plan(rules = listOf(home, wifi)).firstMatch(sample.copy(ssid = "home")))
    }
    @Test fun redactedWifiDoesNotFallThrough() {
        val hidden = sample.copy(ssid = null)
        assertNull(home.matches(hidden))
        assertEquals(home, Plan(rules = listOf(home, wifi)).firstMatch(hidden))
        assertFalse(home.matches(hidden.copy(link = Link.MOBILE))!!)
    }
    @Test fun bssidAndSsid() {
        val ap = home.copy(bssid = "a0:b1:c2:d3:e4:ff")
        assertTrue(ap.valid)
        assertFalse(ap.copy(bssid = "a0:b1").valid)
        assertNull(ap.matches(sample))
        assertTrue(ap.matches(sample.copy(bssid = ap.bssid.uppercase()))!!)
        assertFalse(ap.matches(sample.copy(bssid = ap.bssid, ssid = "Cafe"))!!)
    }
    @Test fun overnightAndDaytime() {
        val overnight = home.copy(from = 1380, until = 420)
        assertTrue(overnight.matches(sample)!!)
        assertTrue(overnight.matches(sample.copy(minute = 1380))!!)
        assertFalse(overnight.matches(sample.copy(minute = 420))!!)
        assertFalse(overnight.copy(from = 400).matches(sample)!!)
    }
    @Test fun combinationAndNode() {
        val rule = home.copy(link = Link.MOBILE, charging = false, action = Action.NODE)
        assertFalse(rule.valid)
        assertTrue(rule.copy(node = 42).valid)
        assertFalse(rule.matches(sample)!!)
        assertTrue(rule.copy(any = true).matches(sample)!!)
        assertTrue(rule.matches(sample.copy(link = Link.MOBILE))!!)
        assertFalse(rule.copy(link = Link.ANY, charging = null, node = 42).valid)
    }
    @Test fun duplicateEventsRespectManualChoice() {
        val t = Trigger()
        assertTrue(t.changed("wifi1", home.id))
        assertFalse(t.changed("wifi1", home.id))
        assertTrue(t.changed("wifi2", home.id))
        assertTrue(t.changed("wifi2", null))
        assertTrue(t.changed("wifi2", home.id))
    }
}
