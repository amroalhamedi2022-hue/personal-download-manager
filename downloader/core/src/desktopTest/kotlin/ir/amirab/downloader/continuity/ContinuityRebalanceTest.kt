package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.*

class ContinuityRebalanceTest {
    @Test fun allWorkersFreezeBeforeReallocationAndOldPartsRemainUsable() {
        val bytes = ByteArray(99) { (it * 19).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()
        val root = Files.createTempDirectory("hg-rebalance").toFile()
        val seen = ConcurrentLinkedQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { e ->
            try {
                val request = e.requestHeaders.getFirst("Range")
                seen.add(request)
                val (a,b) = request.removePrefix("bytes=").split("-").map { it.toInt() }
                val payload = bytes.copyOfRange(a,b+1)
                e.responseHeaders.set("Content-Range", "bytes $a-$b/99")
                e.responseHeaders.set("ETag", "\"v1\"")
                e.sendResponseHeaders(206, payload.size.toLong())
                e.responseBody.use { it.write(payload) }
            } finally { e.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val p = ContinuityPassport(ContinuityManifest(downloadId="task", fileName="file.bin",
                fileSize=99, generation=0, receipts=emptyList(), expectedSha256=sha),
                continuityResourceFingerprint(url), "\"v1\"")
            val a = ContinuityTaskStore(root.resolve("a"), "a")
            var b = ContinuityTaskStore(root.resolve("b"), "b")
            val c = ContinuityTaskStore(root.resolve("c"), "c")
            val newcomer = ContinuityTaskStore(root.resolve("d"), "d")
            val oldPlan = ContinuityJointPlan.create(p,listOf(JointDevice("a"),JointDevice("b"),JointDevice("c")),JointMode.EQUAL)
            a.activateJointPlan(oldPlan)
            b.importPassport(a.exportPassport("task")); c.importPassport(a.exportPassport("task"))
            val fetch = ContinuityRangeFetcher(OkHttpClient())
            b.fetchNext("task", url, fetch)
            c.fetchNext("task", url, fetch)
            assertTrue(requireNotNull(b.load("task")).measuredBytesPerSecond > 0)
            assertFails { a.rebalanceJointPlan("task", listOf("a","b","d")) }
            a.freezeJointPlan("task")
            b.freezeJointPlan("task")
            b = ContinuityTaskStore(root.resolve("b"), "b")
            assertFails { b.fetchNext("task", url, fetch) }
            a.importPassport(b.exportPassport("task"))
            assertFails { a.rebalanceJointPlan("task", listOf("a","b","d")) }
            c.freezeJointPlan("task")
            val retired = c.exportPassport("task")
            a.importPassport(retired)
            val successor = requireNotNull(a.rebalanceJointPlan("task",listOf("a","b","d")).jointPlan)
            assertEquals(oldPlan.planId, successor.previousPlanId)
            assertEquals(66L, successor.base.validate().downloadedBytes)
            assertEquals(setOf("a","b","c"), successor.previousFreezes.map { it.deviceId }.toSet())
            assertEquals(33L, successor.assignments.sumOf { it.range.length })
            val next = a.exportPassport("task")
            b.importPassport(next); newcomer.importPassport(next)
            assertFails { c.importPassport(next) }
            assertFails { c.fetchNext("task",url,fetch) }
            a.importPassport(retired)
            assertEquals(successor, a.load("task")?.jointPlan)
            for (store in listOf(a,b,newcomer)) store.fetchNext("task",url,fetch)
            for (store in listOf(b,newcomer)) a.importPassport(store.exportPassport("task"))
            assertEquals(99L,a.load("task")?.passport?.validate()?.downloadedBytes)
            val offsets = seen.flatMap { range ->
                val (start,end) = range.removePrefix("bytes=").split("-").map { it.toInt() }
                (start..end).toList()
            }
            assertEquals((0..98).toList(), offsets.sorted())
            for (store in listOf(b,c,newcomer)) {
                if (store.verifiedLocalBytes("task") > 0) {
                    val archive = ByteArrayOutputStream().also { ContinuityBundle.write(store,"task",it) }
                    ContinuityBundle.read(a, archive.toByteArray().inputStream(),"task")
                }
            }
            val final = root.resolve("final")
            assertTrue(a.assemble("task",final).matchesExpectedHash)
            assertContentEquals(bytes,final.readBytes())
        } finally { server.stop(0); root.deleteRecursively() }
    }

    @Test fun collapseToSingleWorkerAndExpandWithoutReactivatingRetiredWorkers() {
        val root = Files.createTempDirectory("hg-single-worker").toFile()
        try {
            val p = ContinuityPassport(ContinuityManifest(downloadId = "task", fileName = "file.bin",
                fileSize = 100, generation = 0, receipts = emptyList()),
                "a".repeat(64), "\"v1\"")
            val a = ContinuityTaskStore(root.resolve("a"), "a")
            val b = ContinuityTaskStore(root.resolve("b"), "b")
            assertFails { ContinuityJointPlan.create(p, listOf(JointDevice("a")), JointMode.EQUAL) }
            val first = ContinuityJointPlan.create(p, listOf(JointDevice("a"), JointDevice("b")), JointMode.EQUAL)
            a.activateJointPlan(first)
            b.importPassport(a.exportPassport("task"))
            a.freezeJointPlan("task")
            assertFails { a.rebalanceJointPlan("task", listOf("a")) }
            b.freezeJointPlan("task")
            val retired = b.exportPassport("task")
            a.importPassport(retired)
            val solo = requireNotNull(a.rebalanceJointPlan("task", listOf("a")).jointPlan)
            assertEquals(listOf("a"), solo.devices.map { it.id })
            assertEquals(100L, solo.assignments.sumOf { it.range.length })
            assertEquals(first.planId, solo.previousPlanId)
            assertFails { b.importPassport(a.exportPassport("task")) }
            assertFails { b.fetchNext("task", "http://127.0.0.1/file", ContinuityRangeFetcher(OkHttpClient())) }
            assertEquals(solo, a.importPassport(retired).jointPlan)
            a.freezeJointPlan("task")
            val expanded = requireNotNull(a.rebalanceJointPlan("task", listOf("a","c")).jointPlan)
            assertEquals(solo.planId, expanded.previousPlanId)
            assertEquals(listOf(first.planId), expanded.retiredPlanIds)
            val c = ContinuityTaskStore(root.resolve("c"), "c")
            assertEquals(expanded, c.importPassport(a.exportPassport("task")).jointPlan)
            assertEquals(expanded, a.importPassport(retired).jointPlan)
        } finally { root.deleteRecursively() }
    }
}
