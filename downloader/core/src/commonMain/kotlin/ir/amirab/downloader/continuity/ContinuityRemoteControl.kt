package ir.amirab.downloader.continuity

/** Stable command identifiers; no arbitrary commands or URL execution. */
enum class ContinuityRemoteCommand(internal val wire: Int) {
    STATUS(0), PAUSE(1), RESUME(2);
    companion object {
        internal fun fromWire(wire: Int): ContinuityRemoteCommand =
            entries.singleOrNull { it.wire == wire } ?: error("Unknown remote command")
    }
}

/** Last authenticated status, not a promise of active downloading.
 * RESUME clears the local gate; actual network activity requires a locally
 * authorized worker and valid source URL. */
data class ContinuityRemoteStatus(
    val deviceId: String,
    val downloadedBytes: Long,
    val fileSize: Long,
    val paused: Boolean,
    val frozen: Boolean,
    val hasRemainingAssignment: Boolean,
) {
    init {
        require(deviceId.isNotBlank() && deviceId.length <= 128)
        require(fileSize > 0 && downloadedBytes in 0..fileSize)
    }
}
