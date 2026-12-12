package ir.amirab.downloader.continuity

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Fetch exactly one missing interval into a private chunk file. A caller must
 * authenticate the passport, select the local destination, manage task ownership
 * and persist the resulting receipt before counting progress. Redirects are
 * deliberately rejected until their representation scope can be established.
 */
class ContinuityRangeFetcher(client: OkHttpClient, private val source: ContinuitySourceContext? = null) {
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    fun fetch(
        passport: ContinuityPassport,
        currentUrl: String,
        range: ContinuityRange,
        deviceId: String,
        destination: File,
    ): ContinuityReceipt = fetchChecked(passport, currentUrl, range, deviceId, destination, null)

    /** Repair a known claimed interval; the new bytes must match its recorded
     * digest, not just the server validator. Preserve original provenance. */
    internal fun repair(passport: ContinuityPassport, currentUrl: String,
                        receipt: ContinuityReceipt, destination: File): ContinuityReceipt {
        require(receipt in passport.manifest.receipts)
        return fetchChecked(passport, currentUrl, receipt.range, receipt.deviceId, destination, receipt.sha256).copy(manualResume = receipt.manualResume)
    }

    private fun fetchChecked(passport: ContinuityPassport, currentUrl: String,
                             range: ContinuityRange, deviceId: String, destination: File,
                             expectedDigest: String?): ContinuityReceipt {
        val coverage = passport.validate()
        require(source?.url == currentUrl && source?.replacement?.matches(passport,currentUrl) == true || passport.acceptsLocation(currentUrl)) { "Unverified replacement URL" }
        val replacement = source?.replacement
        val expectedTag = if (replacement != null) replacement.responseETag else passport.strongETag
        require(deviceId.isNotBlank() && deviceId.length <= 128)
        require(range.length <= 16L * 1024 * 1024)
        if (expectedDigest == null) {
            require(coverage.missing().any {
                range.start >= it.start && range.endExclusive <= it.endExclusive
            }) { "Requested bytes are already claimed or out of bounds" }
        } else {
            require(coverage.receipts.any { it.range == range && it.sha256 == expectedDigest })
        }
        val target = destination.absoluteFile.toPath()
        val parent = target.parent
        require(Files.isDirectory(parent))
        if (Files.exists(target)) throw IOException("Chunk destination exists")
        val last = range.endExclusive - 1
        val requestBuilder = Request.Builder().url(currentUrl)
        source?.let { it.validate(passport); it.applyTo(requestBuilder,currentUrl) }
        if (ir.amirab.downloader.downloaditem.http.isStrongHttpETag(expectedTag))
            requestBuilder.header("If-Range", requireNotNull(expectedTag))
        val request = requestBuilder
            .header("Range", "bytes=${range.start}-$last")
            .header("Accept-Encoding", "identity").build()
        val temp = Files.createTempFile(parent, ".hg-chunk-", ".tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            client.newCall(request).execute().use { response ->
                if (response.code != 206) throw ContinuityFetchException(when (response.code) {
                    401,403,410 -> "Source access expired or was denied. Update the link or source session."
                    in 300..399 -> "Source redirected. Use the final verified download URL."
                    416 -> "Server rejected the requested file range."
                    429 -> "Server is limiting requests. Try again later."
                    200 -> "Server did not accept partial download or the file changed."
                    else -> "Source returned HTTP ${response.code}."
                })
                if (response.headers.values("Content-Range") != listOf("bytes ${range.start}-$last/${passport.manifest.fileSize}") ||
                    response.headers.values("ETag") != listOfNotNull(expectedTag) ||
                    response.header("Content-Encoding")?.equals("identity", ignoreCase = true) == false
                ) throw ContinuityFetchException("File identity or range changed. Existing parts are safe.")
                val body = response.body ?: throw IOException("Missing response body")
                if (body.contentLength() >= 0 && body.contentLength() != range.length)
                    throw IOException("Unexpected response length")
                val buffer = ByteArray(64 * 1024)
                java.io.FileOutputStream(temp.toFile()).use { output ->
                    body.byteStream().use { input ->
                        var remaining = range.length
                        while (remaining > 0) {
                            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                            if (count <= 0) throw IOException("Truncated range")
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            remaining -= count
                        }
                        if (input.read() != -1) throw IOException("Unexpected extra bytes")
                    }
                    output.fd.sync()
                }
            }
            val receipt = ContinuityReceipt(range, digest.digest().continuityHex(), deviceId)
            if (expectedDigest != null && expectedDigest != receipt.sha256)
                throw IOException("Repair bytes do not match the original part")
            Files.move(temp, target)
            return receipt
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

/** Only fixed, user-safe explanations; never includes request URLs or headers. */
class ContinuityFetchException(message: String): IOException(message)
