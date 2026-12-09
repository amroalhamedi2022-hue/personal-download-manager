package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class ContinuityDirectStartTest {
    @Test fun probeRejectsUnsafeSourcesAndProtectedPassportCarriesPlanAndUrl() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val mode = AtomicInteger(0)
        server.createContext("/file") { e ->
            try {
                assertEquals("bytes=0-0", e.requestHeaders.getFirst("Range"))
                e.responseHeaders.set("Content-Range", "bytes 0-0/100")
                e.responseHeaders.set("ETag", if (mode.get() == 2) "W/\"v1\"" else "\"v1\"")
                e.sendResponseHeaders(if (mode.get() == 1) 200 else 206, 1)
                e.responseBody.use { it.write(7) }
            } finally { e.close() }
        }
        server.start()
        val root = Files.createTempDirectory("hg-direct").toFile()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file?token=secret-example"
            val client = OkHttpClient()
            mode.set(1)
            assertFails { ContinuitySourceProbe.create(client, url, "file.bin") }
            mode.set(2)
            assertFails { ContinuitySourceProbe.create(client, url, "file.bin") }
            mode.set(0)
            val p = ContinuitySourceProbe.create(client, url, "file.bin")
            assertEquals(100L, p.manifest.fileSize)
            assertEquals(0L, p.validate().downloadedBytes)
            val plan = ContinuityJointPlan.create(p, listOf(JointDevice("tablet"), JointDevice("phone")), JointMode.EQUAL)
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            tablet.activateJointPlan(plan)
            val doc = ContinuityDocumentCodec.decode(tablet.exportPassport(p.manifest.downloadId))
            val sealed = ContinuityProtectedPassport.seal(doc, url)
            assertTrue(ContinuityProtectedPassport.isProtected(sealed.bytes))
            assertFalse(sealed.bytes.decodeToString().contains("secret-example"))
            assertFails { ContinuityProtectedPassport.open(sealed.bytes, "A".repeat(43)) }
            val corrupted = sealed.bytes.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
            assertFails { ContinuityProtectedPassport.open(corrupted, sealed.code) }
            val opened = ContinuityProtectedPassport.open(sealed.bytes, sealed.code)
            assertEquals(url, opened.url)
            assertEquals(doc, opened.document)
            assertEquals(plan, phone.importPassport(ContinuityDocumentCodec.encode(opened.document)).jointPlan)
            assertFails { ContinuityProtectedPassport.seal(doc, url.replace("/file", "/other")) }
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
