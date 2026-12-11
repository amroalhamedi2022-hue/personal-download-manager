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
    /** Real, locally generated 32x32 H.264 MP4 fixture, two frames. */
    @Test fun manualResumeKeepsRemoteBytesAndAssemblesExactPlayableMp4() {
        val data = java.util.Base64.getDecoder().decode("AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMxbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAA+gAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAlx0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAA+gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAACAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAAAAABAAAAAAHUbWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAABAAAAAQABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABf21pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAT9zdGJsAAAAv3N0c2QAAAAAAAAAAQAAAK9hdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAACAAIABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGlieDI2NAAAAAAAAAAAAAAAGP//AAAANWF2Y0MBZAAK/+EAGGdkAAqs2UlsBEAAAAMAQAAAAwEDxIllgAEABmjr48siwP34+AAAAAAQcGFzcAAAAAEAAAABAAAAFGJ0cnQAAAAAAAAW6AAAAAAAAAAYc3R0cwAAAAAAAAABAAAAAgAAIAAAAAAUc3RzcwAAAAAAAAABAAAAAQAAABxzdHNjAAAAAAAAAAEAAAABAAAAAgAAAAEAAAAcc3RzegAAAAAAAAAAAAAAAgAAAtAAAAANAAAAFHN0Y28AAAAAAAAAAQAAA2EAAABhdWR0YQAAAFltZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAACxpbHN0AAAAJKl0b28AAAAcZGF0YQAAAAEAAAAATGF2ZjYxLjcuMTAzAAAACGZyZWUAAALlbWRhdAAAAq0GBf//qdxF6b3m2Ui3lizYINkj7u94MjY0IC0gY29yZSAxNjQgcjMxMDggMzFlMTlmOSAtIEguMjY0L01QRUctNCBBVkMgY29kZWMgLSBDb3B5bGVmdCAyMDAzLTIwMjMgLSBodHRwOi8vd3d3LnZpZGVvbGFuLm9yZy94MjY0Lmh0bWwgLSBvcHRpb25zOiBjYWJhYz0xIHJlZj0zIGRlYmxvY2s9MTowOjAgYW5hbHlzZT0weDM6MHgxMTMgbWU9aGV4IHN1Ym1lPTcgcHN5PTEgcHN5X3JkPTEuMDA6MC4wMCBtaXhlZF9yZWY9MSBtZV9yYW5nZT0xNiBjaHJvbWFfbWU9MSB0cmVsbGlzPTEgOHg4ZGN0PTEgY3FtPTAgZGVhZHpvbmU9MjEsMTEgZmFzdF9wc2tpcD0xIGNocm9tYV9xcF9vZmZzZXQ9LTIgdGhyZWFkcz0xIGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBucj0wIGRlY2ltYXRlPTEgaW50ZXJsYWNlZD0wIGJsdXJheV9jb21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MyBiX3B5cmFtaWQ9MiBiX2FkYXB0PTEgYl9iaWFzPTAgZGlyZWN0PTEgd2VpZ2h0Yj0xIG9wZW5fZ29wPTAgd2VpZ2h0cD0yIGtleWludD0yNTAga2V5aW50X21pbj0yIHNjZW5lY3V0PTQwIGludHJhX3JlZnJlc2g9MCByY19sb29rYWhlYWQ9NDAgcmM9Y3JmIG1idHJlZT0xIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTE6MS4wMACAAAAAG2WIhAAU//7s2n4FNwxW+fXTIb3gALcrj4CWfQAAAAlBmiFsQS/+tcA=")
        assertEquals(1598, data.size)
        assertEquals("724e6e7017434cda260ba5cc9ffc41e15ddd0f6b6cfd040c102a93da3d93895f", hash(data))
        val root = Files.createTempDirectory("hg-manual-resume").toFile()
        val seen = ConcurrentLinkedQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/video.mp4") { ex ->
            try {
                val range = ex.requestHeaders.getFirst("Range")
                seen.add(range)
                val (a,b) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val payload = data.copyOfRange(a,b+1)
                ex.responseHeaders.set("Content-Range", "bytes $a-$b/${data.size}")
                ex.responseHeaders.set("ETag", "\"v1\"")
                ex.sendResponseHeaders(206, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val initial = ContinuityReceipt(ContinuityRange(0,100), hash(data.copyOf(100)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "video", fileName = "video.mp4",
                fileSize = data.size.toLong(), generation = 1, receipts = listOf(initial), expectedSha256 = hash(data)), continuityResourceFingerprint(url), "\"v1\"")
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            val spare = ContinuityTaskStore(root.resolve("spare"), "spare")
            val original = root.resolve("original").apply { writeBytes(data.copyOf(100) + ByteArray(data.size - 100)) }
            tablet.registerOriginal(passport, original)
            val plan = ContinuityJointPlan.create(passport, listOf(JointDevice("tablet"), JointDevice("phone"), JointDevice("spare")), JointMode.EQUAL)
            tablet.activateJointPlan(plan)
            val initialDoc = tablet.exportPassport("video")
            phone.importPassport(initialDoc)
            spare.importPassport(initialDoc)
            val fetcher = ContinuityRangeFetcher(OkHttpClient())
            phone.fetchNext("video", url, fetcher)
            val phoneRange = plan.assignments.single { it.deviceId == "phone" }.range
            val phoneHeader = "bytes=${phoneRange.start}-${phoneRange.endExclusive - 1}"
            tablet.importPassport(phone.exportPassport("video"))
            tablet.setLocalPaused("video", false, manualResume = true)
            repeat(3) { tablet.fetchNext("video", url, fetcher, manualResume = true) }
            assertTrue(tablet.load("video")!!.passport.validate().allBytesClaimed)
            assertEquals(1, seen.count { it == phoneHeader })
            assertEquals(3, seen.size)
            assertEquals(data.size.toLong() - phoneRange.length, tablet.verifiedLocalBytes("video"))
            assertFailsWith<java.io.IOException> { tablet.prepareAssembly("video") }
            val archive = java.io.ByteArrayOutputStream().also { ContinuityBundle.write(phone, "video", it) }
            ContinuityBundle.read(tablet, archive.toByteArray().inputStream(), "video")
            val prepared = tablet.prepareAssembly("video")
            assertEquals(data.size.toLong(), prepared.file.length())
            assertEquals(hash(data), prepared.result.sha256)
            assertContentEquals(data, prepared.file.readBytes())
            val saved = root.resolve("assembled.mp4").apply { prepared.file.copyTo(this) }
            assertTrue(tablet.verifySavedAssembly("video", prepared.result) { saved.inputStream() }.readbackVerified)
            // An offline peer can independently download the same range; equal
            // duplicate claims do not add bytes or corrupt the assembled output.
            spare.fetchNext("video", url, fetcher)
            tablet.importPassport(spare.exportPassport("video"))
            assertEquals(data.size.toLong(), tablet.load("video")!!.passport.validate().downloadedBytes)
            assertContentEquals(data, tablet.prepareAssembly("video").file.readBytes())
        } finally { server.stop(0); root.deleteRecursively() }
    }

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
