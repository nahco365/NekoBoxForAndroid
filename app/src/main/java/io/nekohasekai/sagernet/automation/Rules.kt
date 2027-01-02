package io.nekohasekai.sagernet.automation

import java.util.UUID

internal enum class Mode { OFF, ACTIVE, ALWAYS }
internal enum class Link { ANY, WIFI, MOBILE }
internal enum class Action { DISCONNECT, CURRENT, NODE }

internal data class Rule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val enabled: Boolean = true,
    val link: Link = Link.WIFI,
    val ssid: String = "",
    val bssid: String = "",
    val from: Int = -1,
    val until: Int = -1,
    val charging: Boolean? = null,
    val any: Boolean = false,
    val action: Action = Action.DISCONNECT,
    val node: Long = 0
) {
    val needsIdentity get() = link == Link.WIFI && (ssid.isNotEmpty() || bssid.isNotBlank())
    val hasTime get() = from >= 0
    val valid get() = name.isNotBlank() && (link != Link.ANY || hasTime || charging != null) &&
        (!hasTime || (from in 0..1439 && until in 0..1439 && from != until)) &&
        (link != Link.WIFI || bssid.isBlank() || Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}").matches(bssid)) &&
        (action != Action.NODE || node > 0)

    // Unknown identity must not turn a protected network into a generic Wi-Fi match.
    fun matches(input: Conditions): Boolean? {
        val tests = mutableListOf<Boolean?>()
        if (link != Link.ANY) {
            tests += when {
                link != input.link -> false
                !needsIdentity -> true
                ssid.isNotEmpty() && input.ssid != null && ssid != input.ssid -> false
                bssid.isNotBlank() && input.bssid != null && !bssid.equals(input.bssid, true) -> false
                ssid.isNotEmpty() && input.ssid == null || bssid.isNotBlank() && input.bssid == null -> null
                else -> true
            }
        }
        if (hasTime) tests += if (from < until) input.minute >= from && input.minute < until
            else input.minute >= from || input.minute < until
        if (charging != null) tests += input.charging == charging
        return when {
            tests.isEmpty() -> false
            any in tests -> any
            null in tests -> null
            else -> !any
        }
    }
}

internal data class Conditions(
    val link: Link, val ssid: String?, val bssid: String?, val minute: Int, val charging: Boolean
)

internal data class Plan(val mode: Mode = Mode.OFF, val boot: Boolean = false, val rules: List<Rule> = emptyList()) {
    val needsIdentity get() = rules.any { it.enabled && it.needsIdentity }
    fun firstMatch(input: Conditions): Rule? =
        rules.firstOrNull { it.enabled && it.valid && it.matches(input) != false }
}

// Repeated capabilities callbacks and VPN interface changes must not override a manual choice.
internal class Trigger {
    private var last: Pair<String, String?>? = null
    fun repeats(network: String, ruleId: String?) = last == (network to ruleId)
    fun changed(network: String, ruleId: String?): Boolean {
        val current = network to ruleId
        if (current == last) return false
        last = current
        return true
    }
}
