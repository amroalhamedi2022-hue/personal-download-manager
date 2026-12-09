package ir.amirab.downloader.continuity

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Bounded, streaming final assembly primitive. The caller must authenticate the
 * receipt origin and validate representation identity before supplying streams.
 * No source data is removed. This is not yet a resumable transport.
 */
object ContinuityAssembler {
    data class Result(val sha256: String, val matchesExpectedHash: Boolean)

    fun assemble(
        manifest: ContinuityManifest,
        destination: File,
        openPart: (ContinuityReceipt) -> InputStream,
    ): Result {
        val coverage = manifest.coverage()
        require(coverage.allBytesClaimed) { "Missing file ranges" }
        val target = destination.absoluteFile.toPath()
        val parent = target.parent
        require(Files.isDirectory(parent)) { "Destination directory does not exist" }
        if (Files.exists(target)) throw IOException("Destination already exists")
        val staged = Files.createTempFile(parent, ".hyperget-continuity-", ".tmp")
        try {
            val totalDigest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            val receipts = coverage.receipts.distinctBy { it.range }
            Files.newOutputStream(staged).use { output ->
                for (receipt in receipts) {
                    val digest = MessageDigest.getInstance("SHA-256")
                    var remaining = receipt.range.length
                    openPart(receipt).use { input ->
                        while (remaining > 0) {
                            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (count <= 0) throw IOException("Truncated or stalled part")
                            digest.update(buffer, 0, count)
                            totalDigest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            remaining -= count
                        }
                        if (input.read() != -1) throw IOException("Part exceeds its declared length")
                    }
                    if (digest.digest().hex() != receipt.sha256) throw IOException("Part checksum mismatch")
                }
            }
            if (Files.size(staged) != manifest.fileSize) throw IOException("File length mismatch")
            val full = totalDigest.digest().hex()
            val expected = manifest.expectedSha256
            if (expected != null && full != expected) throw IOException("Final checksum mismatch")
            // No REPLACE_EXISTING and no ATOMIC_MOVE (which can ignore that rule).
            // This staging strategy avoids publishing before all checks pass.
            Files.move(staged, target)
            return Result(full, expected != null)
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
