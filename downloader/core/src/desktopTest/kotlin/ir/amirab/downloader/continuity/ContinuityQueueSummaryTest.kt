package ir.amirab.downloader.continuity

import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityQueueSummaryTest {
    private fun passport(id: String, receipts: List<ContinuityReceipt> = emptyList()) =
        ContinuityPassport(ContinuityManifest(downloadId=id,fileName="$id.bin",fileSize=100,
            generation=1,receipts=receipts),"a".repeat(64),"\"v1\"")

    @Test fun corruptRecordDoesNotHideHealthyTasksAndNoDataIsDeleted() {
        val root = Files.createTempDirectory("hg-inventory").toFile()
        try {
            val store = ContinuityTaskStore(root,"tablet")
            store.importPassport(ContinuityPassportCodec.encode(passport("ok")))
            store.importPassport(ContinuityPassportCodec.encode(passport("bad")))
            val dir = MessageDigest.getInstance("SHA-256").digest("bad".encodeToByteArray()).continuityHex()
            val damaged = root.resolve(dir).resolve("state.json")
            damaged.writeText("{ invalid")
            val inventory = store.inventory()
            assertEquals(1,inventory.unreadableTasks)
            assertEquals(listOf("ok"),inventory.tasks.map { it.passport.manifest.downloadId })
            assertFails { store.load("bad") }
            assertEquals("{ invalid",damaged.readText())
            assertEquals(1,store.queueSummary().unfinished)
            assertEquals(1,store.queueSummary().unreadableTasks)
        } finally { root.deleteRecursively() }
    }

    @Test fun statusSeparatesGlobalCompletionLocalPauseAndRemoteOwnership() {
        val p = passport("empty")
        val plan = ContinuityJointPlan.handoff(p,"tablet","phone")
        val full = passport("full",listOf(ContinuityReceipt(ContinuityRange(0,100),"b".repeat(64),"phone")))
        val summary = ContinuityQueueSummary.from(listOf(
            ContinuityTaskState(p.copy(manifest=p.manifest.copy(downloadId="ready",fileName="ready.bin"))),
            ContinuityTaskState(p.copy(manifest=p.manifest.copy(downloadId="paused",fileName="paused.bin")),localPaused=true),
            ContinuityTaskState(p,jointPlan=plan,localPaused=true),
            ContinuityTaskState(full),
            ContinuityTaskState(full.copy(manifest=full.manifest.copy(downloadId="saved",fileName="saved.bin")),
                lastAssembly=ContinuityAssemblyRecord("b".repeat(64),100,1))
        ),"tablet")
        val states = summary.entries.associate { it.id to it.status }
        assertEquals(ContinuityQueueStatus.READY,states["ready"])
        assertEquals(ContinuityQueueStatus.PAUSED,states["paused"])
        assertEquals(ContinuityQueueStatus.WAITING_FOR_PEER,states["empty"])
        assertEquals(ContinuityQueueStatus.AWAITING_ASSEMBLY,states["full"])
        assertEquals(ContinuityQueueStatus.SAVED_PREVIOUSLY,states["saved"])
        assertEquals(4,summary.unfinished)
        assertEquals(1,summary.pendingAssembly)
        assertEquals(0L,summary.entries.single { it.id=="empty" }.localRemaining)
    }
}
