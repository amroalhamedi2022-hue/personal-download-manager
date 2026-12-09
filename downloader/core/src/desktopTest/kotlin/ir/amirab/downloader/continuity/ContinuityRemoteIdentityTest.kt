package ir.amirab.downloader.continuity

import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ContinuityRemoteIdentityTest {
    @Test fun differentRepresentationCannotPauseSameIdEvenWithTrustedPair() {
        val root = Files.createTempDirectory("hg-remote-identity").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val m = ContinuityManifest(downloadId="task",fileName="file.bin",fileSize=100,
                generation=0,receipts=emptyList())
            val p = ContinuityPassport(m,"a".repeat(64),"\"v1\"")
            val host = ContinuityTaskStore(root.resolve("host"),"host")
            val client = ContinuityTaskStore(root.resolve("client"),"client")
            host.importPassport(ContinuityPassportCodec.encode(p))
            client.importPassport(ContinuityPassportCodec.encode(p.copy(strongETag="\"v2\"")))
            val key = ContinuityPeerCredential.create("host","client")
            val peer = ContinuityPeerCredential.accept("client",key.privateCode())
            ContinuityLan.offerRemote("127.0.0.1",key,host,"task").use { offer ->
                val job = executor.submit<ContinuityRemoteCommand> { offer.serveRemote(host,"task") }
                assertFails { ContinuityLan.commandRemote(client,"task",offer.endpoint,peer,ContinuityRemoteCommand.PAUSE) }
                assertFails { job.get(10,TimeUnit.SECONDS) }
            }
            assertFalse(host.load("task")!!.localPaused)
            assertContentEquals(p.remoteIdentity(),p.copy(manifest=m.copy(generation=99)).remoteIdentity())
            assertFalse(p.remoteIdentity().contentEquals(p.copy(strongETag="\"v2\"").remoteIdentity()))
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }

    @Test fun archiveMagicIsOnlyAFormatHint() {
        assertTrue(ContinuityBundle.hasArchivePrefix("HGP1".encodeToByteArray()))
        assertFalse(ContinuityBundle.hasArchivePrefix("HGP".encodeToByteArray()))
        assertFalse(ContinuityBundle.hasArchivePrefix("HGETE1".encodeToByteArray()))
        assertFalse(ContinuityBundle.hasArchivePrefix("{}".encodeToByteArray()))
    }
}
