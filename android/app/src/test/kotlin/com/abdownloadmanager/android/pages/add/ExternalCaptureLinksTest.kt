package com.abdownloadmanager.android.pages.add

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class ExternalCaptureLinksTest {
    private fun encode(url: String) = URLEncoder.encode(url, "UTF-8")
    private fun payload(vararg urls: String) =
        "hyperget://capture?" + urls.joinToString("&") { "url=" + encode(it) }

    @Test fun preservesEncodedSignedQuery() {
        val url = "https://example.org/a.zip?sig=A%2BB%26C&part=2"
        assertEquals(listOf(url), ExternalCaptureLinks.parse(payload(url)))
    }

    @Test fun preservesBatchOrderAndDeduplicates() {
        val a = "https://example.org/a.zip"
        val b = "http://example.org/b.pdf"
        assertEquals(listOf(a,b), ExternalCaptureLinks.parse(payload(a,b,a)))
    }

    @Test fun rejectsUnsupportedTargets() {
        for (url in listOf("file:///tmp/a","javascript:alert(1)","blob:https://example.org/id",
            "https://user:password@example.org/a","https:///a","https://example.org/a\n",
            "https://example.org:99999/a","https://example.org/a b")) {
            assertTrue(url, ExternalCaptureLinks.parse(payload(url)).isEmpty())
        }
    }

    @Test fun rejectsInvalidEnvelopeAndOversizedBatch() {
        for (raw in listOf("hyperget://other?url=x","hyperget://capture/path?url=x",
            "hyperget://capture?url=%ZZ","hyperget://capture?token=x",
            "hyperget://capture?url=https%3A%2F%2Fexample.org%2Fa#fragment",
            payload(*Array(21) { "https://example.org/$it" }),
            payload("https://example.org/" + "a".repeat(8200)))) {
            assertTrue(ExternalCaptureLinks.parse(raw).isEmpty())
        }
    }

    @Test fun refreshRequiresSeparateHostAndOneLink() {
        val url = "https://example.org/new.zip?sig=abc"
        val raw = payload(url).replace("://capture?", "://refresh?")
        assertEquals(url, ExternalCaptureLinks.parseRefresh(raw))
        assertTrue(ExternalCaptureLinks.parse(raw).isEmpty())
        assertEquals(null, ExternalCaptureLinks.parseRefresh(payload(url)))
        assertEquals(null, ExternalCaptureLinks.parseRefresh(payload(url,url).replace("://capture?", "://refresh?")))
    }

    @Test fun rejectsWholeBatchWhenOneEntryIsUnsafe() {
        assertTrue(ExternalCaptureLinks.parse(payload("https://example.org/a","file:///tmp/a")).isEmpty())
    }
}
