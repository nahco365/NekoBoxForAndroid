package io.nekohasekai.sagernet.ui

/** The date is for display. The beta number increases across dates within each base version. */
internal data class BetaVersion(
    val major: Int, val minor: Int, val patch: Int, val number: Int
) : Comparable<BetaVersion> {
    override fun compareTo(other: BetaVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { it.number })

    companion object {
        private val format = Regex("""v?(\d+)\.(\d+)\.(\d+)-\d{8}-Beta([1-9]\d*)""")

        fun parse(value: String): BetaVersion? {
            val match = format.matchEntire(value) ?: return null
            val parts = match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
            return BetaVersion(parts[0], parts[1], parts[2], parts[3])
        }
    }
}
