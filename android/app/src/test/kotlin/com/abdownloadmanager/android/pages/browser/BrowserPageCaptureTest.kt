package com.abdownloadmanager.android.pages.browser

import org.junit.Assert.*
import org.junit.Test

class BrowserPageCaptureTest {
    @Test
    fun recognizesProgressiveMediaHlsAndArchivePartsPreservingQuery() {
        val direct = captureCandidate(BrowserPageLink("https://media.example/movie.MP4?signature=a%2Fb"), true)
        assertEquals(BrowserFileCandidate("https://media.example/movie.MP4?signature=a%2Fb", false), direct)
        assertEquals(true, captureCandidate(BrowserPageLink("https://media.example/master.m3u8?token=7"), false)?.isHls)
        assertEquals(true, captureCandidate(BrowserPageLink("https://media.example/watch", "application/vnd.apple.mpegurl"), true)?.isHls)
        assertNotNull(captureCandidate(BrowserPageLink("https://files.example/Game.7z.001"), true))
    }

    @Test
    fun ignoresProtectedOrInaccessibleSchemesAndIndividualStreamSegments() {
        for (url in listOf("blob:https://example.com/123", "file:///sdcard/video.mp4",
            "https://example.com/segment.m4s", "https://example.com/master.mpd",
            "https://user:password@example.com/file.zip")) {
            assertNull(captureCandidate(BrowserPageLink(url, media = true), true))
        }
        assertNotNull(captureCandidate(BrowserPageLink("https://example.com/stream?id=4", media = true), true))
        assertNotNull(captureCandidate(BrowserPageLink("https://example.com/share?id=4", download = true), true))
    }

    @Test
    fun clearsCandidatesOnNavigationAndIsolatesTabs() {
        val capture = BrowserPageCapture()
        val original = "https://example.com/start"
        val next = "https://example.com/next"
        val media = BrowserPageLink("https://cdn.example/master.m3u8")
        capture.open("first", original)
        capture.open("second", original)
        val previousGeneration = capture.generation("first", original)
        capture.record("first", original, media)
        capture.record("first", original, media)
        assertEquals(1, capture.candidates("first").size)
        assertTrue(capture.candidates("second").isEmpty())
        capture.open("first", next)
        capture.record("first", original, media)
        assertTrue(capture.candidates("first").isEmpty())
        assertNotEquals(previousGeneration, capture.generation("first", next))
        capture.record("first", next, media)
        assertEquals(1, capture.candidates("first").size)
        capture.clear("first")
        assertTrue(capture.candidates("first").isEmpty())
    }
}
