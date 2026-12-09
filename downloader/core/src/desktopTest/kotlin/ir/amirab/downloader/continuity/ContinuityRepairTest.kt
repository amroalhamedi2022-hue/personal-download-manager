package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

class ContinuityRepairTest {
    @Test fun repairRequiresOriginalDigestAndDoesNotChangeGlobalProgress() {
        val root = Files.createTempDirectory("continuity-repair").toFile()
        val bytes = ByteArray(128) { it.toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()
        val bad = AtomicBoolean(true)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { ex ->
            try {
                ex.responseHeaders.set("Content-Range", "bytes 0-127/128")
                ex.responseHeaders.set("ETag", "\"v1\"")
                val body = if (bad.get()) ByteArray(128) else bytes
                ex.sendResponseHeaders(206, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val receipt = ContinuityReceipt(ContinuityRange(0, 128), hash, "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "repair",
                fileName = "file.bin", fileSize = 128, generation = 1, receipts = listOf(receipt),
                expectedSha256 = hash), continuityResourceFingerprint(url), "\"v1\"")
            val store = ContinuityTaskStore(root, "phone")
            store.importPassport(ContinuityPassportCodec.encode(passport))
            val fetcher = ContinuityRangeFetcher(OkHttpClient())
            assertFailsWith<IOException> { store.repairFirstLocalPart("repair", url, fetcher) }
            assertEquals(0L, store.verifiedLocalBytes("repair"))
            bad.set(false)
            val repaired = store.repairFirstLocalPart("repair", url, fetcher)
            assertEquals(passport, repaired.passport)
            assertEquals(receipt, repaired.localParts.single().receipt)
            assertEquals(128L, store.verifiedLocalBytes("repair"))
            assertContentEquals(bytes, store.openLocalPart("repair", receipt).use { it.readBytes() })
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
