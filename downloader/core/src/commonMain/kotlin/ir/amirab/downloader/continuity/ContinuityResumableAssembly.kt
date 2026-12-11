package ir.amirab.downloader.continuity

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * App-private sequential assembly checkpoint. The bytes themselves are the
 * journal: on restart every complete prefix range is rehashed against its
 * receipt, and a torn or corrupt suffix is truncated. No new public format,
 * no deletion of source parts, no published output until all checks pass.
 */
class ContinuityAssemblyPausedException : IOException("Assembly paused; verified checkpoint retained")

internal object ContinuityResumableAssembly {
    fun prepare(
        manifest: ContinuityManifest,
        stage: File,
        openPart: (ContinuityReceipt) -> InputStream,
        checkpoint: (Long) -> Unit = {},
        shouldStop: () -> Boolean = { false },
    ): ContinuityAssembler.Result {
        fun checkStop() { if (shouldStop()) throw ContinuityAssemblyPausedException() }
        checkStop()
        val coverage = manifest.coverage()
        require(coverage.allBytesClaimed) { "Missing downloaded ranges" }
        val parts = coverage.receipts.distinctBy { it.range }
        require(stage.parentFile.isDirectory)
        val buffer = ByteArray(64 * 1024)
        RandomAccessFile(stage, "rw").use { output ->
            var validEnd = 0L
            var firstMissing = 0
            // A resumed checkpoint is verified once; fresh bytes are hashed as written.
            val full = MessageDigest.getInstance("SHA-256")
            // A length alone never proves that a range was committed.
            for (receipt in parts) {
                val r = receipt.range
                if (output.length() < r.endExclusive) break
                output.seek(r.start)
                val hash = MessageDigest.getInstance("SHA-256")
                var left = r.length
                while (left > 0) {
                    checkStop()
                    val n = output.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n <= 0) throw IOException("Unable to read assembly checkpoint")
                    hash.update(buffer, 0, n)
                    full.update(buffer, 0, n)
                    left -= n
                }
                if (hash.digest().continuityHex() != receipt.sha256) {
                    // Discard the bad suffix from the full digest as well.
                    full.reset()
                    output.seek(0L)
                    var prefix = validEnd
                    while (prefix > 0) {
                        checkStop()
                        val n = output.read(buffer, 0, minOf(prefix, buffer.size.toLong()).toInt())
                        if (n <= 0) throw IOException("Unable to read valid prefix")
                        full.update(buffer, 0, n)
                        prefix -= n
                    }
                    break
                }
                validEnd = r.endExclusive
                firstMissing++
                checkpoint(validEnd)
            }
            checkStop()
            if (output.length() != validEnd) {
                output.setLength(validEnd)
                output.fd.sync()
            }
            if (manifest.fileSize - validEnd > stage.parentFile.usableSpace)
                throw IOException("Insufficient space to finish assembly")
            output.seek(validEnd)
            for (index in firstMissing until parts.size) {
                val receipt = parts[index]
                val r = receipt.range
                check(r.start == validEnd)
                val hash = MessageDigest.getInstance("SHA-256")
                try {
                    openPart(receipt).use { input ->
                        var remaining = r.length
                        while (remaining > 0) {
                            checkStop()
                            val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                            if (n <= 0) throw IOException("Incomplete assembly part")
                            output.write(buffer, 0, n)
                            hash.update(buffer, 0, n)
                            full.update(buffer, 0, n)
                            remaining -= n
                        }
                        if (input.read() != -1) throw IOException("Unexpected assembly part length")
                    }
                    checkStop()
                    if (hash.digest().continuityHex() != receipt.sha256)
                        throw IOException("Assembly part checksum mismatch")
                    output.fd.sync()
                } catch (e: Exception) {
                    output.setLength(validEnd)
                    output.fd.sync()
                    throw e
                }
                validEnd = r.endExclusive
                checkpoint(validEnd)
            }
            check(validEnd == manifest.fileSize && output.length() == manifest.fileSize)
            checkStop()
            val sha = full.digest().continuityHex()
            if (manifest.expectedSha256 != null && sha != manifest.expectedSha256)
                throw IOException("Original file checksum mismatch")
            return ContinuityAssembler.Result(sha, manifest.expectedSha256 != null)
        }
    }
}
