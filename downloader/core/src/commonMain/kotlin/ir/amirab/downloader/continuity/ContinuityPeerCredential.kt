package ir.amirab.downloader.continuity

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Pair-specific symmetric credential provisioned out of band. Do not log,
 * broadcast or serialize into passports. A saved credential is not evidence
 * of a successful connection. Each LAN exchange authenticates it afresh. */
class ContinuityPeerCredential private constructor(
    val localId: String, val peerId: String, private val secret: ByteArray,
) {
    init {
        require(validId(localId) && validId(peerId) && localId != peerId)
        require(secret.size == 32)
    }

    /** Private provisioning/storage encoding; never a public endpoint. */
    fun privateCode(): String =
        "HGP1:$localId:$peerId:" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret)

    internal fun sessionKey(taskId: String, localIsServer: Boolean, progressOnly: Boolean,
                            remoteControl: Boolean = false, liveSync: Boolean = false): ByteArray {
        require(!remoteControl || !liveSync)
        require(taskId.isNotBlank() && taskId.length <= 128)
        val server = if (localIsServer) localId else peerId
        val client = if (localIsServer) peerId else localId
        val input = ByteArrayOutputStream()
        DataOutputStream(input).use {
            it.writeUTF("HyperGet/trusted-peer/v1")
            it.writeUTF(server); it.writeUTF(client); it.writeUTF(taskId)
            it.writeBoolean(progressOnly)
            if (remoteControl) it.writeUTF("remote-control-v1")
            if (liveSync) it.writeUTF("live-sync-v1")
        }
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(secret, "HmacSHA256"))
            doFinal(input.toByteArray())
        }
    }

    internal fun transferKey(): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret, "HmacSHA256"))
        doFinal("HyperGet/transfer-envelope/v2".encodeToByteArray())
    }

    override fun toString(): String = "ContinuityPeerCredential(redacted)"

    companion object {
        private fun validId(id: String) = id.matches(Regex("[A-Za-z0-9_-]{1,128}"))
        internal fun fromPairing(localId: String, peerId: String, secret: ByteArray): ContinuityPeerCredential =
            ContinuityPeerCredential(localId,peerId,secret.copyOf())

        fun create(localId: String, peerId: String): ContinuityPeerCredential =
            ContinuityPeerCredential(localId, peerId, ByteArray(32).also(SecureRandom()::nextBytes))

        fun accept(localId: String, code: String): ContinuityPeerCredential {
            val (sender, target, secret) = parse(code)
            require(target == localId) { "Pairing code targets another device" }
            return ContinuityPeerCredential(localId, sender, secret)
        }

        fun restore(localId: String, privateCode: String): ContinuityPeerCredential {
            val (sender, target, secret) = parse(privateCode)
            require(sender == localId)
            return ContinuityPeerCredential(sender, target, secret)
        }

        private fun parse(code: String): Triple<String, String, ByteArray> {
            require(code.length <= 320)
            val fields = code.trim().split(':')
            require(fields.size == 4 && fields[0] == "HGP1" && fields[3].length == 43)
            require(validId(fields[1]) && validId(fields[2]))
            return Triple(fields[1], fields[2], Base64.getUrlDecoder().decode(fields[3]))
        }
    }
}
