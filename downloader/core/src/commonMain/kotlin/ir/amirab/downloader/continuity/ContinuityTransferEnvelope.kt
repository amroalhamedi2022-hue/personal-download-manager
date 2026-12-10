package ir.amirab.downloader.continuity

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Authenticated source + task metadata. Paired devices decrypt without codes.
 * Unpaired file sharing uses a random key delivered separately. Legacy HGETE1
 * remains readable via its original codec. */
object ContinuityTransferEnvelope {
    private val magic = "HGETE2".encodeToByteArray()
    private val random = SecureRandom()
    const val MAX_BYTES = ContinuityDocumentCodec.MAX_BYTES + ContinuitySourceCodec.MAX_BYTES + 2048
    data class Sealed(val bytes: ByteArray, val code: String?)
    data class Route(val sender: String, val target: String)
    data class Opened(val document: ContinuityPassportDocument, val source: ContinuitySourceContext)
    fun isEnvelope(bytes: ByteArray) = bytes.size >= magic.size && bytes.copyOfRange(0,magic.size).contentEquals(magic)
    private fun header(route: Route): ByteArray = ByteArrayOutputStream().also { out ->
        DataOutputStream(out).use { it.write(magic); it.writeUTF(route.sender); it.writeUTF(route.target) }
    }.toByteArray()
    private fun parse(bytes: ByteArray): Pair<Route,Int> {
        require(isEnvelope(bytes) && bytes.size in 35..MAX_BYTES)
        val input = ByteArrayInputStream(bytes)
        val data = DataInputStream(input)
        val marker = ByteArray(magic.size).also(data::readFully)
        require(marker.contentEquals(magic))
        val route = Route(data.readUTF(),data.readUTF())
        require((route.sender.isEmpty() && route.target.isEmpty()) ||
            (route.sender.matches(Regex("[A-Za-z0-9_-]{1,128}")) &&
                route.target.matches(Regex("[A-Za-z0-9_-]{1,128}")) && route.sender != route.target))
        return route to (bytes.size-input.available())
    }
    fun route(bytes: ByteArray): Route = parse(bytes).first
    fun seal(document: ContinuityPassportDocument, source: ContinuitySourceContext,
             peer: ContinuityPeerCredential? = null): Sealed {
        document.validate(); source.validate(document.passport)
        val route = peer?.let { Route(it.localId,it.peerId) } ?: Route("","")
        val prefix = header(route)
        val nonce = ByteArray(12).also(random::nextBytes)
        val key = peer?.transferKey() ?: ByteArray(32).also(random::nextBytes)
        val context = ContinuitySourceCodec.encode(source)
        val metadata = ContinuityDocumentCodec.encode(document)
        val plain = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { it.writeInt(context.size); it.write(context); it.write(metadata) }
        }.toByteArray()
        try {
            val encrypted = cipher(Cipher.ENCRYPT_MODE,key,nonce,prefix).doFinal(plain)
            val bytes = prefix + nonce + encrypted
            require(bytes.size <= MAX_BYTES)
            return Sealed(bytes, if (peer == null) Base64.getUrlEncoder().withoutPadding().encodeToString(key) else null)
        } finally { key.fill(0); plain.fill(0); context.fill(0) }
    }
    fun open(bytes: ByteArray, peer: ContinuityPeerCredential? = null, code: String? = null): Opened {
        val (route,offset) = parse(bytes)
        require(bytes.size > offset+28)
        val key = if (route.sender.isEmpty()) {
            require(peer == null && code?.trim()?.length == 43)
            Base64.getUrlDecoder().decode(requireNotNull(code).trim())
        } else {
            require(peer != null && peer.localId == route.target && peer.peerId == route.sender)
            peer.transferKey()
        }
        require(key.size == 32)
        val plain = try {
            cipher(Cipher.DECRYPT_MODE,key,bytes.copyOfRange(offset,offset+12),bytes.copyOfRange(0,offset))
                .doFinal(bytes,offset+12,bytes.size-offset-12)
        } finally { key.fill(0) }
        try {
            val input = ByteArrayInputStream(plain)
            val data = DataInputStream(input)
            val size = data.readInt()
            require(size in 1..ContinuitySourceCodec.MAX_BYTES && size < input.available())
            val source = ContinuitySourceCodec.decode(ByteArray(size).also(data::readFully))
            val document = ContinuityDocumentCodec.decode(input.readBytes())
            source.validate(document.passport)
            return Opened(document,source)
        } finally { plain.fill(0) }
    }
    private fun cipher(mode: Int,key: ByteArray,nonce: ByteArray,aad: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce)); updateAAD(aad)
        }
}
