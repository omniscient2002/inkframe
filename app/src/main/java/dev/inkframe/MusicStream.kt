package dev.inkframe

import java.net.URI

internal fun parseMusicStreamUrl(input: String): String? {
    val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() ||
        uri.rawUserInfo != null || uri.port !in -1..65535) return null
    return "https:" + uri.toASCIIString().substringAfter(':').substringBefore('#')
}
