package ir.amirab.downloader.continuity

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.UUID

/** A new shared task is allowed only when the actual origin demonstrates a
 * stable strong validator, known length, and a real byte-range response. */
object ContinuitySourceProbe {
    /** Validate a refreshed signed URL before replacing the saved request context.
     * Request exactly one byte; never change the task or its saved parts. */
    fun verifyReplacement(client: OkHttpClient, passport: ContinuityPassport, source: ContinuitySourceContext) {
        passport.validate()
        if (!passport.acceptsLocation(source.url))
            throw ContinuityFetchException("New link points to a different resource. Existing parts kept.")
        source.validate(passport)
        val builder = Request.Builder().url(source.url)
        source.applyTo(builder, source.url)
        val request = builder.header("Range", "bytes=0-0")
            .header("If-Range", passport.strongETag)
            .header("Accept-Encoding", "identity").build()
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request).execute().use { response ->
                if (response.code != 206) throw ContinuityFetchException(when (response.code) {
                    404 -> "New link returned HTTP 404. Get a fresh direct download link."
                    401, 403, 410 -> "New link needs a fresh session or authorization."
                    in 300..399 -> "New link redirects. Use the final direct download URL."
                    200 -> "New link does not support resume or the file changed."
                    else -> "New link returned HTTP ${response.code}."
                })
                if (response.headers.values("Content-Range") != listOf("bytes 0-0/${passport.manifest.fileSize}") ||
                    response.headers.values("ETag") != listOf(passport.strongETag) ||
                    response.headers.values("Content-Encoding").any { !it.equals("identity", true) })
                    throw ContinuityFetchException("New link has a different file identity or size. Existing parts kept.")
                val body = response.body ?: throw ContinuityFetchException("New link returned no data.")
                if (body.contentLength() >= 0 && body.contentLength() != 1L)
                    throw ContinuityFetchException("New link returned an invalid byte range.")
                body.byteStream().use { input ->
                    if (input.read() == -1 || input.read() != -1)
                        throw ContinuityFetchException("New link returned an invalid byte range.")
                }
            }
    }

    /** One metadata byte plus up to 32 KiB sampled from retained local data.
     * Keep the original passport and receipts unchanged. */
    fun prepareReplacement(client: OkHttpClient, passport: ContinuityPassport,
                           source: ContinuitySourceContext, skipComparison: Boolean = false,
                           samples: () -> List<Pair<LongRange, ByteArray>>): ContinuitySourceContext {
        passport.validate()
        continuityResourceFingerprint(source.url)
        val scope = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        fun read(range: LongRange, expectedTag: String?, checkTag: Boolean): Pair<String?,ByteArray> {
            val builder = Request.Builder().url(source.url)
            source.applyTo(builder, source.url)
            builder.header("Range", "bytes=${range.first}-${range.last}").header("Accept-Encoding","identity")
            if (checkTag && ir.amirab.downloader.downloaditem.http.isStrongHttpETag(expectedTag))
                builder.header("If-Range", requireNotNull(expectedTag))
            return scope.newCall(builder.build()).execute().use { response ->
                if (response.code != 206) throw ContinuityFetchException("New link returned HTTP ${response.code}. A direct range-capable source is required.")
                val tags = response.headers.values("ETag")
                val tag = tags.singleOrNull()
                if (tags.size > 1 || (tag?.length ?: 0) > 1024 ||
                    response.headers.values("Content-Range") != listOf("bytes ${range.first}-${range.last}/${passport.manifest.fileSize}") ||
                    response.headers.values("Content-Encoding").any { !it.equals("identity", true) } ||
                    (checkTag && tag != expectedTag))
                    throw ContinuityFetchException("New source returned a different size, range or validator.")
                val bytes = ByteArray((range.last - range.first + 1).toInt())
                val body = response.body ?: throw ContinuityFetchException("Missing response data.")
                if (body.contentLength() >= 0 && body.contentLength() != bytes.size.toLong())
                    throw ContinuityFetchException("Incorrect response length.")
                java.io.DataInputStream(body.byteStream()).use { input ->
                    input.readFully(bytes)
                    if (input.read() != -1) throw ContinuityFetchException("Incorrect response length.")
                }
                tag to bytes
            }
        }
        val (tag, _) = read(0L..0L, null, false)
        if (passport.acceptsLocation(source.url) && tag == passport.strongETag)
            return source.copy(replacement = null).also { it.validate(passport) }
        val checks = if (skipComparison) emptyList() else samples()
        if (!skipComparison && checks.isEmpty())
            throw ContinuityFetchException("No saved bytes on this device to compare. Use Change anyway only if you trust the new link.")
        require(checks.size <= 8 && checks.sumOf { it.second.size } <= 32768)
        for ((range, local) in checks) {
            require(range.first >= 0 && range.last < passport.manifest.fileSize &&
                range.last - range.first + 1 == local.size.toLong())
            if (!read(range, tag, true).second.contentEquals(local))
                throw ContinuityFetchException("New source has different sample bytes. Saved parts kept.")
        }
        return source.copy(replacement = ContinuityReplacementBinding(source.url,
            passport.resourceFingerprint, passport.strongETag, passport.manifest.fileSize,
            tag, checks.sumOf { it.second.size }.toLong())).also { it.validate(passport) }
    }

    fun create(client: OkHttpClient, url: String, fileName: String,
               expectedSha256: String? = null): ContinuityPassport {
        val fingerprint = continuityResourceFingerprint(url)
        val request = Request.Builder().url(url).header("Range", "bytes=0-0")
            .header("Accept-Encoding", "identity").build()
        return client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request).execute().use { response ->
                if (response.code != 206 ||
                    response.headers.values("Content-Encoding").any { !it.equals("identity", true) })
                    throw IOException("Source does not support identity byte ranges")
                val raw = response.headers.values("Content-Range").singleOrNull()
                    ?: throw IOException("Missing or ambiguous Content-Range")
                val size = Regex("bytes 0-0/([1-9][0-9]{0,18})").matchEntire(raw)
                    ?.groupValues?.get(1)?.toLongOrNull() ?: throw IOException("Unknown length")
                val tag = response.headers.values("ETag").singleOrNull()
                    ?: throw IOException("Strong ETag required")
                val passport = ContinuityPassport(ContinuityManifest(downloadId = UUID.randomUUID().toString(),
                    fileName = fileName, fileSize = size, generation = 0, receipts = emptyList(),
                    expectedSha256 = expectedSha256), fingerprint, tag)
                passport.validate()
                val body = response.body ?: throw IOException("Missing probe body")
                if (body.contentLength() >= 0 && body.contentLength() != 1L) throw IOException("Unexpected probe length")
                body.byteStream().use { input ->
                    if (input.read() == -1 || input.read() != -1) throw IOException("Invalid probe payload")
                }
                passport
            }
    }
}
