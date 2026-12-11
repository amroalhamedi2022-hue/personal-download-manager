package ir.amirab.downloader.continuity

import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ContinuityLanTest {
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

    @Test fun movingDownloadCarriesSavedBytesAndSourceInOneSession() {
        val root = Files.createTempDirectory("continuity-move-lan").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val url = "https://example.test/file.bin"
            val source = ContinuitySourceContext(url)
            val bytes = ByteArray(131_072) { it.toByte() }
            val part = ContinuityReceipt(ContinuityRange(0, bytes.size.toLong()),
                MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex(), "tablet")
            val passport = ContinuityPassport(
                ContinuityManifest(downloadId = "move", fileName = "file.bin", fileSize = bytes.size * 2L,
                    generation = 1, receipts = listOf(part)),
                continuityResourceFingerprint(url), "\"v1\"",
            )
            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            val original = root.resolve("staging.bin").apply { writeBytes(bytes + bytes) }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val sender = executor.submit {
                    offer.serveMap(tablet, "move", includeParts = true) { recipient ->
                        tablet.registerOriginal(passport, original)
                        tablet.handoffTo("move", recipient)
                        source
                    }
                }
                val map = ContinuityLan.receiveMap(phone, "move", offer.code, includeParts = true)
                sender.get(10, TimeUnit.SECONDS)
                assertEquals(source, map.source)
            }
            val state = assertNotNull(phone.load("move"))
            assertEquals("phone", state.jointPlan?.devices?.first()?.id)
            assertEquals(ContinuityRange(bytes.size.toLong(), bytes.size * 2L),
                state.jointPlan?.nextRange("phone", state.passport.validate()))
            assertEquals(bytes.size.toLong(), phone.verifiedLocalBytes("move"))
            assertEquals(bytes.size.toLong(), tablet.verifiedLocalBytes("move"))
        } finally {
            executor.shutdownNow()
            root.deleteRecursively()
        }
    }
}
