package ir.amirab.downloader.continuity

enum class ContinuityQueueStatus { READY, PAUSED, WAITING_FOR_PEER, AWAITING_ASSEMBLY, SAVED_PREVIOUSLY }

data class ContinuityQueueEntry(
    val id: String,
    val name: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val status: ContinuityQueueStatus,
    val shared: Boolean,
    val localRemaining: Long,
    // Origin of recorded bytes, not a claim about current on-disk availability.
    val contributedHere: Long = 0L,
    val frozenHere: Boolean = false,
    val speed: Long = 0L,
)

data class ContinuityQueueSummary(val entries: List<ContinuityQueueEntry>, val unreadableTasks: Int) {
    val pendingAssembly: Int get() = entries.count { it.status == ContinuityQueueStatus.AWAITING_ASSEMBLY }
    val unfinished: Int get() = entries.count { it.status != ContinuityQueueStatus.SAVED_PREVIOUSLY }
    companion object {
        fun from(tasks: List<ContinuityTaskState>, deviceId: String, unreadable: Int = 0): ContinuityQueueSummary {
            require(unreadable >= 0)
            return ContinuityQueueSummary(tasks.map { state ->
                val m = state.passport.manifest
                val coverage = state.passport.validate()
                val plan = state.jointPlan
                val remaining = if (plan == null) m.fileSize - coverage.downloadedBytes else {
                    // Claims accepted under the plan are exact, non-overlapping
                    // chunks. Baseline claims cannot intersect assigned gaps.
                    val assigned = plan.assignments.filter { it.deviceId == deviceId }.sumOf { it.range.length }
                    val initial = plan.base.manifest.receipts.toHashSet()
                    val committed = coverage.receipts.filter { it.deviceId == deviceId && it !in initial }
                        .distinctBy { it.range }.sumOf { it.range.length }
                    (assigned - committed).coerceAtLeast(0L)
                }
                val frozen = state.freezes.any { it.deviceId == deviceId }
                val status = when {
                    state.lastAssembly != null -> ContinuityQueueStatus.SAVED_PREVIOUSLY
                    coverage.allBytesClaimed -> ContinuityQueueStatus.AWAITING_ASSEMBLY
                    frozen || remaining == 0L -> ContinuityQueueStatus.WAITING_FOR_PEER
                    state.localPaused -> ContinuityQueueStatus.PAUSED
                    else -> ContinuityQueueStatus.READY
                }
                ContinuityQueueEntry(m.downloadId,m.fileName,coverage.downloadedBytes,m.fileSize,
                    status,plan != null,remaining,coverage.contributedBy(deviceId),frozen,state.measuredBytesPerSecond)
            }.sortedWith(compareBy<ContinuityQueueEntry> { it.status.ordinal }.thenBy { it.name.lowercase() }), unreadable)
        }
    }
}
