package com.abdownloadmanager.android.pages.add

import com.abdownloadmanager.shared.util.extractors.linkextractor.StringUrlExtractor
import ir.amirab.util.HttpUrlUtils

internal const val MAX_BULK_LINKS = 250
internal const val MAX_BULK_TEXT_LENGTH = 65_536

private val linkStart = Regex("""(?i)(?<!\S)(?=(?:https?|ftp)://)""")

internal fun collectBulkLinks(text: String): List<String> {
    if (text.length > MAX_BULK_TEXT_LENGTH) return emptyList()
    val separated = text.lineSequence().joinToString("\n") { line ->
        // Some hosts export a whitespace-separated list and others one URL per line.
        line.split(linkStart).joinToString("\n")
    }
    return StringUrlExtractor.extract(separated).distinctBy { link ->
        runCatching {
            HttpUrlUtils.createURL(link).newBuilder().fragment(null).build().toString()
        }.getOrDefault(link)
    }
}
