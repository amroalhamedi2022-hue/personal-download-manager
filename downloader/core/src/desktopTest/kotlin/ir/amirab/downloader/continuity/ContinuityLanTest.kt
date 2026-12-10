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

    @Test fun qrMapUsesAuthenticatedReceiverIdAndDoesNotRequireExistingReceiverTask() {
        val root = Files.createTempDirectory("continuity-qr-map").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val sender = ContinuityTaskStore(root.resolve("sender"), "tablet")
            val receiver = ContinuityTaskStore(root.resolve("receiver"), "phone")
            val bytes = "verified-map-fixture".encodeToByteArray()
            var called = false
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit {
                    offer.serveMap(sender, "qr-map") { id ->
                        called = true
                        assertEquals("phone", id)
                        ContinuityLan.MapPayload(bytes, "test-code")
                    }
                }
                val wrong = offer.code.substringBeforeLast(':') + ":" + "A".repeat(43)
                assertFails { ContinuityLan.receiveMap(receiver, "qr-map", wrong) }
                assertFails { future.get(10, TimeUnit.SECONDS) }
                assertFalse(called)
            }
            ContinuityLan.offer("127.0.0.1").use { offer ->
                val future = executor.submit {
                    offer.serveMap(sender, "qr-map") { id ->
                        assertEquals("phone", id)
                        ContinuityLan.MapPayload(bytes, "test-code")
                    }
                }
                val result = ContinuityLan.receiveMap(receiver, "qr-map", offer.code)
                future.get(10, TimeUnit.SECONDS)
                assertContentEquals(bytes, result.bytes)
                assertEquals("test-code", result.unlockCode)
                assertNull(receiver.load("qr-map"))
            }
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }
}
