package io.nekohasekai.sagernet.database

import java.io.File
import java.security.MessageDigest

internal enum class RuleAssetsProvider(
    val id: Int,
    private val geoip: String,
    private val geosite: String = geoip
) {
    OFFICIAL(0, "SagerNet/sing-geoip", "SagerNet/sing-geosite"),
    LOYAL(1, "soffchen/sing-geoip", "soffchen/sing-geosite"),
    IRAN(2, "Chocolate4U/Iran-sing-box-rules"),
    METACUBEX(4, "MetaCubeX/meta-rules-dat");

    fun repository(file: String) = when (file) {
        "geoip.db" -> geoip
        "geosite.db" -> geosite
        else -> error("Unknown rule asset: $file")
    }

    fun version(tag: String, updatedAt: String, assetId: Long): String {
        if (this != METACUBEX) return tag
        // MetaCubeX republishes both files under the same rolling "latest" tag.
        require(updatedAt.isNotBlank() && assetId > 0)
        return "MetaCubeX $updatedAt #$assetId"
    }

    companion object {
        fun fromId(id: Int?) = entries.firstOrNull { it.id == id } ?: OFFICIAL
    }
}

internal fun verifyRuleAsset(file: File, size: Long, digest: String?) {
    check(size > 0 && file.length() == size) { "Incomplete rule database" }
    if (digest == null) return
    val sha = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            sha.update(buffer, 0, read)
        }
    }
    val hex = sha.digest().joinToString("") { "%02x".format(it) }
    check(digest.equals("sha256:$hex", ignoreCase = true)) { "Rule database checksum mismatch" }
}
