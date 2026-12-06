package com.abdownloadmanager.android.pages.editdownload

import ir.amirab.downloader.downloaditem.http.canConfirmHttpResumeLink
import ir.amirab.downloader.downloaditem.http.isHttpPartResponseAligned
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpResumeLinkPreflightTest {
    private val old = "https://example.test/archive.bin?token=old&file=1"
    private val rotated = "https://example.test/archive.bin?file=1&token=new"
    private val tag = "\"stable-v1\""
    private fun check(url: String = rotated, previous: String? = tag,
                      checked: String? = tag, length: Long? = 4096,
                      oldLength: Long = 4096, range: Boolean = true) =
        canConfirmHttpResumeLink(old, url, previous, oldLength, checked, length, range)

    @Test fun validRotatedToken() = assertTrue(check())
    @Test fun changedFragment() = assertTrue(check(url = old + "#position", previous = null, checked = null, range = false))
    @Test fun differentFileSelector() = assertFalse(check(url = rotated.replace("file=1", "file=2")))
    @Test fun differentPath() = assertFalse(check(url = rotated.replace("archive.bin", "other.bin")))
    @Test fun differentOrigin() = assertFalse(check(url = rotated.replace("example.test", "other.test")))
    @Test fun changedStrongTag() = assertFalse(check(checked = "\"stable-v2\""))
    @Test fun missingNewTag() = assertFalse(check(checked = null))
    @Test fun missingOriginalTag() = assertFalse(check(previous = null))
    @Test fun weakTag() = assertFalse(check(previous = "W/$tag", checked = "W/$tag"))
    @Test fun malformedTag() = assertFalse(check(previous = "\"a\",\"b\"", checked = "\"a\",\"b\""))
    @Test fun differentSize() = assertFalse(check(length = 4097))
    @Test fun unknownSize() = assertFalse(check(length = null))
    @Test fun unknownSavedSize() = assertFalse(check(oldLength = -1))
    @Test fun noRangeSupport() = assertFalse(check(range = false))
    @Test fun alignedPartial() = assertTrue(isHttpPartResponseAligned(4096, 206, 4096L..8191L, 4096))
    @Test fun wrongOffsetSameLength() = assertFalse(isHttpPartResponseAligned(4096, 206, 8192L..12287L, 4096))
    @Test fun rangeIgnoredAfterResume() = assertFalse(isHttpPartResponseAligned(4096, 200, null, 4096))
    @Test fun malformedPartial() = assertFalse(isHttpPartResponseAligned(4096, 206, null, 4096))
    @Test fun mismatchedRangeLength() = assertFalse(isHttpPartResponseAligned(4096, 206, 4096L..8191L, 2048))
    @Test fun fullResponseFromZero() = assertTrue(isHttpPartResponseAligned(0, 200, null, 4096))
}

