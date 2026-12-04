package ir.amirab.downloader.packagegroup

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackageServiceTest {
    private fun withMetadata(test: (Path) -> Unit) {
        val root = Files.createTempDirectory("hyperget-packages-")
        try {
            test(root.resolve("packages.bin"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun packageIdentityUnicodeAndManualOrderSurviveRestart() = withMetadata { file ->
        val service = PackageService(file)
        val first = service.create("  حزمة الدراسة  ", 2)
        val second = service.create("Second")
        service.addPart(first.id, 30, "https://example.invalid/part1", 1)
        service.addPart(first.id, 31, "https://example.invalid/part2", 2)
        service.reorder(first.id, listOf(31, 30))
        val renamed = service.rename(second.id, "أرشيف 😀")
        val reopened = PackageService(file)
        assertEquals(listOf(first.id, second.id), reopened.list().map { it.id })
        assertEquals("حزمة الدراسة", reopened.get(first.id)?.name)
        assertEquals(listOf(31L, 30L), reopened.get(first.id)?.parts?.map { it.downloadId })
        assertEquals(renamed, reopened.get(second.id))
    }

    @Test
    fun unknownAndMissingPartsDoNotReportFalseTotalOrCompletion() = withMetadata { file ->
        val service = PackageService(file)
        val id = service.create("Parts").id
        service.addPart(id, 1, "https://example.invalid/zip.001")
        val partial = service.reconcilePart(id, 1, 40, 100, false)
        assertNull(partial.missingIndices)
        assertNull(partial.totalBytes)
        assertEquals(40L, partial.downloadedBytes)
        service.setExpectedPartCount(id, 2)
        service.setPartIndex(id, 1, 1)
        assertEquals(listOf(2), service.get(id)?.missingIndices)
        assertFalse(assertNotNull(service.get(id)).complete)
        service.addPart(id, 2, "https://example.invalid/zip.002", 2)
        service.reconcilePart(id, 1, 100, 100, true)
        val complete = service.reconcilePart(id, 2, 140, 140, true)
        assertTrue(complete.complete)
        assertEquals(240L, complete.totalBytes)
        assertEquals(complete, PackageService(file).get(id))
    }

    @Test
    fun duplicateRulesKeepDifferentSignedUrlsAndDoNotStoreTheRawQuery() = withMetadata { file ->
        val service = PackageService(file)
        val id = service.create("Sources", 4).id
        val first = "https://example.invalid/part?signature=SENSITIVE_FIRST"
        val second = "https://example.invalid/part?signature=SENSITIVE_SECOND"
        service.addPart(id, 1, first, 1)
        service.addPart(id, 2, second, 2)
        val before = Files.readAllBytes(file)
        assertFalse(before.decodeToString().contains("SENSITIVE_"))
        assertFailsWith<IllegalArgumentException> { service.addPart(id, 3, first, 3) }
        assertFailsWith<IllegalArgumentException> { service.addPart(id, 3, "third", 2) }
        assertFailsWith<IllegalArgumentException> { service.addPart(id, 2, "third", 3) }
        assertContentEquals(before, Files.readAllBytes(file))
    }

    @Test
    fun invalidCountsAndImpossibleProgressFailWithoutWriting() = withMetadata { file ->
        val service = PackageService(file)
        assertFailsWith<IllegalArgumentException> { service.create("Invalid", 0) }
        assertFailsWith<IllegalArgumentException> { service.create("Invalid", Int.MAX_VALUE) }
        assertFalse(Files.exists(file))
        val id = service.create("Bounded", 4096).id
        service.addPart(id, 1, "source", 4096)
        assertEquals(4095, service.get(id)?.missingIndices?.size)
        val before = Files.readAllBytes(file)
        assertFailsWith<IllegalArgumentException> { service.setExpectedPartCount(id, 2) }
        assertFailsWith<IllegalArgumentException> { service.reconcilePart(id, 1, 101, 100, false) }
        assertFailsWith<IllegalArgumentException> { service.reconcilePart(id, 1, 99, 100, true) }
        assertContentEquals(before, Files.readAllBytes(file))
    }

    @Test
    fun missingStoreStartsEmptyButTruncatedStoreIsNeverOverwritten() = withMetadata { file ->
        val service = PackageService(file)
        assertTrue(service.list().isEmpty())
        service.create("Original")
        val truncated = Files.readAllBytes(file).dropLast(1).toByteArray()
        Files.write(file, truncated)
        assertFailsWith<IOException> { service.list() }
        assertFailsWith<IOException> { service.create("Never overwrite") }
        assertContentEquals(truncated, Files.readAllBytes(file))
    }

    @Test
    fun competingWriterCannotLoseStateAndRetryUsesCurrentSnapshot() = withMetadata { file ->
        val first = PackageService(file)
        val second = PackageService(file)
        val id = first.create("First").id
        val lock = file.resolveSibling("packages.bin.lock")
        FileChannel.open(lock, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                assertFailsWith<IOException> { second.rename(id, "Blocked") }
            }
        }
        second.addPart(id, 1, "one", 1)
        first.addPart(id, 2, "two", 2)
        assertEquals(listOf(1L, 2L), second.get(id)?.parts?.map { it.downloadId })
    }

    @Test
    fun largeCountersAreSafeAndRemovalDoesNotTouchDownloadedFiles() = withMetadata { file ->
        val service = PackageService(file)
        val id = service.create("Huge", 2).id
        val actualDownload = Files.writeString(file.resolveSibling("part1.bin"), "keep me")
        service.addPart(id, 1, "one", 1)
        service.addPart(id, 2, "two", 2)
        service.reconcilePart(id, 1, Long.MAX_VALUE, Long.MAX_VALUE, true)
        val huge = service.reconcilePart(id, 2, 1, 1, true)
        assertEquals(Long.MAX_VALUE, huge.downloadedBytes)
        assertNull(huge.totalBytes)
        assertTrue(huge.complete)
        assertEquals(listOf(1), service.removePart(id, 1).missingIndices)
        assertTrue(service.remove(id))
        assertNull(PackageService(file).get(id))
        assertEquals("keep me", Files.readString(actualDownload))
    }
}
