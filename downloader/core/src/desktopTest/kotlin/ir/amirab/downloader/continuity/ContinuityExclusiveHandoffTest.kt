package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityExclusiveHandoffTest {
    @Test fun targetOnlyDownloadsRemainingBytesAndCanHandBackAfterRestart() {
        val root = Files.createTempDirectory("hg-exclusive").toFile()
        val data = ByteArray(100) { (it*7).toByte() }
        fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).continuityHex()
        val requests = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/file") { e ->
            try {
                val range = e.requestHeaders.getFirst("Range")
                synchronized(requests) { requests.add(range) }
                val (a,b) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val payload = data.copyOfRange(a,b+1)
                e.responseHeaders.set("Content-Range","bytes $a-$b/100")
                e.responseHeaders.set("ETag","\"v1\"")
                e.sendResponseHeaders(206,payload.size.toLong())
                e.responseBody.use { it.write(payload) }
            } finally { e.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val first = data.copyOfRange(0,42)
            val receipt = ContinuityReceipt(ContinuityRange(0,42),hash(first),"tablet")
            val p = ContinuityPassport(ContinuityManifest(downloadId="task",fileName="file.bin",
                fileSize=100,generation=1,receipts=listOf(receipt),expectedSha256=hash(data)),
                continuityResourceFingerprint(url),"\"v1\"")
            var tablet = ContinuityTaskStore(root.resolve("tablet"),"tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"),"phone")
            tablet.registerOriginal(p,root.resolve("original").apply { writeBytes(first+ByteArray(58)) })
            val sent = tablet.handoffTo("task","phone")
            val bytes = tablet.exportPassport("task")
            tablet = ContinuityTaskStore(root.resolve("tablet"),"tablet")
            assertTrue(tablet.load("task")!!.localPaused)
            assertFails { tablet.setLocalPaused("task",false) }
            assertFails { tablet.handoffTo("task","other") }
            assertFails { ContinuityTaskStore(root.resolve("other"),"other").importPassport(bytes) }
            val imported = phone.importPassport(bytes)
            assertEquals(42L,imported.passport.validate().downloadedBytes)
            assertEquals("phone",imported.jointPlan!!.devices.first().id)
            assertEquals(58L,imported.jointPlan!!.assignments.sumOf { it.range.length })
            // Return the allocation before fetching, preserving the original 42%.
            val back = phone.handoffTo("task","tablet")
            tablet.importPassport(phone.exportPassport("task"))
            assertFalse(tablet.load("task")!!.localPaused)
            assertTrue(phone.load("task")!!.localPaused)
            assertFails { phone.setLocalPaused("task",false) }
            assertEquals(back.jointPlan,tablet.importPassport(bytes).jointPlan)
            val fetcher = ContinuityRangeFetcher(OkHttpClient())
            tablet.fetchNext("task",url,fetcher)
            assertEquals(listOf("bytes=42-99"),synchronized(requests){requests.toList()})
            assertEquals(100L,tablet.verifiedLocalBytes("task"))
            val result = tablet.prepareAssembly("task")
            assertContentEquals(data,result.file.readBytes())
            assertTrue(result.result.matchesExpectedHash)
            assertTrue(sent.freezes.any { it.deviceId=="tablet" })
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
