package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable

/**
 * Half-open byte interval [start, endExclusive). Long offsets intentionally
 * support large files without inclusive-end overflow.
 */
@Serializable
data class ContinuityRange(val start: Long, val endExclusive: Long) {
    init {
        require(start >= 0 && endExclusive > start) { "Invalid byte interval" }
    }
    val length: Long get() = endExclusive - start
}

/** Only durable, hashed data may become a receipt. A receipt is a claim, not
 * proof that an offline device still possesses the bytes. Recheck on transfer.
 */
@Serializable
data class ContinuityReceipt(
    val range: ContinuityRange,
    val sha256: String,
    val deviceId: String,
    val manualResume: Boolean = false,
) {
    init {
        require(sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Expected lowercase SHA-256"
        }
        require(deviceId.isNotBlank() && deviceId.length <= 128)
    }
}

/** A validated snapshot of known coverage. Exact duplicate receipts from
 * different devices are counted once; conflicting and partly overlapping
 * receipts are rejected until explicitly reconciled by the storage layer.
 * No network, file I/O, or mutable global state.
 */
class ContinuityCoverage private constructor(
    val fileSize: Long,
    private val claims: List<ContinuityReceipt>,
    private val intervals: List<ContinuityRange>,
) {
    val receipts: List<ContinuityReceipt> get() = claims.toList()
    val covered: List<ContinuityRange> get() = intervals.toList()
    val downloadedBytes: Long = intervals.sumOf { it.length }
    val allBytesClaimed: Boolean get() = downloadedBytes == fileSize

    fun missing(): List<ContinuityRange> {
        val result = mutableListOf<ContinuityRange>()
        var cursor = 0L
        for (range in intervals) {
            if (cursor < range.start) result.add(ContinuityRange(cursor, range.start))
            cursor = range.endExclusive
        }
        if (cursor < fileSize) result.add(ContinuityRange(cursor, fileSize))
        return result
    }

    /** A peer availability view, not verification of its current disk. */
    fun availableBytes(deviceIds: Set<String>): Long =
        bytesContributed { it in deviceIds }

    // Claims are sorted by range. Prefer the local contributor on ties and
    // never count multiple receipts for the same interval twice.
    fun contributedBy(deviceId: String): Long = bytesContributed { it == deviceId }

    private inline fun bytesContributed(accept: (String) -> Boolean): Long {
        var last: ContinuityRange? = null
        var total = 0L
        for (claim in claims) {
            if (claim.range != last && accept(claim.deviceId)) {
                total += claim.range.length
                last = claim.range
            }
        }
        return total
    }

    companion object {
        const val MAX_RECEIPTS = 65_536

        fun from(fileSize: Long, receipts: List<ContinuityReceipt>): ContinuityCoverage {
            require(fileSize > 0) { "Continuity requires a known positive length" }
            require(receipts.size <= MAX_RECEIPTS) { "Too many receipts" }
            val sorted = receipts.distinct().sortedWith(
                compareBy<ContinuityReceipt> { it.range.start }
                    .thenBy { it.range.endExclusive }.thenBy { it.deviceId },
            )
            val ranges = mutableListOf<ContinuityRange>()
            var previous: ContinuityReceipt? = null
            for (claim in sorted) {
                require(claim.range.endExclusive <= fileSize) { "Receipt exceeds file length" }
                val last = previous
                if (last != null && claim.range == last.range) {
                    require(claim.sha256 == last.sha256) { "Conflicting receipt digest" }
                    continue
                }
                require(last == null || claim.range.start >= last.range.endExclusive) {
                    "Overlapping receipt ranges require reconciliation"
                }
                ranges.add(claim.range)
                previous = claim
            }
            return ContinuityCoverage(fileSize, sorted.toList(), ranges.toList())
        }
    }
}

/** Portable metadata only. No payload, credentials, or filesystem paths.
 * URL exchange, authentication, schema limits and serialization belong to the
 * passport transport layer. Validate with coverage() before planning any I/O.
 */
@Serializable
data class ContinuityManifest(
    val version: Int = 1,
    val downloadId: String,
    val fileName: String,
    val fileSize: Long,
    val generation: Long,
    val receipts: List<ContinuityReceipt>,
    val expectedSha256: String? = null,
) {
    fun coverage(): ContinuityCoverage {
        require(version == 1) { "Unsupported continuity schema" }
        require(downloadId.isNotBlank() && downloadId.length <= 128)
        require(fileName.isNotBlank() && fileName.length <= 255 &&
            fileName != "." && fileName != ".." &&
            fileName.none { it == '/' || it == '\\' || it.code < 32 })
        require(generation >= 0)
        require(expectedSha256 == null ||
            (expectedSha256.length == 64 && expectedSha256.all { it in '0'..'9' || it in 'a'..'f' }))
        return ContinuityCoverage.from(fileSize, receipts)
    }
}
