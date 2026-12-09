package ir.amirab.downloader.continuity

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.UUID

/** A new shared task is allowed only when the actual origin demonstrates a
 * stable strong validator, known length, and a real byte-range response. */
object ContinuitySourceProbe {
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
