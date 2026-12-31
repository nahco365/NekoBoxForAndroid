package io.nekohasekai.sagernet.ui

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun subscriptionWebsite(input: String): HttpUrl? {
    val value = input.trim()
    if (value.isEmpty()) return null
    val address = when {
        value.startsWith("//") -> "https:$value"
        "://" in value -> value
        else -> "https://$value"
    }
    return address.toHttpUrlOrNull()
}
