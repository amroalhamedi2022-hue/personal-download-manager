package ir.amirab.downloader.continuity

import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.destination.IncompleteFileUtil
import ir.amirab.downloader.part.RangedParts
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Read only the committed intervals, never the preallocated holes in a .part.
 * Caller must hold the download manager's lifecycle lock after a successful
 * pause/flush, and prevent reset/resume/delete during this operation.
 */
internal object ContinuitySnapshot {
    fun capture(
        item: HttpDownloadItem,
        parts: RangedParts,
        downloadId: String,
        deviceId: String,
        generation: Long,
        expectedSha256: String? = null,
    ): ContinuityPassport {
        require(item.status == DownloadStatus.Paused || item.status == DownloadStatus.Error)
        val length = item.contentLength
        require(length > 0 && item.usesStagedFile != null)
        val tag = item.serverETag ?: error("No strong source validator")
        val identity = continuityResourceFingerprint(item.link)
        // Validate before expensive hashing.
        val manifest = ContinuityManifest(downloadId = downloadId, fileName = item.name,
            fileSize = length, generation = generation, receipts = emptyList(),
            expectedSha256 = expectedSha256)
        ContinuityPassport(manifest, identity, tag).validate()
        val output = File(item.folder, item.name)
        val staged = if (item.usesStagedFile == true)
            IncompleteFileUtil.addIncompleteIndicator(output, item.id) else output
        require(staged.isFile && staged.length() == length) { "Missing or invalid partial file" }
        val ordered = parts.list.sortedBy { it.from }
        require(ordered.isNotEmpty())
        var next = 0L
        val committed = mutableListOf<ContinuityRange>()
        for (part in ordered) {
            val end = requireNotNull(part.to)
            require(part.from == next && end >= part.from && end < length)
            require(part.current >= part.from && part.current <= end + 1)
            if (part.current > part.from) committed.add(ContinuityRange(part.from, part.current))
            next = end + 1
        }
        require(next == length) { "Invalid persisted partition map" }
        val receipts = mutableListOf<ContinuityReceipt>()
        val buffer = ByteArray(64 * 1024)
        RandomAccessFile(staged, "r").use { file ->
            for (range in committed) {
                var start = range.start
                while (start < range.endExclusive) {
                    require(receipts.size < ContinuityCoverage.MAX_RECEIPTS)
                    val stop = start + minOf(16L * 1024 * 1024, range.endExclusive - start)
                    val digest = MessageDigest.getInstance("SHA-256")
                    file.seek(start)
                    var remaining = stop - start
                    while (remaining > 0) {
                        val count = file.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        require(count > 0) { "Partial data disappeared during export" }
                        digest.update(buffer, 0, count)
                        remaining -= count
                    }
                    receipts.add(ContinuityReceipt(ContinuityRange(start, stop), digest.digest().continuityHex(), deviceId))
                    start = stop
                }
            }
        }
        require(staged.length() == length)
        return ContinuityPassport(manifest.copy(receipts = receipts), identity, tag).also { it.validate() }
    }
}
