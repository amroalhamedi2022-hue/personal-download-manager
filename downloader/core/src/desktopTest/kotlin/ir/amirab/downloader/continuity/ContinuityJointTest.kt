package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.*

class ContinuityJointTest {
    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).continuityHex()
    @Test fun offlineWorkersDownloadDisjointRangesAndMergeProgress() {
        val data = ByteArray(100) { (it * 7).toByte() }
        val root = Files.createTempDirectory("hg-joint").toFile()
        val seen = ConcurrentLinkedQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { ex ->
            try {
                val range = ex.requestHeaders.getFirst("Range")
                seen.add(range)
                val (a,b) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val payload = data.copyOfRange(a,b+1)
                ex.responseHeaders.set("Content-Range", "bytes $a-$b/100")
                ex.responseHeaders.set("ETag", "\"v1\"")
                ex.sendResponseHeaders(206,payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val initial = ContinuityReceipt(ContinuityRange(0,42), hash(data.copyOf(42)), "tablet")
            val p = ContinuityPassport(ContinuityManifest(downloadId="joint",fileName="file.bin",
                fileSize=100,generation=1,receipts=listOf(initial),expectedSha256=hash(data)),
                continuityResourceFingerprint(url), "\"v1\"")
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            tablet.registerOriginal(p, root.resolve("source").apply { writeBytes(data.copyOf(42)+ByteArray(58)) })
            val plan = ContinuityJointPlan.create(p,listOf(JointDevice("tablet"),JointDevice("phone")),JointMode.EQUAL)
            assertEquals(listOf(29L,29L),plan.assignments.map { it.range.length })
            tablet.activateJointPlan(plan)
            val initialDocument = tablet.exportPassport("joint")
            assertEquals(plan, ContinuityDocumentCodec.decode(initialDocument).jointPlan)
            phone.importPassport(initialDocument)
            assertEquals(plan, phone.load("joint")?.jointPlan)
            // Legacy development plan can still be read, but is not exported.
            assertEquals(plan, ContinuityDocumentCodec.decode(ContinuityJointCodec.encode(plan)).jointPlan)
            val fetch = ContinuityRangeFetcher(OkHttpClient())
            tablet.fetchNext("joint",url,fetch)
            phone.fetchNext("joint",url,fetch)
            tablet.fetchNext("joint",url,fetch)
            phone.fetchNext("joint",url,fetch)
            assertEquals(setOf("bytes=42-70","bytes=71-99"),seen.toSet())
            assertEquals(2,seen.size)
            val a = tablet.exportPassport("joint")
            val b = phone.exportPassport("joint")
            val updated = ContinuityDocumentCodec.decode(b)
            assertEquals(plan, updated.jointPlan)
            assertEquals(71L, updated.passport.validate().downloadedBytes)
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            try {
                ContinuityLan.offer("127.0.0.1").use { offer ->
                    val serving = executor.submit { offer.serveProgress(tablet, "joint") }
                    val merged = ContinuityLan.synchronizeProgress(phone, "joint", offer.code)
                    assertEquals(100L, merged.passport.validate().downloadedBytes)
                    serving.get(10, java.util.concurrent.TimeUnit.SECONDS)
                }
            } finally { executor.shutdownNow() }
            assertEquals(100L,tablet.load("joint")?.passport?.validate()?.downloadedBytes)
            assertEquals(100L,phone.importPassport(a).passport.validate().downloadedBytes)
            assertEquals(100L, phone.importPassport(initialDocument).passport.validate().downloadedBytes)
            val conflicting = plan.copy(planId = "different-plan")
            assertFailsWith<IllegalArgumentException> {
                phone.importPassport(ContinuityDocumentCodec.encode(ContinuityPassportDocument(p, conflicting)))
            }
            assertEquals(71L,tablet.verifiedLocalBytes("joint"))
            assertEquals(29L,phone.verifiedLocalBytes("joint"))
            val wrong = p.copy(manifest=p.manifest.copy(receipts=listOf(initial,
                ContinuityReceipt(ContinuityRange(42,71),hash(data.copyOfRange(42,71)),"phone"))))
            assertFailsWith<IllegalArgumentException> { tablet.importPassport(ContinuityPassportCodec.encode(wrong)) }
            val archive = java.io.ByteArrayOutputStream().also { ContinuityBundle.write(phone,"joint",it) }
            ContinuityBundle.read(tablet,archive.toByteArray().inputStream(),"joint")
            val final = root.resolve("final")
            assertTrue(tablet.assemble("joint",final).matchesExpectedHash)
            assertContentEquals(data,final.readBytes())
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
