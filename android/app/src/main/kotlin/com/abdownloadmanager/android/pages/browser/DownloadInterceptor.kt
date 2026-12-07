package com.abdownloadmanager.android.pages.browser

import android.webkit.CookieManager
import android.webkit.URLUtil
import com.abdownloadmanager.android.ui.widget.WebViewState
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.util.HttpUrlUtils
import java.util.Locale

private val captureHeaders = setOf("cookie", "referer", "user-agent", "authorization")

typealias ABDMWebRequestId = String

data class ABDMWebRequest(
    val url: String,
    val headers: Map<String, String>,
    val page: String?,
) {
    val id: ABDMWebRequestId = url
}

interface RequestInterceptor {
    fun interceptRequest(tabId: String, request: ABDMWebRequest)
}

class DownloadInterceptor(
    private val onNewDownload: (newDownloads: List<AddDownloadCredentialsInUiProps>) -> Unit,
) : RequestInterceptor {
    private val requests = BrowserRequestCache<ABDMWebRequest>()
    private val pageCapture = BrowserPageCapture()

    fun onPageStarted(tabId: String, url: String) {
        requests.clearTab(tabId)
        pageCapture.open(tabId, url)
    }

    internal fun pageGeneration(tabId: String, url: String) = pageCapture.generation(tabId, url)

    internal fun reviewPage(
        tab: ABDMBrowserTab,
        page: String,
        userAgent: String?,
        documentLinks: List<BrowserPageLink>,
    ): Boolean {
        val candidates = documentLinks.mapNotNull { captureCandidate(it, fromPage = true) } +
            pageCapture.candidates(tab.tabId)
        val urls = candidates.distinctBy { browserHttpUrl(it.url)?.toString() }
        var remaining = 65_536
        val downloads = buildList {
            for (candidate in urls) {
                val request = getWebRequestOrDefault(
                    candidate.url, userAgent, page, tab.tabState, tab.tabId, consume = false,
                )
                val headers = request.headers.filter { (name, value) ->
                    name.lowercase(Locale.ROOT) in captureHeaders &&
                        value.length <= 8192
                }
                val cost = candidate.url.length + page.length + headers.entries.sumOf { it.key.length + it.value.length } + 128
                if (size == 80) break
                if (cost > remaining) continue
                remaining -= cost
                add(request.copy(headers = headers, page = page).toDownload(candidate.isHls))
            }
        }
        if (downloads.isEmpty()) return false
        onNewDownload(downloads)
        return true
    }

    fun onDownloadStart(
        url: String?,
        userAgent: String?,
        page: String?,
        tab: ABDMBrowserTab,
        mimeType: String? = null,
        contentDisposition: String? = null,
    ) {
        if (url == null) {
            return
        }
        if (!HttpUrlUtils.isValidUrl(url)) {
            return
        }
        val webRequest = getWebRequestOrDefault(
            url = url,
            userAgent = userAgent,
            page = page,
            webViewState = tab.tabState,
            tabId = tab.tabId,
        )
        val isHls = captureCandidate(BrowserPageLink(url, mimeType), fromPage = false)?.isHls == true
        val name = contentDisposition?.takeIf { it.isNotBlank() }
            ?.let { URLUtil.guessFileName(url, it, mimeType) }
        onNewDownload(listOf(webRequest.toDownload(isHls, name)))
    }

    private fun ABDMWebRequest.toDownload(isHls: Boolean, name: String? = null) =
        AddDownloadCredentialsInUiProps(
            credentials = if (isHls) {
                HLSDownloadCredentials(link = url, headers = headers, downloadPage = page)
            } else {
                HttpDownloadCredentials(link = url, headers = headers, downloadPage = page)
            },
            extraConfig = AddDownloadCredentialsInUiProps.Configs(suggestedName = name),
        )

    override fun interceptRequest(tabId: String, request: ABDMWebRequest) {
        requests.put(tabId, request.url, request.copy(headers = request.headers.toMap()))
        request.page?.let { pageCapture.record(tabId, it, BrowserPageLink(request.url)) }
    }

    fun clearTab(tabId: String) {
        requests.clearTab(tabId)
        pageCapture.clear(tabId)
    }

    private fun getWebRequestOrDefault(
        url: String,
        userAgent: String?,
        page: String?,
        webViewState: WebViewState,
        tabId: String,
        consume: Boolean = true,
    ): ABDMWebRequest {
        var request = if (consume) requests.take(tabId, url) else requests.peek(tabId, url)
        if (request == null) {
            request = ABDMWebRequest(
                url = url,
                headers = emptyMap(),
                page = getPageUrl(webViewState) ?: page,
            )
        }
        return request
            .withUserAgent(userAgent)
            .withCookieManagerCookies()
    }

    private fun ABDMWebRequest.withUserAgent(userAgent: String?): ABDMWebRequest {
        val request = this
        if (userAgent == null) {
            return request
        }
        val userAgentKey = "User-Agent"
        if (request.headers.keys.any { it.equals(userAgentKey, ignoreCase = true) }) {
            return request
        }
        return request.copy(
            headers = request.headers.plus(
                userAgentKey to userAgent
            )
        )
    }

    private fun ABDMWebRequest.withCookieManagerCookies(): ABDMWebRequest {
        val request = this
        val cookieFromCookieManager =
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() } ?: return request
        val cookieKey = "Cookie"
        // Prefer the actual intercepted Cookie header; never append duplicate cookies.
        if (request.headers.any { (key, value) -> key.equals(cookieKey, true) && value.isNotBlank() }) {
            return request
        }
        return request.copy(headers = request.headers.filterKeys { !it.equals(cookieKey, true) } +
            (cookieKey to cookieFromCookieManager))
    }

    private fun getPageUrl(state: WebViewState): String? {
        return state.lastLoadedUrl
    }

}
