package ir.amirab.downloader.continuity

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityResumableAssemblyTest {
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()

    @Test
    fun checkpointSurvivesRestartMissingPartAndTornSuffix() {
        val root = Files.createTempDirectory("hg-assembly-resume").toFile()
        try {
            val data = ByteArray(300_000) { (it * 31 + it / 256).toByte() }
            val ranges = listOf(ContinuityRange(0,100_000), ContinuityRange(100_000,200_000),
                ContinuityRange(200_000,300_000))
            val receipts = ranges.mapIndexed { i, r -> ContinuityReceipt(r,
                hash(data.copyOfRange(r.start.toInt(), r.endExclusive.toInt())), "device-$i") }
            val manifest = ContinuityManifest(downloadId = "resume", fileName = "movie.mp4",
                fileSize = data.size.toLong(), generation = 1, receipts = receipts, expectedSha256 = hash(data))
            val stage = root.resolve("assembly.work")
            fun bytes(receipt: ContinuityReceipt) = data.copyOfRange(receipt.range.start.toInt(), receipt.range.endExclusive.toInt())
            val reads = mutableListOf<ContinuityRange>()
            assertFailsWith<IOException> {
                ContinuityResumableAssembly.prepare(manifest, stage, { receipt ->
                    reads += receipt.range
                    if (receipt.range == ranges[1]) ByteArrayInputStream(bytes(receipt).copyOf(300))
                    else ByteArrayInputStream(bytes(receipt))
                })
            }
            assertEquals(100_000L, stage.length())
            RandomAccessFile(stage, "rw").use { it.seek(it.length()); it.write(ByteArray(91)) }
            reads.clear()
            val final = ContinuityResumableAssembly.prepare(manifest, stage, { receipt ->
                reads += receipt.range; ByteArrayInputStream(bytes(receipt))
            })
            assertEquals(ranges.drop(1), reads)
            assertEquals(hash(data), final.sha256)
            assertTrue(final.matchesExpectedHash)
            assertContentEquals(data, stage.readBytes())
            // A previously verified stage is checked again, without any part source.
            assertEquals(final, ContinuityResumableAssembly.prepare(manifest, stage, { error("unexpected part read") }))
            RandomAccessFile(stage, "rw").use { it.seek(100_013); it.write(data[100_013].toInt() xor 255) }
            reads.clear()
            ContinuityResumableAssembly.prepare(manifest, stage, { receipt ->
                reads += receipt.range; ByteArrayInputStream(bytes(receipt))
            })
            assertEquals(ranges.drop(1), reads)
            assertContentEquals(data, stage.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun taskStoreResumeDoesNotRequireOriginalPartsAgainAfterVerifiedStage() {
        val root = Files.createTempDirectory("hg-assembly-store").toFile()
        try {
            val data = ByteArray(100) { it.toByte() }
            val receipt = ContinuityReceipt(ContinuityRange(0,100), hash(data), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "id", fileName = "file.bin",
                fileSize = 100, generation = 1, receipts = listOf(receipt), expectedSha256 = hash(data)),
                "a".repeat(64), "\"v1\"")
            val original = root.resolve("original").apply { writeBytes(data) }
            var store = ContinuityTaskStore(root.resolve("store"), "tablet")
            store.registerOriginal(passport, original)
            // Redundant archive input must not copy an already verified original.
            store.receivePart("id", receipt) { error("unexpected duplicate read") }
            assertTrue(store.load("id")!!.localParts.isEmpty())
            val first = store.prepareAssembly("id")
            assertContentEquals(data, first.file.readBytes())
            original.writeBytes(ByteArray(100))
            store = ContinuityTaskStore(root.resolve("store"), "tablet")
            assertEquals(100L, store.assemblyCheckpointBytes("id"))
            val resumed = store.prepareAssembly("id")
            assertEquals(first.result, resumed.result)
            assertContentEquals(data, resumed.file.readBytes())
            assertEquals(null, store.load("id")!!.lastAssembly)
            store.verifySavedAssembly("id", resumed.result) { resumed.file.inputStream() }
            store.discardAssemblyCheckpoint("id")
            assertEquals(0L, store.assemblyCheckpointBytes("id"))
            assertTrue(original.exists())
        } finally { root.deleteRecursively() }
    }
}
