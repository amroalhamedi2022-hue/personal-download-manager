package ir.amirab.downloader.continuity

import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import kotlin.test.*

class ContinuityRemoteControlTest {
    @Test fun trustedPausePersistsAndResumeCannotOverrideFrozenPlan() {
        val root = Files.createTempDirectory("hg-control").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val p = ContinuityPassport(ContinuityManifest(downloadId="task",fileName="file.bin",
                fileSize=100,generation=0,receipts=emptyList()),"a".repeat(64),"\"v1\"")
            var host = ContinuityTaskStore(root.resolve("host"),"host")
            val controller = ContinuityTaskStore(root.resolve("controller"),"controller")
            host.importPassport(ContinuityPassportCodec.encode(p))
            controller.importPassport(ContinuityPassportCodec.encode(p))
            val hostKey = ContinuityPeerCredential.create("host","controller")
            val clientKey = ContinuityPeerCredential.accept("controller",hostKey.privateCode())
            assertFalse(hostKey.sessionKey("task",true,false).contentEquals(
                hostKey.sessionKey("task",true,false,remoteControl=true)))
            fun command(c: ContinuityRemoteCommand): ContinuityRemoteStatus {
                val target = host
                ContinuityLan.offerRemote("127.0.0.1",hostKey,target,"task").use { offer ->
                    val future = executor.submit<ContinuityRemoteCommand> { offer.serveRemote(target,"task") }
                    val status = ContinuityLan.commandRemote(controller,"task",offer.endpoint,clientKey,c)
                    assertEquals(c,future.get(10,TimeUnit.SECONDS))
                    return status
                }
            }
            assertFalse(command(ContinuityRemoteCommand.STATUS).paused)
            assertTrue(command(ContinuityRemoteCommand.PAUSE).paused)
            host = ContinuityTaskStore(root.resolve("host"),"host")
            assertTrue(host.load("task")!!.localPaused)
            // A paused worker must not even validate or fetch a URL.
            assertEquals(p,host.fetchNext("task","invalid",ContinuityRangeFetcher(OkHttpClient())).passport)
            assertFalse(controller.load("task")!!.localPaused)
            host.importPassport(controller.exportPassport("task"))
            assertTrue(host.load("task")!!.localPaused)
            assertFalse(command(ContinuityRemoteCommand.RESUME).paused)
            val plan = ContinuityJointPlan.create(p,listOf(JointDevice("host"),JointDevice("controller")),JointMode.EQUAL)
            host.activateJointPlan(plan)
            host.freezeJointPlan("task")
            assertTrue(command(ContinuityRemoteCommand.STATUS).frozen)
            assertFails { host.remoteControl("task",ContinuityRemoteCommand.RESUME) }
            // A normal parts credential cannot authenticate to remote control.
            ContinuityLan.offerRemote("127.0.0.1",hostKey,host,"task").use { offer ->
                val target = host
                val future = executor.submit { offer.serveRemote(target,"task") }
                assertFails { ContinuityLan.connectTrusted(controller,"task",offer.endpoint,clientKey,false) }
                assertFails { future.get(10,TimeUnit.SECONDS) }
            }
        } finally { executor.shutdownNow(); root.deleteRecursively() }
    }

    @Test fun pauseDuringDownloadPreservesCommittedChunkAndStopsNextFetch() {
        val root = Files.createTempDirectory("hg-control-chunk").toFile()
        val executor = Executors.newFixedThreadPool(3)
        val started = java.util.concurrent.CountDownLatch(1)
        val allowResponse = java.util.concurrent.CountDownLatch(1)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1",0),0)
        val length = ContinuityJointPlan.CHUNK + 1
        server.createContext("/file") { ex ->
            try {
                started.countDown()
                check(allowResponse.await(10,TimeUnit.SECONDS))
                ex.responseHeaders.set("Content-Range","bytes 0-${ContinuityJointPlan.CHUNK-1}/$length")
                ex.responseHeaders.set("ETag","\"v1\"")
                ex.sendResponseHeaders(206,ContinuityJointPlan.CHUNK)
                ex.responseBody.use { out ->
                    val buf = ByteArray(64*1024)
                    repeat((ContinuityJointPlan.CHUNK/buf.size).toInt()) { out.write(buf) }
                }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val p = ContinuityPassport(ContinuityManifest(downloadId="task",fileName="file.bin",
                fileSize=length,generation=0,receipts=emptyList()),continuityResourceFingerprint(url),"\"v1\"")
            val host = ContinuityTaskStore(root.resolve("host"),"host")
            val controller = ContinuityTaskStore(root.resolve("controller"),"controller")
            host.importPassport(ContinuityPassportCodec.encode(p))
            controller.importPassport(ContinuityPassportCodec.encode(p))
            val key = ContinuityPeerCredential.create("host","controller")
            val peer = ContinuityPeerCredential.accept("controller",key.privateCode())
            ContinuityLan.offerRemote("127.0.0.1",key,host,"task").use { offer ->
                val listening = executor.submit<ContinuityRemoteCommand> { offer.serveRemote(host,"task") }
                val fetcher = ContinuityRangeFetcher(OkHttpClient())
                val fetching = executor.submit<ContinuityTaskState> { host.fetchNext("task",url,fetcher) }
                assertTrue(started.await(10,TimeUnit.SECONDS))
                val pausing = executor.submit<ContinuityRemoteStatus> {
                    ContinuityLan.commandRemote(controller,"task",offer.endpoint,peer,ContinuityRemoteCommand.PAUSE)
                }
                allowResponse.countDown()
                assertEquals(ContinuityJointPlan.CHUNK,fetching.get(20,TimeUnit.SECONDS).passport.validate().downloadedBytes)
                assertTrue(pausing.get(20,TimeUnit.SECONDS).paused)
                assertEquals(ContinuityRemoteCommand.PAUSE,listening.get(20,TimeUnit.SECONDS))
                assertEquals(ContinuityJointPlan.CHUNK,host.fetchNext("task","invalid",fetcher).passport.validate().downloadedBytes)
                assertEquals(ContinuityJointPlan.CHUNK,host.verifiedLocalBytes("task"))
            }
        } finally {
            allowResponse.countDown(); server.stop(0); executor.shutdownNow(); root.deleteRecursively()
        }
    }
}
