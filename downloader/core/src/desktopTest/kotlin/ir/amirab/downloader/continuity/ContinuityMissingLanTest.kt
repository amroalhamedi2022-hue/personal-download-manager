package ir.amirab.downloader.continuity

import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ContinuityMissingLanTest {
    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).continuityHex()

    @Test fun staleReceiverGetsOnlyUnknownPartsAndEmptyRetrySucceeds() {
        val root = Files.createTempDirectory("hg-missing-lan").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val data = ByteArray(200_000) { (it * 13 + it / 256).toByte() }
            val a = data.copyOfRange(0,100_000)
            val b = data.copyOfRange(100_000,200_000)
            val ra = ContinuityReceipt(ContinuityRange(0,100_000),hash(a),"tablet")
            val rb = ContinuityReceipt(ContinuityRange(100_000,200_000),hash(b),"tablet")
            val initial = ContinuityPassport(ContinuityManifest(downloadId="task",fileName="file.bin",
                fileSize=200_000,generation=1,receipts=listOf(ra),expectedSha256=hash(data)),
                "a".repeat(64),"\"v1\"")
            val complete = initial.copy(manifest=initial.manifest.copy(generation=2,receipts=listOf(ra,rb)))
            val tablet = ContinuityTaskStore(root.resolve("tablet"),"tablet")
            val phone = ContinuityTaskStore(root.resolve("phone"),"phone")
            tablet.registerOriginal(complete,root.resolve("source").apply { writeBytes(data) })
            phone.importPassport(ContinuityPassportCodec.encode(initial))
            phone.receivePart("task",ra) { ByteArrayInputStream(a) }

            val stream = ByteArrayOutputStream()
            assertEquals(100_000L,ContinuityBundle.writeMissing(tablet,"task",stream,setOf(ra.range)))
            assertTrue(stream.size() < 110_000)
            assertEquals(0L,ContinuityBundle.writeMissing(tablet,"task",ByteArrayOutputStream(),setOf(ra.range,rb.range)))

            val credential = ContinuityPeerCredential.create("tablet","phone")
            val peer = ContinuityPeerCredential.accept("phone",credential.privateCode())
            repeat(2) {
                ContinuityLan.offerTrusted("127.0.0.1",credential,tablet,"task",false).use { offer ->
                    val future = executor.submit { offer.serve(tablet,"task") }
                    val state = ContinuityLan.connectTrusted(phone,"task",offer.endpoint,peer,false,missingOnly=true)
                    future.get(10,TimeUnit.SECONDS)
                    assertEquals(200_000L,state.passport.validate().downloadedBytes)
                    assertEquals(200_000L,phone.verifiedLocalBytes("task"))
                    assertEquals(2,state.localParts.size)
                }
            }
            assertContentEquals(data,phone.prepareAssembly("task").file.readBytes())
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }
}
