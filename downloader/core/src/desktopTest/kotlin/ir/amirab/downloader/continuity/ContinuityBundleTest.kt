package ir.amirab.downloader.continuity

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityBundleTest {
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()

    @Test
    fun originalSourceRemainsInPlaceAndTransfersOnlyCommittedRanges() {
        val root = Files.createTempDirectory("continuity-bundle").toFile()
        try {
            val bytes = ByteArray(100) { (it * 13).toByte() }
            val a = bytes.copyOfRange(0, 42)
            val b = bytes.copyOfRange(42, 100)
            val original = root.resolve("original.part")
            original.writeBytes(a + ByteArray(58))
            val ra = ContinuityReceipt(ContinuityRange(0, 42), hash(a), "tablet")
            val rb = ContinuityReceipt(ContinuityRange(42, 100), hash(b), "phone")
            val p = ContinuityPassport(ContinuityManifest(downloadId = "file", fileName = "file.bin",
                fileSize = 100, generation = 1, receipts = listOf(ra), expectedSha256 = hash(bytes)),
                "a".repeat(64), "\"v1\"")
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            tablet.registerOriginal(p, original)
            assertEquals(42L, tablet.verifiedLocalBytes("file"))
            val complete = p.copy(manifest = p.manifest.copy(generation = 2, receipts = listOf(ra, rb)))
            phone.registerOriginal(complete.copy(manifest = complete.manifest.copy(generation = 1, receipts = listOf(rb))),
                root.resolve("phone.part").apply { writeBytes(ByteArray(42) + b) })
            phone.importPassport(ContinuityPassportCodec.encode(complete))
            assertEquals(ContinuityTaskStore.LocalCheck(58, 0, 42), phone.checkLocalParts("file"))
            val archive = ByteArrayOutputStream().also { ContinuityBundle.write(tablet, "file", it) }.toByteArray()
            ContinuityBundle.read(phone, ByteArrayInputStream(archive), "file")
            assertEquals(100L, phone.verifiedLocalBytes("file"))
            assertEquals(ContinuityTaskStore.LocalCheck(100, 0, 0), phone.checkLocalParts("file"))
            val final = root.resolve("final.bin")
            assertTrue(phone.assemble("file", final).matchesExpectedHash)
            assertContentEquals(bytes, final.readBytes())
            assertContentEquals(a + ByteArray(58), original.readBytes())
            ContinuityBundle.read(phone, ByteArrayInputStream(archive), "file")
            assertEquals(100L, phone.verifiedLocalBytes("file"))
            original.writeBytes(ByteArray(100))
            assertEquals(0L, tablet.verifiedLocalBytes("file"))
            assertEquals(ContinuityTaskStore.LocalCheck(0, 42, 0), tablet.checkLocalParts("file"))
        } finally { root.deleteRecursively() }
    }
}
