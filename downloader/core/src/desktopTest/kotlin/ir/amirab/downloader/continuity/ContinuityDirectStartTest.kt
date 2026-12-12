package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class ContinuityDirectStartTest {
    @Test fun alternatePathWithoutTagUsesOnlySamplesAndResumesMissingBytes() {
        val data = ByteArray(128 * 1024) { ((it * 17 + 1) % 251).toByte() }
        val retained = 65536
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val requested = java.util.concurrent.CopyOnWriteArrayList<LongRange>()
        server.createContext("/new") { e ->
            try {
                val (a,b) = e.requestHeaders.getFirst("Range").removePrefix("bytes=").split("-").map { it.toInt() }
                requested.add(a.toLong()..b.toLong())
                val payload = data.copyOfRange(a,b+1)
                if (e.requestURI.rawQuery == "bad" && a == 0 && b >= 1234) payload[1234] = (payload[1234].toInt() xor 1).toByte()
                e.responseHeaders.set("Content-Range","bytes $a-$b/${data.size}")
                e.sendResponseHeaders(206,payload.size.toLong())
                e.responseBody.use { it.write(payload) }
            } finally { e.close() }
        }
        server.start()
        val root = Files.createTempDirectory("hg-samples").toFile()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            fun hash(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).continuityHex()
            val receipt = ContinuityReceipt(ContinuityRange(0,retained.toLong()), hash(data.copyOf(retained)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId="sample",fileName="file.bin",
                fileSize=data.size.toLong(), generation=1, receipts=listOf(receipt), expectedSha256=hash(data)),
                continuityResourceFingerprint("$base/old"), "\"old\"")
            val store = ContinuityTaskStore(root.resolve("store"),"tablet")
            store.registerOriginal(passport,root.resolve("partial").apply { writeBytes(data.copyOf(retained)+ByteArray(data.size-retained)) })
            val client = OkHttpClient()
            val candidate = ContinuitySourceContext("$base/new")
            assertFailsWith<ContinuityFetchException> {
                ContinuitySourceProbe.prepareReplacement(client,passport,candidate.copy(url="$base/new?bad")) { store.replacementSamples("sample") }
            }
            assertEquals(retained.toLong(),store.verifiedLocalBytes("sample"))
            requested.clear()
            val source = ContinuitySourceProbe.prepareReplacement(client,passport,candidate) { store.replacementSamples("sample") }
            assertNotNull(source.replacement)
            assertTrue(source.replacement!!.comparedBytes <= 32768)
            assertTrue(requested.sumOf { it.last-it.first+1 } <= 32769)
            assertFails { source.copy(url="$base/other").validate(passport) }
            val saved = ContinuitySourceCodec.decode(ContinuitySourceCodec.encode(source))
            saved.validate(passport)
            requested.clear()
            store.fetchNext("sample",saved.url,ContinuityRangeFetcher(client,saved))
            assertEquals(listOf(retained.toLong() until data.size.toLong()),requested.toList())
            val output = root.resolve("complete")
            assertTrue(store.assemble("sample",output).matchesExpectedHash)
            assertContentEquals(data,output.readBytes())
            requested.clear()
            val skipped = ContinuitySourceProbe.prepareReplacement(client,passport,candidate,skipComparison=true) { error("Must not read samples") }
            assertEquals(0L,skipped.replacement!!.comparedBytes)
            assertEquals(listOf(0L..0L),requested.toList())
        } finally { server.stop(0); root.deleteRecursively() }
    }

    @Test fun refreshedLinkRecovers404WithoutDiscardingExistingParts() {
        val data = ByteArray(100) { (it * 11).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = java.util.concurrent.ConcurrentLinkedQueue<String>()
        server.createContext("/file") { e ->
            try {
                val token = e.requestURI.rawQuery
                val range = e.requestHeaders.getFirst("Range")
                requests.add("$token:$range")
                if (token == "token=expired" || e.requestHeaders.getFirst("Referer") != "https://example.test/download") {
                    e.sendResponseHeaders(404, -1)
                } else {
                    val (a,b) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                    val payload = data.copyOfRange(a,b+1)
                    e.responseHeaders.set("Content-Range", "bytes $a-$b/100")
                    e.responseHeaders.set("ETag", if (token == "token=wrong") "\"v2\"" else "\"v1\"")
                    e.sendResponseHeaders(206, payload.size.toLong())
                    e.responseBody.use { it.write(payload) }
                }
            } finally { e.close() }
        }
        server.start()
        val root = Files.createTempDirectory("hg-refresh").toFile()
        try {
            val oldUrl = "http://127.0.0.1:${server.address.port}/file?token=expired"
            fun hash(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()
            val receipt = ContinuityReceipt(ContinuityRange(0,42), hash(data.copyOf(42)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId="refresh",fileName="video.mp4",
                fileSize=100,generation=1,receipts=listOf(receipt),expectedSha256=hash(data)),
                continuityResourceFingerprint(oldUrl), "\"v1\"")
            val store = ContinuityTaskStore(root.resolve("store"), "tablet")
            store.registerOriginal(passport, root.resolve("partial").apply { writeBytes(data.copyOf(42)+ByteArray(58)) })
            val client = OkHttpClient()
            val old = ContinuitySourceContext(oldUrl, headers=mapOf("Referer" to "https://example.test/download"))
            assertFailsWith<ContinuityFetchException> { ContinuitySourceProbe.verifyReplacement(client, passport, old) }
            assertFailsWith<ContinuityFetchException> { ContinuitySourceProbe.verifyReplacement(client, passport, old.copy(url=oldUrl.replace("expired","wrong"))) }
            assertEquals(42L, store.verifiedLocalBytes("refresh"))
            val updated = old.copy(url=oldUrl.replace("expired","fresh"))
            ContinuitySourceProbe.verifyReplacement(client, passport, updated)
            val saved = ContinuitySourceCodec.decode(ContinuitySourceCodec.encode(updated))
            store.fetchNext("refresh", saved.url, ContinuityRangeFetcher(client,saved))
            assertEquals(100L,store.verifiedLocalBytes("refresh"))
            assertEquals(listOf("token=expired:bytes=0-0","token=wrong:bytes=0-0",
                "token=fresh:bytes=0-0","token=fresh:bytes=42-99"),requests.toList())
            val output = root.resolve("complete")
            assertTrue(store.assemble("refresh", output).matchesExpectedHash)
            assertContentEquals(data,output.readBytes())
        } finally { server.stop(0); root.deleteRecursively() }
    }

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
