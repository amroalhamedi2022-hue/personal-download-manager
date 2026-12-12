package ir.amirab.downloader.continuity

import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import okhttp3.Credentials
import okhttp3.Request

/** Transfer only the request context of this specific download. Never include
 * the browser cookie jar, device paths or unrelated account credentials. */
@Serializable
data class ContinuitySourceContext(
    val url: String,
    val downloadPage: String? = null,
    val headers: Map<String,String> = emptyMap(),
    val userAgent: String? = null,
    val username: String? = null,
    val password: String? = null,
    val preferredConnectionCount: Int? = null,
    val speedLimit: Long = 0,
    val maxRetryCount: Int? = null,
    val dateAdded: Long = 0,
    val fileChecksum: String? = null,
    val replacement: ContinuityReplacementBinding? = null,
) {
    fun validate(passport: ContinuityPassport) {
        require(replacement?.matches(passport, url) == true || (replacement == null && passport.acceptsLocation(url))) { "Source URL does not match the original file" }
        require(url.length <= 8192 && (downloadPage?.length ?: 0) <= 8192)
        require(headers.size <= 64 && headers.all { (k,v) ->
            k.matches(Regex("[A-Za-z0-9!#$%&'*+.^_\u0060|~-]{1,128}")) &&
                v.length <= 8192 && v.none { it == '\r' || it == '\n' || it == '\u0000' }
        })
        require((userAgent?.length ?: 0) <= 4096 && userAgent.orEmpty().none { it == '\r' || it == '\n' })
        require((username?.length ?: 0) <= 4096 && (password?.length ?: 0) <= 4096)
        require(speedLimit >= 0 && (preferredConnectionCount == null || preferredConnectionCount > 0))
        require(maxRetryCount == null || maxRetryCount >= 0)
    }

    /** Never replay private cookies or authentication across a changed origin. */
    fun withReplacementUrl(newUrl: String): ContinuitySourceContext {
        val old = URI(url)
        val next = URI(newUrl)
        fun port(u: URI) = if (u.port != -1) u.port else if (u.scheme == "https") 443 else 80
        val sameOrigin = old.scheme == next.scheme && old.host.equals(next.host, true) && port(old) == port(next)
        return if (sameOrigin) copy(url = newUrl, replacement = null)
        else copy(url = newUrl, replacement = null, username = null, password = null,
            headers = headers.filterKeys { it.lowercase(java.util.Locale.ROOT) !in setOf("cookie","authorization","referer","origin","proxy-authorization") })
    }

    internal fun applyTo(builder: Request.Builder, requestUrl: String) {
        val source = URI(url)
        val target = URI(requestUrl)
        fun port(u: URI) = if (u.port != -1) u.port else if (u.scheme == "https") 443 else 80
        require(source.scheme == target.scheme && source.host.equals(target.host, true) &&
            port(source) == port(target)) { "Request origin changed; credentials were not sent" }
        val blocked = setOf("host","range","if-range","accept-encoding","content-length",
            "connection","proxy-authorization","transfer-encoding","upgrade","te","trailer",
            "if-match","if-none-match","if-modified-since","if-unmodified-since")
        for ((name,value) in headers) {
            if (name.lowercase(java.util.Locale.ROOT) !in blocked) builder.header(name,value)
        }
        userAgent?.takeIf { it.isNotBlank() }?.let { builder.header("User-Agent",it) }
        if (headers.keys.none { it.equals("Authorization",true) } && username != null)
            builder.header("Authorization",Credentials.basic(username,password.orEmpty()))
    }

    override fun toString(): String = "ContinuitySourceContext(redacted)"

    companion object {
        fun from(item: HttpDownloadItem) = ContinuitySourceContext(item.link, item.downloadPage,
            item.headers.orEmpty(), item.userAgent, item.username, item.password,
            item.preferredConnectionCount, item.speedLimit, item.maxRetryCount, item.dateAdded, item.fileChecksum)
    }
}

/** Bound to this exact URL and the original immutable passport identity.
 * Does not change the passport or the joint plan. */
@Serializable
data class ContinuityReplacementBinding(
    val url: String,
    val originalFingerprint: String,
    val originalETag: String,
    val size: Long,
    val responseETag: String? = null,
    val comparedBytes: Long = 0L,
) {
    fun matches(passport: ContinuityPassport, sourceUrl: String) =
        url == sourceUrl && originalFingerprint == passport.resourceFingerprint &&
            originalETag == passport.strongETag && size == passport.manifest.fileSize &&
            comparedBytes in 0..32768 && (responseETag?.length ?: 0) <= 1024 &&
            runCatching { continuityResourceFingerprint(url) }.isSuccess
}

object ContinuitySourceCodec {
    const val MAX_BYTES = 256 * 1024
    private val json = Json { ignoreUnknownKeys = false }
    fun encode(source: ContinuitySourceContext): ByteArray =
        json.encodeToString(ContinuitySourceContext.serializer(),source).encodeToByteArray()
            .also { require(it.size in 1..MAX_BYTES) }
    fun decode(bytes: ByteArray): ContinuitySourceContext {
        require(bytes.size in 1..MAX_BYTES)
        return json.decodeFromString(ContinuitySourceContext.serializer(),bytes.decodeToString(throwOnInvalidSequence=true))
    }
}
