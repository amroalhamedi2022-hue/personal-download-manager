package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigInteger
import java.util.UUID

@Serializable
enum class JointMode { EQUAL, CUSTOM, WEIGHTED }

@Serializable
data class JointDevice(val id: String, val weight: Int = 1) {
    init { require(id.isNotBlank() && id.length <= 128 && weight in 1..1_000_000) }
}
@Serializable
data class JointAssignment(val deviceId: String, val range: ContinuityRange)

/** Immutable offline allocation. No lease expiry/reassignment: a disconnected
 * worker can continue safely. New allocations require a coordinated protocol. */
@Serializable
data class ContinuityJointPlan(
    val planId: String,
    val base: ContinuityPassport,
    val mode: JointMode,
    val devices: List<JointDevice>,
    val assignments: List<JointAssignment>,
    val previousPlanId: String? = null,
    val previousFreezes: List<JointFreeze> = emptyList(),
    val retiredPlanIds: List<String> = emptyList(),
    val handoffFrom: String? = null,
) {
    fun validate() {
        require(planId.isNotBlank() && planId.length <= 128)
        require(devices.size in (if (previousPlanId == null) 2 else 1)..32 && devices.map { it.id }.distinct().size == devices.size)
        val initial = base.validate()
        handoffFrom?.let { source ->
            require(devices.size == 2 && devices[1].id == source && devices.first().id != source)
            require(assignments.all { it.deviceId == devices.first().id }) { "Handoff assigns only the target" }
        }
        require(retiredPlanIds.size <= 128 && retiredPlanIds.distinct().size == retiredPlanIds.size &&
            retiredPlanIds.all { it.isNotBlank() && it.length <= 128 && it != planId && it != previousPlanId })
        if (previousPlanId == null) require(previousFreezes.isEmpty() && retiredPlanIds.isEmpty())
        else {
            require(previousPlanId.isNotBlank() && previousPlanId.length <= 128 && previousPlanId != planId)
            require(previousFreezes.size in 1..32 && previousFreezes.map { it.deviceId }.distinct().size == previousFreezes.size)
            require(previousFreezes.any { it.deviceId == (handoffFrom ?: devices.first().id) })
            require(previousFreezes.all { it.receiptDigest == JointFreeze.digest(it.deviceId, base) })
        }
        val ids = devices.map { it.id }.toSet()
        require(assignments.isNotEmpty() && assignments.size <= ContinuityCoverage.MAX_RECEIPTS)
        require(assignments.all { it.deviceId in ids })
        // Validate full, exact partition of missing bytes without iterating individual bytes.
        val sorted = assignments.sortedBy { it.range.start }
        var i = 0
        var chunks = initial.receipts.size.toLong()
        for (gap in initial.missing()) {
            var pos = gap.start
            while (pos < gap.endExclusive) {
                val r = sorted.getOrNull(i++)?.range ?: error("Unassigned missing bytes")
                require(r.start == pos && r.endExclusive <= gap.endExclusive) { "Invalid joint partition" }
                chunks += (r.length - 1) / CHUNK + 1
                require(chunks <= ContinuityCoverage.MAX_RECEIPTS)
                pos = r.endExclusive
            }
        }
        require(i == sorted.size)
    }

    fun accepts(receipt: ContinuityReceipt): Boolean {
        if (receipt in base.manifest.receipts) return true
        return assignments.any { a ->
            val r = receipt.range
            (a.deviceId == receipt.deviceId || (receipt.manualResume && devices.any { it.id == receipt.deviceId })) && r.start >= a.range.start &&
                r.endExclusive <= a.range.endExclusive &&
                (r.start - a.range.start) % CHUNK == 0L &&
                r.length == minOf(CHUNK, a.range.endExclusive - r.start)
        }
    }

    /** Bulk validation avoids scanning the entire base and assignment list
     * for every receipt. Call only on a plan that has passed validate().
     * Baseline membership is O(1) on average, new intervals O(log n). */
    internal fun acceptsAll(receipts: Iterable<ContinuityReceipt>): Boolean {
        val baseline = base.manifest.receipts.toHashSet()
        val ordered = assignments.sortedBy { it.range.start }
        return receipts.all { receipt ->
            if (receipt in baseline) true
            else {
                val range = receipt.range
                var lo = 0
                var hi = ordered.lastIndex
                var match = -1
                while (lo <= hi) {
                    val mid = lo + (hi - lo) / 2
                    if (ordered[mid].range.start <= range.start) {
                        match = mid; lo = mid + 1
                    } else hi = mid - 1
                }
                val a = ordered.getOrNull(match)
                a != null && (a.deviceId == receipt.deviceId || (receipt.manualResume && devices.any { it.id == receipt.deviceId })) &&
                    range.endExclusive <= a.range.endExclusive &&
                    (range.start - a.range.start) % CHUNK == 0L &&
                    range.length == minOf(CHUNK, a.range.endExclusive - range.start)
            }
        }
    }

    fun nextRange(deviceId: String, coverage: ContinuityCoverage, allMissing: Boolean = false): ContinuityRange? {
        require(deviceId in devices.map { it.id })
        val claimed = coverage.covered.toHashSet()
        for (a in assignments.filter { allMissing || it.deviceId == deviceId }) {
            var start = a.range.start
            while (start < a.range.endExclusive) {
                val range = ContinuityRange(start, start + minOf(CHUNK, a.range.endExclusive - start))
                if (range !in claimed) return range
                start = range.endExclusive
            }
        }
        return null
    }

    companion object {
        const val CHUNK = 16L * 1024 * 1024

        /** Source stays a passive participant so its original bytes remain
         * addressable. Target is the sole worker and new coordinator. */
        fun handoff(base: ContinuityPassport, source: String, target: String,
                    previous: ContinuityJointPlan? = null,
                    previousFreezes: List<JointFreeze> = emptyList()): ContinuityJointPlan {
            require(source != target)
            val coverage = base.validate()
            require(!coverage.allBytesClaimed)
            if (previous == null) require(previousFreezes.isEmpty())
            else {
                previous.validate()
                require(previous.devices.first().id == source)
                require(previousFreezes.map { it.deviceId }.toSet() == previous.devices.map { it.id }.toSet())
                require(previous.acceptsAll(base.manifest.receipts))
                require(base.manifest.receipts.toSet().containsAll(previous.base.manifest.receipts))
            }
            return ContinuityJointPlan(UUID.randomUUID().toString(), base, JointMode.EQUAL,
                listOf(JointDevice(target), JointDevice(source)),
                coverage.missing().map { JointAssignment(target, it) },
                previousPlanId = previous?.planId, previousFreezes = previousFreezes,
                retiredPlanIds = previous?.let { it.retiredPlanIds + listOfNotNull(it.previousPlanId) }.orEmpty(),
                handoffFrom = source).also { it.validate() }
        }

        fun create(base: ContinuityPassport, devices: List<JointDevice>, mode: JointMode,
                   previous: ContinuityJointPlan? = null,
                   previousFreezes: List<JointFreeze> = emptyList()): ContinuityJointPlan {
            val coverage = base.validate()
            require(devices.size in (if (previous == null) 2 else 1)..32 && devices.map { it.id }.distinct().size == devices.size)
            if (previous == null) require(previousFreezes.isEmpty())
            else {
                previous.validate()
                require(previous.devices.first().id == devices.first().id)
                require(previousFreezes.map { it.deviceId }.toSet() == previous.devices.map { it.id }.toSet())
                require(previous.acceptsAll(base.manifest.receipts))
            }
            val missing = coverage.fileSize - coverage.downloadedBytes
            require(missing > 0)
            val weights = devices.map { if (mode == JointMode.EQUAL) 1 else it.weight }
            val sum = BigInteger.valueOf(weights.sum().toLong())
            val total = BigInteger.valueOf(missing)
            var cumulative = 0L
            var prior = 0L
            val gaps = coverage.missing()
            var gapIndex = 0
            var cursor = gaps.first().start
            val assignments = mutableListOf<JointAssignment>()
            for ((index, device) in devices.withIndex()) {
                cumulative += weights[index]
                val endShare = total.multiply(BigInteger.valueOf(cumulative)).divide(sum).longValueExact()
                var left = endShare - prior
                prior = endShare
                while (left > 0L) {
                    val gap = gaps[gapIndex]
                    val n = minOf(left, gap.endExclusive - cursor)
                    assignments.add(JointAssignment(device.id, ContinuityRange(cursor, cursor + n)))
                    cursor += n
                    left -= n
                    if (cursor == gap.endExclusive) {
                        gapIndex++
                        if (gapIndex < gaps.size) cursor = gaps[gapIndex].start
                    }
                }
            }
            return ContinuityJointPlan(UUID.randomUUID().toString(), base, mode, devices, assignments,
                previousPlanId = previous?.planId, previousFreezes = previousFreezes,
                retiredPlanIds = previous?.let { it.retiredPlanIds + listOfNotNull(it.previousPlanId) }.orEmpty())
                .also { it.validate() }
        }
    }
}

object ContinuityJointCodec {
    private val json = Json { ignoreUnknownKeys = false }
    const val MAX_BYTES = ContinuityPassportCodec.MAX_BYTES
    fun encode(plan: ContinuityJointPlan): ByteArray {
        plan.validate()
        return json.encodeToString(ContinuityJointPlan.serializer(), plan).encodeToByteArray()
            .also { require(it.size <= MAX_BYTES) }
    }
    fun decode(bytes: ByteArray): ContinuityJointPlan {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES)
        return json.decodeFromString(ContinuityJointPlan.serializer(),
            bytes.decodeToString(throwOnInvalidSequence = true)).also { it.validate() }
    }
}
