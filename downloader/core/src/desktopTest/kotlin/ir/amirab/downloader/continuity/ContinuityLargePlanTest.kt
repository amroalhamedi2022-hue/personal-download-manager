package ir.amirab.downloader.continuity

import kotlin.test.*

class ContinuityLargePlanTest {
    @Test fun bulkValidationMatchesSingleReceiptChecksForFragmentedLargeFile() {
        // 4096 alternating committed/missing 16 MiB blocks (>64 GiB).
        // No real payload is allocated in this metadata-only stress fixture.
        val chunk = ContinuityJointPlan.CHUNK
        val count = 4096
        val size = count * 2L * chunk
        val baseline = (0 until count).map { i ->
            ContinuityReceipt(ContinuityRange(i*2L*chunk,(i*2L+1)*chunk),"a".repeat(64),"tablet")
        }
        val p = ContinuityPassport(ContinuityManifest(downloadId="large",fileName="large.bin",
            fileSize=size,generation=1,receipts=baseline),"b".repeat(64),"\"v1\"")
        val plan = ContinuityJointPlan.create(p,listOf(JointDevice("tablet"),JointDevice("phone")),JointMode.EQUAL)
        val added = plan.assignments.map { ContinuityReceipt(it.range,"c".repeat(64),it.deviceId) }
        assertTrue(plan.acceptsAll(baseline+added))
        for (r in added.take(10)+added.takeLast(10)) assertEquals(plan.accepts(r),plan.acceptsAll(listOf(r)))
        val r = added.first()
        assertFalse(plan.acceptsAll(listOf(r.copy(deviceId="other"))))
        assertFalse(plan.acceptsAll(listOf(r.copy(range=ContinuityRange(r.range.start+1,r.range.endExclusive)))))
        assertFalse(plan.acceptsAll(listOf(baseline.first().copy(sha256="d".repeat(64)))))
        val complete = p.copy(manifest=p.manifest.copy(generation=2,receipts=baseline+added))
        assertEquals(size,complete.validate().downloadedBytes)
        assertTrue(complete.validate().allBytesClaimed)
        ContinuityPassportDocument(complete,plan).validate()
    }
}
