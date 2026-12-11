package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ContinuityLanTest {
    @Test fun copySnapshotIsIndependentAndKeepsSourceBytes() {
        val root = Files.createTempDirectory("continuity-copy").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val bytes = ByteArray(100_000) { (it * 23).toByte() }
            val original = root.resolve("original").apply { writeBytes(bytes + ByteArray(100_000)) }
            val url = "https://example.test/copy.bin"
            val receipt = ContinuityReceipt(ContinuityRange(0, bytes.size.toLong()),
                MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex(), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "original",
                fileName = "copy.bin", fileSize = 200_000, generation = 1, receipts = listOf(receipt)),
                continuityResourceFingerprint(url), "\"v1\"")
            val sender = ContinuityTaskStore(root.resolve("sender"), "tablet")
            val receiver = ContinuityTaskStore(root.resolve("receiver"), "phone")
            sender.registerOriginal(passport, original)
            sender.forkForTransfer("original", "copy")
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit {
                    offer.serveMap(sender, "copy", includeParts = true) { ContinuitySourceContext(url) }
                }
                ContinuityLan.receiveMap(receiver, "copy", offer.code, includeParts = true)
                future.get(10, TimeUnit.SECONDS)
            }
            assertTrue(sender.deleteLocalTask("copy"))
            assertNull(receiver.load("copy")!!.jointPlan)
            assertFalse(receiver.load("copy")!!.localPaused)
            assertEquals(bytes.size.toLong(), receiver.verifiedLocalBytes("copy"))
            assertEquals(bytes.size.toLong(), sender.verifiedLocalBytes("original"))
            assertContentEquals(bytes + ByteArray(100_000), original.readBytes())
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }

    @Test fun ordinaryFilesUseAuthenticatedStreamWithoutDownloadRecords() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val bytes = ByteArray(300_001) { (it * 17).toByte() }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val sender = executor.submit {
                    offer.serveFiles("files") { output ->
                        output.writeInt(bytes.size)
                        output.write(bytes)
                    }
                }
                val received = ContinuityLan.receiveFiles("files", offer.code) { input ->
                    ByteArray(input.readInt()).also(input::readFully)
                }
                assertContentEquals(bytes, received)
                sender.get(10, TimeUnit.SECONDS)
            }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val sender = executor.submit {
                    offer.serveFiles("files") { output -> output.writeInt(123) }
                }
                assertFails {
                    ContinuityLan.receiveFiles("files", offer.code) { input ->
                        assertEquals(123, input.readInt())
                        error("Receiver save failed")
                    }
                }
                assertFails { sender.get(10, TimeUnit.SECONDS) }
            }
        } finally { executor.shutdownNow() }
    }

    @Test fun encryptedLoopbackTransfersOriginalRangesAndRejectsWrongInvitation() {
        val root = Files.createTempDirectory("continuity-lan").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val data = ByteArray(200_000) { (it * 31).toByte() }
            val sha = MessageDigest.getInstance("SHA-256").digest(data).continuityHex()
            val part = ContinuityReceipt(ContinuityRange(0, data.size.toLong()), sha, "tablet")
            val p = ContinuityPassport(ContinuityManifest(downloadId = "lan", fileName = "lan.bin",
                fileSize = data.size.toLong(), generation = 1, receipts = listOf(part), expectedSha256 = sha),
                "a".repeat(64), "\"v1\"")
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            tablet.registerOriginal(p, root.resolve("source").apply { writeBytes(data) })
            phone.importPassport(ContinuityPassportCodec.encode(p))
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit { offer.serve(tablet, "lan") }
                val code = offer.code
                val wrong = code.substringBeforeLast(':') + ":" + "A".repeat(43)
                assertFails { ContinuityLan.receive(phone, "lan", wrong) }
                assertFails { future.get(10, TimeUnit.SECONDS) }
            }
            assertEquals(0L, phone.verifiedLocalBytes("lan"))
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit { offer.serve(tablet, "lan") }
                ContinuityLan.receive(phone, "lan", offer.code, setOf(part.range))
                future.get(10, TimeUnit.SECONDS)
            }
            val final = root.resolve("final")
            assertTrue(phone.assemble("lan", final).matchesExpectedHash)
            assertContentEquals(data, final.readBytes())
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }
    @Test fun qrMapMovesAllocationAndSourceWithoutTransferringFileBytes() {
        val root = Files.createTempDirectory("continuity-map-lan").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val url = "https://example.test/asset.bin"
            val data = ByteArray(100_000) { (it * 17).toByte() }
            val receipt = ContinuityReceipt(ContinuityRange(0, data.size.toLong()),
                MessageDigest.getInstance("SHA-256").digest(data).continuityHex(), "tablet")
            val p = ContinuityPassport(ContinuityManifest(downloadId = "map", fileName = "asset.bin",
                fileSize = 200_000, generation = 1, receipts = listOf(receipt)),
                continuityResourceFingerprint(url), "\"v1\"")
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            tablet.registerOriginal(p, root.resolve("source").apply { writeBytes(data + ByteArray(100_000)) })
            val context = ContinuitySourceContext(url, headers = mapOf("Authorization" to "Bearer fixture"))
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit { offer.serve(tablet, "map") }
                val fresh = ContinuityTaskStore(root.resolve("fresh"), "fresh")
                ContinuityLan.receive(fresh, "map", offer.code)
                future.get(10, TimeUnit.SECONDS)
                assertEquals(data.size.toLong(), fresh.verifiedLocalBytes("map"))
            }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit {
                    offer.serveMap(tablet, "map") { recipient ->
                        assertEquals("phone", recipient)
                        tablet.handoffTo("map", recipient)
                        context
                    }
                }
                val received = ContinuityLan.receiveMap(phone, "map", offer.code)
                future.get(10, TimeUnit.SECONDS)
                assertEquals(context, received.source)
                phone.importPassport(ContinuityDocumentCodec.encode(received.document))
                assertEquals("phone", phone.load("map")!!.jointPlan!!.devices.first().id)
                assertEquals(0L, phone.verifiedLocalBytes("map"))
                assertEquals(data.size.toLong(), tablet.verifiedLocalBytes("map"))
            }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit { offer.serve(tablet, "map") }
                ContinuityLan.receiveMissing(phone, "map", offer.code)
                future.get(10, TimeUnit.SECONDS)
                assertEquals(data.size.toLong(), phone.verifiedLocalBytes("map"))
            }
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }

    @Test fun movingDownloadResumesAtTheFirstMissingByteAndAssemblesVerifiedFile() {
        val root = Files.createTempDirectory("continuity-move-lan").toFile()
        val executor = Executors.newSingleThreadExecutor()
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val data = ByteArray(262_144) { ((it xor (it shr 8)) * 17).toByte() }
        val saved = 131_072
        val requests = CopyOnWriteArrayList<Pair<String?, String?>>()
        origin.createContext("/file.bin") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            val validator = exchange.requestHeaders.getFirst("If-Range")
            requests.add(range to validator)
            exchange.use {
                if (range != "bytes=$saved-${data.lastIndex}" || validator != "\"v1\"") {
                    exchange.sendResponseHeaders(412, -1)
                } else {
                    exchange.responseHeaders.add("ETag", "\"v1\"")
                    exchange.responseHeaders.add("Content-Range", "bytes $saved-${data.lastIndex}/${data.size}")
                    exchange.sendResponseHeaders(206, (data.size - saved).toLong())
                    exchange.responseBody.write(data, saved, data.size - saved)
                }
            }
        }
        origin.start()
        try {
            fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()
            val url = "http://127.0.0.1:${origin.address.port}/file.bin"
            val source = ContinuitySourceContext(url)
            val bytes = data.copyOf(saved)
            val part = ContinuityReceipt(ContinuityRange(0, saved.toLong()), digest(bytes), "tablet")
            val passport = ContinuityPassport(
                ContinuityManifest(downloadId = "move", fileName = "file.bin", fileSize = data.size.toLong(),
                    generation = 1, receipts = listOf(part), expectedSha256 = digest(data)),
                continuityResourceFingerprint(url), "\"v1\"",
            )
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            val original = root.resolve("staging.bin").apply { writeBytes(bytes + ByteArray(data.size - saved)) }
            val received = ContinuityLan.offer("127.0.0.1").use { offer ->
                val sender = executor.submit {
                    offer.serveMap(tablet, "move", includeParts = true) { recipient ->
                        tablet.registerOriginal(passport, original)
                        tablet.handoffTo("move", recipient)
                        source
                    }
                }
                ContinuityLan.receiveMap(phone, "move", offer.code, includeParts = true).also {
                    sender.get(10, TimeUnit.SECONDS)
                }
            }
            assertEquals(source, received.source)
            val state = assertNotNull(phone.load("move"))
            assertEquals("phone", state.jointPlan?.devices?.first()?.id)
            assertEquals(ContinuityRange(saved.toLong(), data.size.toLong()),
                state.jointPlan?.nextRange("phone", state.passport.validate()))
            assertEquals(saved.toLong(), phone.verifiedLocalBytes("move"))
            assertEquals(saved.toLong(), tablet.verifiedLocalBytes("move"))
            assertTrue(requests.isEmpty())

            val fetcher = ContinuityRangeFetcher(OkHttpClient(), assertNotNull(received.source))
            val completed = phone.fetchNext("move", url, fetcher)
            assertTrue(completed.passport.validate().allBytesClaimed)
            assertEquals(listOf("bytes=$saved-${data.lastIndex}" to "\"v1\""), requests.toList())
            val destination = root.resolve("completed.bin")
            assertTrue(phone.assemble("move", destination).matchesExpectedHash)
            assertContentEquals(data, destination.readBytes())
            assertContentEquals(bytes + ByteArray(data.size - saved), original.readBytes())
        } finally {
            origin.stop(0)
            executor.shutdownNow()
            root.deleteRecursively()
        }
    }
}
