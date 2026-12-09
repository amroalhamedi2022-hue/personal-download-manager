package ir.amirab.downloader.continuity

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityAssemblyCancellationTest {
    @Test fun cancellingMidPartRollsBackOnlyTheUncommittedSuffix() {
        val root = Files.createTempDirectory("hg-assembly-stop").toFile()
        try {
            val data = ByteArray(200_000) { (it*17).toByte() }
            fun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).continuityHex()
            val a = ContinuityReceipt(ContinuityRange(0,100_000),digest(data.copyOfRange(0,100_000)),"a")
            val b = ContinuityReceipt(ContinuityRange(100_000,200_000),digest(data.copyOfRange(100_000,200_000)),"b")
            val m = ContinuityManifest(downloadId="task",fileName="file.bin",fileSize=200_000,generation=1,
                receipts=listOf(a,b),expectedSha256=digest(data))
            val staged = root.resolve("assembly.work")
            var stop = false
            assertFailsWith<ContinuityAssemblyPausedException> {
                ContinuityResumableAssembly.prepare(m,staged,{ receipt ->
                    if (receipt == a) ByteArrayInputStream(data.copyOfRange(0,100_000))
                    else object : ByteArrayInputStream(data.copyOfRange(100_000,200_000)) {
                        override fun read(buf: ByteArray,off: Int,len: Int): Int =
                            super.read(buf,off,len).also { stop = true }
                    }
                },shouldStop={ stop })
            }
            assertEquals(100_000L,staged.length())
            assertContentEquals(data.copyOfRange(0,100_000),staged.readBytes())
            val result = ContinuityResumableAssembly.prepare(m,staged,{ receipt ->
                assertEquals(b,receipt)
                ByteArrayInputStream(data.copyOfRange(100_000,200_000))
            })
            assertTrue(result.matchesExpectedHash)
            assertContentEquals(data,staged.readBytes())
        } finally { root.deleteRecursively() }
    }
}
