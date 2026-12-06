package com.abdownloadmanager.android.pages.editdownload

import ir.amirab.downloader.connection.response.HttpResponseInfo
import org.junit.Assert.*
import org.junit.Test

class HttpRangeMetadataTest {
    private fun response(status: Int = 206, range: String? = "bytes 0-255/33554432", length: String? = "256"): HttpResponseInfo {
        val headers = mutableMapOf<String, String>()
        range?.let { headers["content-range"] = it }
        length?.let { headers["content-length"] = it }
        return HttpResponseInfo(status, "fixture", "http://example.test/fixture", responseHeaders = headers)
    }
    @Test fun validProbe() {
        assertTrue(response().resumeSupport)
        assertEquals(33554432L, response().totalLength ?: -1L)
    }
    @Test fun completeSmallFileRange() = assertTrue(response(range = "bytes 0-255/256").resumeSupport)
    @Test fun invalidLength() = assertFalse(response(length = "255").resumeSupport)
    @Test fun noContentRange() = assertFalse(response(range = null).resumeSupport)
    @Test fun noContentLength() = assertFalse(response(length = null).resumeSupport)
    @Test fun unknownTotal() = assertFalse(response(range = "bytes 0-255/*").resumeSupport)
    @Test fun nonPartial() = assertFalse(response(status = 200).resumeSupport)
    @Test fun unsatisfied() = assertFalse(response(status = 416, range = "bytes */33554432").resumeSupport)
}
