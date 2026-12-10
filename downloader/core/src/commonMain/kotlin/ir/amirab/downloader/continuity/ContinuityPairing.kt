package ir.amirab.downloader.continuity

import java.io.*
import java.net.*
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Explicit foreground pairing. Both users compare the same six-digit value
 * before either device accepts trust. Discovery names are untrusted hints. */
object ContinuityPairing {
    data class Device(val id: String, val name: String) {
        init {
            require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
            require(name.length in 1..80 && name.none { it.isISOControl() })
        }
    }
    data class Result(val credential: ContinuityPeerCredential, val peer: Device)
    private data class Hello(val device: Device, val publicKey: ByteArray, val nonce: ByteArray)
    private val random = SecureRandom()
    private fun local(address: InetAddress) {
        require(address is Inet4Address && (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress))
    }
    private fun mac(key: ByteArray, label: String, transcript: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key,"HmacSHA256")); update(label.encodeToByteArray()); update(0.toByte()); doFinal(transcript)
        }
    private fun encode(hello: Hello): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use {
            it.writeUTF(hello.device.id); it.writeUTF(hello.device.name)
            it.writeInt(hello.publicKey.size); it.write(hello.publicKey); it.write(hello.nonce)
        }
    }.toByteArray()
    private fun decode(bytes: ByteArray): Hello = DataInputStream(ByteArrayInputStream(bytes)).use {
        val device = Device(it.readUTF(),it.readUTF())
        val len = it.readInt()
        require(len in 64..256)
        val key = ByteArray(len).also(it::readFully)
        val nonce = ByteArray(32).also(it::readFully)
        require(it.read() == -1)
        Hello(device,key,nonce)
    }
    private fun frame(input: DataInputStream): ByteArray {
        val length = input.readInt()
        require(length in 1..1024)
        return ByteArray(length).also(input::readFully)
    }
    private fun frame(output: DataOutputStream, value: ByteArray) {
        require(value.size in 1..1024)
        output.writeInt(value.size); output.write(value); output.flush()
    }
    private suspend fun exchange(socket: Socket, device: Device, server: Boolean,
                                 confirm: suspend (Device,String) -> Boolean): Result {
        local(socket.inetAddress)
        socket.soTimeout = 90_000
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val hello = Hello(device,keys.public.encoded,ByteArray(32).also(random::nextBytes))
        val own = encode(hello)
        // Commit to the ephemeral public key and nonce before either side
        // reveals its hello; this prevents adaptive short-code grinding.
        fun commitment(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        frame(output,commitment(own))
        val remoteCommitment = frame(input)
        require(remoteCommitment.size == 32)
        frame(output,own)
        val remote = frame(input)
        require(MessageDigest.isEqual(remoteCommitment,commitment(remote))) { "Pairing commitment failed" }
        val peer = decode(remote)
        require(peer.device.id != device.id)
        val transcript = MessageDigest.getInstance("SHA-256").run {
            update("HyperGet/pair/v1".encodeToByteArray())
            if (server) { update(own); update(remote) } else { update(remote); update(own) }
            digest()
        }
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer.publicKey))
        val secret = KeyAgreement.getInstance("ECDH").run {
            init(keys.private); doPhase(publicKey,true); generateSecret()
        }
        val key = mac(secret,"pair-key",transcript)
        secret.fill(0)
        try {
            val sas = mac(key,"compare",transcript)
            val value = ((java.nio.ByteBuffer.wrap(sas).int.toLong() and 0xffffffffL) % 1_000_000).toString().padStart(6,'0')
            sas.fill(0)
            val approved = confirm(peer.device,value)
            if (!approved) throw IOException("Pairing cancelled")
            val ownProof = mac(key,if (server) "server-confirm" else "client-confirm",transcript)
            frame(output,ownProof)
            val received = frame(input)
            require(MessageDigest.isEqual(received,mac(key,if (server) "client-confirm" else "server-confirm",transcript))) {
                "Pairing confirmation failed"
            }
            return Result(ContinuityPeerCredential.fromPairing(device.id,peer.device.id,key),peer.device)
        } finally { key.fill(0) }
    }
    class Listener internal constructor(private val socket: ServerSocket): Closeable {
        val port: Int get() = socket.localPort
        @Volatile private var accepted: Socket? = null
        @Volatile private var closed = false
        suspend fun accept(device: Device, confirm: suspend (Device,String)->Boolean): Result {
            val client = socket.accept()
            accepted = client
            try {
                check(!closed)
                return client.use { exchange(it,device,true,confirm) }
            } finally { accepted = null }
        }
        override fun close() { closed = true; runCatching { socket.close() }; runCatching { accepted?.close() } }
    }
    fun listen(address: InetAddress): Listener {
        local(address)
        val socket = ServerSocket()
        try {
            socket.bind(InetSocketAddress(address,0),1); socket.soTimeout = 90_000
            return Listener(socket)
        } catch (e: Exception) { socket.close(); throw e }
    }
    suspend fun connect(address: InetAddress,port: Int,device: Device,
                        confirm: suspend (Device,String)->Boolean): Result {
        local(address); require(port in 1024..65535)
        return Socket().use {
            it.connect(InetSocketAddress(address,port),10_000)
            exchange(it,device,false,confirm)
        }
    }
}
