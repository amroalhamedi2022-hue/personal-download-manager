package ir.amirab.downloader.downloaditem.http

/** At most eight 4 KiB samples, including the first and last retained bytes.
 * Work in logical downloaded-byte space, never read holes in a sparse partial. */
fun httpReplacementSamples(retained: List<LongRange>): List<LongRange> {
    val ranges = retained.filterNot { it.isEmpty() }.sortedBy { it.first }
    require(ranges.all { it.first >= 0 && it.last < Long.MAX_VALUE })
    require(ranges.zipWithNext().all { (a,b) -> a.last < b.first })
    if (ranges.isEmpty()) return emptyList()
    val total = ranges.sumOf { it.last - it.first + 1 }
    if (total <= 32768 && ranges.size <= 8) return ranges
    val result = mutableListOf<LongRange>()
    for (i in 0..7) {
        // Avoid overflow for large files.
        var offset = (total - 1) / 7 * i + ((total - 1) % 7) * i / 7
        for (range in ranges) {
            val length = range.last - range.first + 1
            if (offset >= length) { offset -= length; continue }
            val size = minOf(4096L, length)
            val start = range.first + (offset - size / 2).coerceIn(0L, length - size)
            result.add(start..(start + size - 1))
            break
        }
    }
    return result.distinct().sortedBy { it.first }
}
