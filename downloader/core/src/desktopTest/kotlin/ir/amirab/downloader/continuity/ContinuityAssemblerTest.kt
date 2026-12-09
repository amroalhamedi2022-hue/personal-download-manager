package ir.amirab.downloader.continuity

import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinuityAssemblerTest {
    private fun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test
    fun verifiedAssemblyFromTwoDevicesAndRejectionOfCorruption() {
        val bytes = ByteArray(100_000) { (it * 37).toByte() }
        val a = bytes.copyOfRange(0, 42_000)
        val b = bytes.copyOfRange(42_000, bytes.size)
        val m = ContinuityManifest(downloadId = "golden", fileName = "golden.bin",
            fileSize = bytes.size.toLong(), generation = 2,
            receipts = listOf(
                ContinuityReceipt(ContinuityRange(42_000, 100_000), digest(b), "phone"),
                ContinuityReceipt(ContinuityRange(0, 42_000), digest(a), "tablet"),
            ), expectedSha256 = digest(bytes))
        val dir = Files.createTempDirectory("continuity-test").toFile()
        try {
            val out = dir.resolve("golden.bin")
            fun stream(r: ContinuityReceipt) =
                ByteArrayInputStream(if (r.deviceId == "tablet") a else b)
            assertFailsWith<IOException> {
                ContinuityAssembler.assemble(m, out) { r ->
                    if (r.deviceId == "tablet") ByteArrayInputStream(a.copyOf().apply {
                        this[0] = (this[0].toInt() xor 1).toByte()
                    }) else stream(r)
                }
            }
            assertFalse(out.exists())
            assertTrue(dir.listFiles()!!.isEmpty())
            assertFailsWith<IOException> {
                ContinuityAssembler.assemble(m.copy(expectedSha256 = "0".repeat(64)), out, ::stream)
            }
            assertFalse(out.exists())
            val result = ContinuityAssembler.assemble(m, out, ::stream)
            assertTrue(result.matchesExpectedHash)
            assertEquals(digest(bytes), result.sha256)
            assertContentEquals(bytes, out.readBytes())
            assertFailsWith<IOException> { ContinuityAssembler.assemble(m, out, ::stream) }
            assertContentEquals(bytes, out.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }
}
