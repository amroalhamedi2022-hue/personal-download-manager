package ir.amirab.downloader.continuity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class ContinuityCoverageTest {
    private val hash = "a".repeat(64)
    private fun receipt(start: Long, end: Long, device: String = "tablet", digest: String = hash) =
        ContinuityReceipt(ContinuityRange(start, end), digest, device)

    @Test
    fun handoffAt42PercentFetchesOnlyRemainingRanges() {
        val first = listOf(receipt(0, 20), receipt(60, 82))
        val tablet = ContinuityManifest(downloadId = "one", fileName = "video.mp4",
            fileSize = 100, generation = 1, receipts = first)
        val imported = Json.decodeFromString<ContinuityManifest>(Json.encodeToString(ContinuityManifest.serializer(), tablet))
        assertEquals(42L, imported.coverage().downloadedBytes)
        assertEquals(listOf(ContinuityRange(20, 60), ContinuityRange(82, 100)), imported.coverage().missing())
        val phone = imported.copy(generation = 2, receipts = first +
            listOf(receipt(20, 60, "phone"), receipt(82, 100, "phone")))
        val combined = phone.coverage()
        assertEquals(100L, combined.downloadedBytes)
        assertTrue(combined.allBytesClaimed)
        assertEquals(emptyList(), combined.missing())
        assertEquals(42L, combined.availableBytes(setOf("tablet")))
        assertEquals(58L, combined.availableBytes(setOf("phone")))
    }

    @Test
    fun duplicatesCountOnceAndConflictingClaimsFailClosed() {
        val first = receipt(0, 42)
        val duplicate = receipt(0, 42, "phone")
        val c = ContinuityCoverage.from(100, listOf(first, duplicate, first))
        assertEquals(42L, c.downloadedBytes)
        assertEquals(42L, c.availableBytes(setOf("phone", "tablet")))
        assertFalse(c.allBytesClaimed)
        assertFailsWith<IllegalArgumentException> {
            ContinuityCoverage.from(100, listOf(first, duplicate.copy(sha256 = "b".repeat(64))))
        }
        assertFailsWith<IllegalArgumentException> {
            ContinuityCoverage.from(100, listOf(first, receipt(41, 50, "phone")))
        }
    }

    @Test
    fun largeOffsetsAndBounds() {
        val size = Long.MAX_VALUE
        val c = ContinuityCoverage.from(size, listOf(receipt(0, size - 1)))
        assertEquals(size - 1, c.downloadedBytes)
        assertEquals(listOf(ContinuityRange(size - 1, size)), c.missing())
        assertFailsWith<IllegalArgumentException> { ContinuityCoverage.from(10, listOf(receipt(0, 11))) }
        assertFailsWith<IllegalArgumentException> { ContinuityRange(-1, 5) }
        assertFailsWith<IllegalArgumentException> { ContinuityRange(5, 5) }
        assertFailsWith<IllegalArgumentException> { receipt(0, 1, digest = "invalid") }
    }

    @Test
    fun invalidManifestRejectedBeforePlanningIo() {
        val m = ContinuityManifest(downloadId = "one", fileName = "test.iso",
            fileSize = 100, generation = 0, receipts = emptyList())
        assertEquals(listOf(ContinuityRange(0, 100)), m.coverage().missing())
        for (bad in listOf(m.copy(version = 2), m.copy(fileName = "../escape"),
            m.copy(generation = -1), m.copy(fileSize = -1),
            m.copy(expectedSha256 = "invalid"))) {
            assertFailsWith<IllegalArgumentException> { bad.coverage() }
        }
    }
}
