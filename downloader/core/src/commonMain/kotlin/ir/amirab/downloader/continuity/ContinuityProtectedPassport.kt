package ir.amirab.downloader.continuity

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Optional encrypted .hget envelope. A random 256-bit key must be shared
 * separately; neither URL nor key is written into the ordinary task store.
 * The user explicitly opens a protected document before importing it. */
object ContinuityProtectedPassport {
    private val magic = byteArrayOf(72, 71, 69, 84, 69, 49) // HGETE1
    private val random = SecureRandom()
    const val MAX_BYTES = ContinuityDocumentCodec.MAX_BYTES + 16 * 1024
    data class Sealed(val bytes: ByteArray, val code: String)
    data class Opened(val document: ContinuityPassportDocument, val url: String)

    fun isProtected(bytes: ByteArray): Boolean =
        bytes.size >= magic.size && bytes.copyOfRange(0, magic.size).contentEquals(magic)

    fun seal(document: ContinuityPassportDocument, url: String): Sealed {
        document.validate()
        require(document.passport.acceptsLocation(url)) { "Source URL does not match the task" }
        val link = url.encodeToByteArray()
        require(link.size in 1..8192)
        val metadata = ContinuityDocumentCodec.encode(document)
        val plain = ByteBuffer.allocate(4 + link.size + metadata.size)
            .putInt(link.size).put(link).put(metadata).array()
        val key = ByteArray(32).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        try {
            val encrypted = cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plain)
            val bytes = magic + nonce + encrypted
            require(bytes.size <= MAX_BYTES)
            return Sealed(bytes, Base64.getUrlEncoder().withoutPadding().encodeToString(key))
        } finally { key.fill(0); plain.fill(0); link.fill(0) }
    }

    fun open(bytes: ByteArray, code: String): Opened {
        require(bytes.size in (magic.size + 12 + 16 + 5)..MAX_BYTES && isProtected(bytes))
        require(code.trim().length == 43)
        val key = Base64.getUrlDecoder().decode(code.trim())
        require(key.size == 32)
        val nonce = bytes.copyOfRange(magic.size, magic.size + 12)
        val plain = try {
            cipher(Cipher.DECRYPT_MODE, key, nonce).doFinal(bytes, magic.size + 12, bytes.size - magic.size - 12)
        } finally { key.fill(0) }
        try {
            val buf = ByteBuffer.wrap(plain)
            val count = buf.int
            require(count in 1..8192 && count < buf.remaining())
            val link = ByteArray(count).also(buf::get).decodeToString(throwOnInvalidSequence = true)
            val metadata = ByteArray(buf.remaining()).also(buf::get)
            val doc = ContinuityDocumentCodec.decode(metadata)
            require(doc.passport.acceptsLocation(link))
            return Opened(doc, link)
        } finally { plain.fill(0) }
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(magic)
        }
}
