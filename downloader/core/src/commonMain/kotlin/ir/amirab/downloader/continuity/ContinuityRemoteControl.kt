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

/** Stable representation binding, deliberately excludes mutable progress. */
internal fun ContinuityPassport.remoteIdentity(): ByteArray {
    validate()
    val encoded = java.io.ByteArrayOutputStream()
    java.io.DataOutputStream(encoded).use {
        it.writeUTF("HyperGet/remote-representation/v1")
        it.writeUTF(manifest.downloadId)
        it.writeUTF(manifest.fileName)
        it.writeLong(manifest.fileSize)
        it.writeUTF(resourceFingerprint)
        it.writeUTF(strongETag)
        it.writeBoolean(manifest.expectedSha256 != null)
        manifest.expectedSha256?.let(it::writeUTF)
    }
    return java.security.MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray())
}
