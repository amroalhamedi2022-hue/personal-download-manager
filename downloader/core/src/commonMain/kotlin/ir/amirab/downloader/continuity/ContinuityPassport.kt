package ir.amirab.downloader.continuity

import ir.amirab.downloader.downloaditem.http.isStrongHttpETag
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.security.MessageDigest

/** Credentials and signed URLs are deliberately not serialized in the first
 * passport format. The recipient supplies a current URL on import.
 */
@Serializable
data class ContinuityPassport(
    val manifest: ContinuityManifest,
    val resourceFingerprint: String,
    val strongETag: String,
) {
    fun validate(): ContinuityCoverage {
        require(resourceFingerprint.length == 64 &&
            resourceFingerprint.all { it in '0'..'9' || it in 'a'..'f' })
        require(strongETag.length <= 1024 && isStrongHttpETag(strongETag))
        return manifest.coverage()
    }

    fun acceptsLocation(url: String): Boolean =
        resourceFingerprint == continuityResourceFingerprint(url)
}

object ContinuityPassportCodec {
    const val MAX_BYTES = 8 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = false }
    fun encode(passport: ContinuityPassport): ByteArray {
        passport.validate()
        val bytes = json.encodeToString(ContinuityPassport.serializer(), passport).encodeToByteArray()
        require(bytes.size <= MAX_BYTES)
        return bytes
    }

    fun decode(bytes: ByteArray): ContinuityPassport {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES)
        return json.decodeFromString(ContinuityPassport.serializer(),
            bytes.decodeToString(throwOnInvalidSequence = true)).also { it.validate() }
    }
}

/** Conservative resource scope: ignore only explicitly known signature fields;
 * preserve all other query selectors and their order. Never include a URL in
 * the exported document. This scope is not a cryptographic proof of origin.
 */
internal fun continuityResourceFingerprint(url: String): String {
    val uri = URI(url)
    require(uri.scheme == "https" || uri.scheme == "http")
    require(uri.host != null && uri.rawUserInfo == null)
    val selectors = uri.rawQuery.orEmpty().split('&').filter { entry ->
        if (entry.isEmpty()) return@filter false
        val key = entry.substringBefore('=').lowercase(java.util.Locale.ROOT)
        !(key.startsWith("x-amz-") || key.startsWith("x-goog-") ||
            key in setOf("token", "access_token", "signature", "sig", "expires",
                "expiry", "expiration", "policy", "key-pair-id", "googleaccessid"))
    }
    val scope = listOf(uri.scheme, uri.rawAuthority, uri.rawPath.orEmpty(),
        selectors.joinToString("&")).joinToString("\u0000")
    return MessageDigest.getInstance("SHA-256").digest(scope.encodeToByteArray()).continuityHex()
}

internal fun ByteArray.continuityHex(): String =
    joinToString("") { "%02x".format(it.toInt() and 255) }
