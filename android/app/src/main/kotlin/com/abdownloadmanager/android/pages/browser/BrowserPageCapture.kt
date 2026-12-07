package com.abdownloadmanager.android.pages.browser

import ir.amirab.util.HttpUrlUtils
import kotlinx.serialization.Serializable
import java.util.Locale

private val videoExtensions = setOf("mp4", "webm", "mov", "mkv", "m4v", "avi", "mpeg", "mpg", "ogv")
private val audioExtensions = setOf("mp3", "m4a", "wav", "flac", "ogg", "opus", "aac")
private val fileExtensions = setOf(
    "zip", "rar", "7z", "tar", "tgz", "gz", "bz2", "xz", "iso", "img", "bin",
    "pdf", "epub", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "apk", "exe", "msi", "dmg",
)
private val multipartExtension = Regex("[0-9]{3}")
private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
private val streamParts = setOf("ts", "m4s", "m4f", "cmfv", "cmfa", "mpd")
private val hlsTypes = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl")

@Serializable
internal data class BrowserPageLink(
    val url: String,
    val mime: String? = null,
    val media: Boolean = false,
    val download: Boolean = false,
)

internal data class BrowserFileCandidate(val url: String, val isHls: Boolean)

internal fun browserHttpUrl(value: String) =
    value.takeIf { it.length <= 4096 && (it.startsWith("http://", true) || it.startsWith("https://", true)) }
        ?.let { runCatching { HttpUrlUtils.createURL(it) }.getOrNull() }
        ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
        ?.newBuilder()?.fragment(null)?.build()

internal fun captureCandidate(link: BrowserPageLink, fromPage: Boolean): BrowserFileCandidate? {
    val url = browserHttpUrl(link.url) ?: return null
    val mime = link.mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val extension = url.pathSegments.last().substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (extension in streamParts || mime == "application/dash+xml" || mime.startsWith("text/html")) return null

    val playlist = extension == "m3u8" || mime in hlsTypes
    val ordinaryMedia = extension in videoExtensions || extension in audioExtensions ||
        mime.startsWith("video/") || mime.startsWith("audio/") || link.media
    val ordinaryFile = extension in fileExtensions || extension.matches(multipartExtension) ||
        (fromPage && extension in imageExtensions) || link.download
    if (!playlist && !ordinaryMedia && !ordinaryFile) return null

    return BrowserFileCandidate(link.url.substringBefore('#'), playlist)
}

/** Captures only the current document in each tab. This holds URLs, never session headers. */
internal class BrowserPageCapture {
    private class Page(val url: String, val generation: Long) {
        val candidates = LinkedHashMap<String, BrowserFileCandidate>()
    }

    private val tabs = LinkedHashMap<String, Page>()
    private var generation = 0L

    fun open(tabId: String, url: String) {
        tabs.remove(tabId)
        val canonical = browserHttpUrl(url)?.toString() ?: return
        tabs[tabId] = Page(canonical, ++generation)
        if (tabs.size > 32) tabs.remove(tabs.keys.first())
    }

    fun generation(tabId: String, url: String): Long? =
        tabs[tabId]?.takeIf { it.url == browserHttpUrl(url)?.toString() }?.generation

    fun record(tabId: String, pageUrl: String, link: BrowserPageLink) {
        val page = tabs[tabId] ?: return
        if (page.url != browserHttpUrl(pageUrl)?.toString() || page.candidates.size >= 80) return
        val candidate = captureCandidate(link, fromPage = false) ?: return
        page.candidates.putIfAbsent(candidate.url, candidate)
    }

    fun candidates(tabId: String): List<BrowserFileCandidate> =
        tabs[tabId]?.candidates?.values?.toList().orEmpty()

    fun clear(tabId: String) {
        tabs.remove(tabId)
    }
}

internal const val PAGE_DOWNLOAD_LINKS_JS = """
    (() => {
      const results = [];
      const add = (url, mime, media, download) => {
        if (results.length < 180 && typeof url === 'string' &&
            url.length <= 4096 && /^https?:\/\//i.test(url)) {
          results.push({url, mime: (mime || '').slice(0, 120), media, download});
        }
      };
      for (const node of document.querySelectorAll('video, audio, video source, audio source')) {
        add(node.currentSrc || node.src, node.type, true, false);
      }
      for (const node of document.querySelectorAll('a[href]')) {
        if (results.length >= 180) break;
        const downloadable = node.hasAttribute('download');
        if (downloadable || /\.[a-z\d]{2,5}(?:[?#]|$)/i.test(node.pathname)) {
          add(node.href, node.type, false, downloadable);
        }
      }
      return results;
    })()
"""
