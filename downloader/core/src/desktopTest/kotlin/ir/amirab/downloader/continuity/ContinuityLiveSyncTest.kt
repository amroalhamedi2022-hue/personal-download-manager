package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import kotlin.test.*

class ContinuityLiveSyncTest {
    @Test fun repeatedMetadataRoundsMergeIndependentProgressWithoutMovingParts() {
        val root = Files.createTempDirectory("hg-live").toFile()
        val exec = Executors.newFixedThreadPool(2)
        val data = ByteArray(100) { (it * 13).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/file") { e ->
            try {
                val (a,b) = e.requestHeaders.getFirst("Range").removePrefix("bytes=").split("-").map { it.toInt() }
                val bytes = data.copyOfRange(a,b+1)
                e.responseHeaders.set("Content-Range","bytes $a-$b/100")
                e.responseHeaders.set("ETag","\"v1\"")
                e.sendResponseHeaders(206,bytes.size.toLong())
                e.responseBody.use { it.write(bytes) }
            } finally { e.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val p = ContinuityPassport(ContinuityManifest(downloadId="task",fileName="file.bin",
                fileSize=100,generation=0,receipts=emptyList(),
                expectedSha256=MessageDigest.getInstance("SHA-256").digest(data).continuityHex()),
                continuityResourceFingerprint(url),"\"v1\"")
            val a = ContinuityTaskStore(root.resolve("a"),"a")
            val b = ContinuityTaskStore(root.resolve("b"),"b")
            a.activateJointPlan(ContinuityJointPlan.create(p,listOf(JointDevice("a"),JointDevice("b")),JointMode.EQUAL))
            b.importPassport(a.exportPassport("task"))
            val key = ContinuityPeerCredential.create("a","b")
            val peer = ContinuityPeerCredential.accept("b",key.privateCode())
            assertFalse(key.sessionKey("task",true,true).contentEquals(key.sessionKey("task",true,true,liveSync=true)))
            val fetcher = ContinuityRangeFetcher(OkHttpClient())
            a.fetchNext("task",url,fetcher)
            val changed = CountDownLatch(1)
            val fetched = java.util.concurrent.atomic.AtomicBoolean(false)
            ContinuityLan.offerLive("127.0.0.1",key,a,"task").use { offer ->
                val host = exec.submit<Int> { offer.serveLive(a,"task") }
                val client = exec.submit<Int> {
                    ContinuityLan.liveClient().use {
                        it.synchronize(b,"task",offer.endpoint,peer,rounds=4,intervalMillis=100,
                            onChanged={
                                if (fetched.compareAndSet(false,true)) {
                                    b.fetchNext("task",url,fetcher)
                                    changed.countDown()
                                }
                            })
                    }
                }
                assertTrue(changed.await(5,TimeUnit.SECONDS))
                assertEquals(4,client.get(10,TimeUnit.SECONDS))
                assertEquals(4,host.get(10,TimeUnit.SECONDS))
            }
            assertEquals(100L,a.load("task")!!.passport.validate().downloadedBytes)
            assertEquals(100L,b.load("task")!!.passport.validate().downloadedBytes)
            assertEquals(50L,a.verifiedLocalBytes("task"))
            assertEquals(50L,b.verifiedLocalBytes("task"))
            ContinuityLan.offerLive("127.0.0.1",key,a,"task").use { offer ->
                val host = exec.submit { offer.serveLive(a,"task") }
                assertFails { ContinuityLan.connectTrusted(b,"task",offer.endpoint,peer,true) }
                assertFails { host.get(10,TimeUnit.SECONDS) }
            }
        } finally { server.stop(0); exec.shutdownNow(); root.deleteRecursively() }
    }
}
