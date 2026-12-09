package ir.amirab.downloader.continuity

import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ContinuityTrustedPeerTest {
    @Test fun targetedPairingAndFreshAuthenticatedSessions() {
        val root = Files.createTempDirectory("hg-trusted").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val a = ContinuityPeerCredential.create("tablet", "phone")
            val b = ContinuityPeerCredential.accept("phone", a.privateCode())
            assertEquals("tablet", b.peerId)
            assertFails { ContinuityPeerCredential.accept("other", a.privateCode()) }
            assertFails { ContinuityPeerCredential.restore("other", a.privateCode()) }
            assertFalse(a.toString().contains(a.privateCode()))
            val restored = ContinuityPeerCredential.restore("phone", b.privateCode())
            assertContentEquals(a.sessionKey("task", true, true), restored.sessionKey("task", false, true))
            assertFalse(a.sessionKey("task", true, true).contentEquals(restored.sessionKey("other", false, true)))
            assertFalse(a.sessionKey("task", true, true).contentEquals(restored.sessionKey("task", false, false)))

            val tablet = ContinuityTaskStore(root.resolve("tablet"), "tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"), "phone")
            val passport = ContinuityPassport(ContinuityManifest(downloadId="task", fileName="file.bin",
                fileSize=100, generation=0, receipts=emptyList()), "a".repeat(64), "\"v1\"")
            val bytes = ContinuityPassportCodec.encode(passport)
            tablet.importPassport(bytes); phone.importPassport(bytes)
            repeat(2) {
                ContinuityLan.offerTrusted("127.0.0.1", a, tablet, "task", true).use { offer ->
                    assertFails { offer.code }
                    assertEquals(3, offer.endpoint.split(':').size)
                    val future = executor.submit { offer.serveProgress(tablet, "task") }
                    assertEquals(passport, ContinuityLan.connectTrusted(phone, "task", offer.endpoint, restored, true).passport)
                    future.get(10, TimeUnit.SECONDS)
                }
            }
            val wrong = ContinuityPeerCredential.create("phone", "tablet")
            ContinuityLan.offerTrusted("127.0.0.1", a, tablet, "task", true).use { offer ->
                val future = executor.submit { offer.serveProgress(tablet, "task") }
                assertFails { ContinuityLan.connectTrusted(phone, "task", offer.endpoint, wrong, true) }
                assertFails { future.get(10, TimeUnit.SECONDS) }
            }
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }
}
