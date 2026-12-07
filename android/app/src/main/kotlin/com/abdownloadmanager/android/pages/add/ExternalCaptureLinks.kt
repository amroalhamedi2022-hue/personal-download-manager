package com.abdownloadmanager.android.pages.add

import java.net.URI
import java.net.URLDecoder

/** Untrusted browser input; no credentials, automatic start, or side effects. */
internal object ExternalCaptureLinks {
    private const val MAX_PAYLOAD = 8192
    private const val MAX_LINKS = 20
    private const val MAX_URL = 4096

    fun parse(raw: String): List<String> = parseForHost(raw, "capture")

    fun parseRefresh(raw: String): String? = parseForHost(raw, "refresh").singleOrNull()

    private fun parseForHost(raw: String, expectedHost: String): List<String> {
        if (raw.length !in 1..MAX_PAYLOAD) return emptyList()
        return try {
            val request = URI(raw)
            if (!request.scheme.equals("hyperget", true) ||
                request.rawAuthority != expectedHost ||
                !request.rawPath.isNullOrEmpty() ||
                request.rawFragment != null
            ) return emptyList()
            val parts = request.rawQuery?.split('&') ?: return emptyList()
            if (parts.size !in 1..MAX_LINKS || (expectedHost == "refresh" && parts.size != 1)) return emptyList()
            parts.map { part ->
                if (!part.startsWith("url=")) return emptyList()
                val url = URLDecoder.decode(part.substring(4), "UTF-8")
                if (url.length !in 1..MAX_URL || url.any { it.isISOControl() || it.isWhitespace() })
                    return emptyList()
                val target = URI(url)
                if (!(target.scheme.equals("http", true) || target.scheme.equals("https", true)) ||
                    target.host.isNullOrBlank() || target.rawUserInfo != null ||
                    target.port !in -1..65535
                ) return emptyList()
                url
            }.distinct()
        } catch (_: IllegalArgumentException) {
            emptyList()
        } catch (_: java.net.URISyntaxException) {
            emptyList()
        }
    }
}
