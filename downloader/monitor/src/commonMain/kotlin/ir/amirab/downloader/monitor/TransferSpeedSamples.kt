package ir.amirab.downloader.monitor

/** Calculate rates using elapsed monotonic time, not an assumed one-second interval. */
internal fun calculateTransferSpeeds(
    previous: Map<Long, Long>,
    current: Map<Long, Long>,
    elapsedNanos: Long,
): Map<Long, Long> = current.mapValues { (id, bytes) ->
    val before = previous[id] ?: return@mapValues 0L
    if (elapsedNanos <= 0L) return@mapValues 0L
    // A restarted transfer may legitimately reset its byte counter.
    val delta = if (bytes < before) bytes.coerceAtLeast(0) else bytes - before
    (delta.toDouble() * 1_000_000_000.0 / elapsedNanos).toLong().coerceAtLeast(0L)
}
