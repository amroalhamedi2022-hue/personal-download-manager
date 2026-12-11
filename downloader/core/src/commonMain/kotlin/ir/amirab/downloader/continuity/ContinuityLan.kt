package ir.amirab.downloader.continuity

import java.io.*
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Explicit one-shot LAN transfer, with a randomly generated 256-bit invitation
 * secret shared out of band, or a task-scoped key derived from a saved peer credential.
 * No background service or remote commands.
 * Both endpoints prove possession of the secret; independent directional
 * session keys protect bounded AES-GCM records. Never log invitation codes.
 */
object ContinuityLan {
    private val random = SecureRandom()
    private const val MAX_FRAME = 64 * 1024
    private const val MAX_REQUEST = 2 * 1024 * 1024
    const val LIVE_MAX_ROUNDS = 40
    const val LIVE_INTERVAL_MILLIS = 3_000L
    private const val LIVE_MAX_NANOS = 180_000_000_000L
    private fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun mac(key: ByteArray, vararg fields: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            fields.forEach { update(it) }
            doFinal()
        }
    private fun label(text: String) = ("HG-LAN-1:" + text).encodeToByteArray()

    private fun localAddress(text: String): Inet4Address {
        val octets = text.split('.')
        require(octets.size == 4 && octets.all { p ->
            p.isNotEmpty() && p.length <= 3 && p.all { it in '0'..'9' } &&
                p.toIntOrNull()?.let { it in 0..255 } == true
        })
        val address = InetAddress.getByAddress(octets.map { it.toInt().toByte() }.toByteArray()) as Inet4Address
        require(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress)
        return address
    }
    private fun requireLocal(address: InetAddress) {
        require(address is Inet4Address &&
            (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress))
    }
    class Offer internal constructor(private val listener: ServerSocket,
                                     private val secret: ByteArray,
                                     private val trusted: Boolean = false,
                                     private val scope: Triple<String, String, Boolean>? = null,
                                     private val remoteOnly: Boolean = false,
                                     private val liveOnly: Boolean = false) : Closeable {
        private var accepted = false
        private var closed = false
        val port: Int get() = listener.localPort
        val endpoint: String get() = "HGT1:${listener.inetAddress.hostAddress}:${listener.localPort}"
        val code: String get() {
            check(!trusted) { "Trusted offers never expose their key" }
            return "HG1:${listener.inetAddress.hostAddress}:${listener.localPort}:" +
                Base64.getUrlEncoder().withoutPadding().encodeToString(secret)
        }
        @Volatile private var peer: Socket? = null
        fun serve(store: ContinuityTaskStore, id: String, prepare: (() -> Unit)? = null) {
            check(!remoteOnly && !liveOnly)
            serveInternal(store, id, false, partsPrepare = prepare)
        }

        /** One-use QR offer: send the map and optional request context over
         * the existing authenticated encrypted session. The recipient ID
         * is known before committing an exclusive or shared allocation. */
        fun serveMap(store: ContinuityTaskStore, id: String,
                     includeParts: Boolean = false,
                     prepare: (recipientId: String) -> ContinuitySourceContext?) {
            check(!trusted && !remoteOnly && !liveOnly)
            serveInternal(store, id, false, mapPrepare = prepare, mapIncludesParts = includeParts)
        }

        /** One-shot ordinary file stream using the existing authenticated record protocol. */
        fun serveFiles(id: String, write: (DataOutputStream) -> Unit) {
            check(!trusted && !remoteOnly && !liveOnly)
            synchronized(this) {
                check(!accepted && !closed)
                accepted = true
            }
            listener.accept().use { socket ->
                synchronized(this) {
                    check(!closed)
                    peer = socket
                }
                try {
                    requireLocal(socket.inetAddress)
                    socket.soTimeout = 30_000
                    socket.tcpNoDelay = true
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    val nonce = randomBytes(32)
                    output.write(nonce); output.flush()
                    val clientNonce = ByteArray(32).also(input::readFully)
                    val proof = ByteArray(32).also(input::readFully)
                    if (!MessageDigest.isEqual(proof, mac(secret, label("client"), nonce, clientNonce)))
                        throw IOException("Invalid invitation")
                    output.write(mac(secret, label("server"), nonce, clientNonce)); output.flush()
                    val inbound = DataInputStream(RecordsIn(input, mac(secret, label("c2s"), nonce, clientNonce)))
                    val outbound = RecordsOut(output, mac(secret, label("s2c"), nonce, clientNonce))
                    val length = inbound.readInt()
                    require(length in 1..512)
                    require(ByteArray(length).also(inbound::readFully).decodeToString(throwOnInvalidSequence = true) == id)
                    require(inbound.readInt() == -8)
                    write(DataOutputStream(outbound))
                    outbound.finish()
                    // The sender reports success only after the receiver saved the files.
                    require(inbound.readInt() == 1 && inbound.read() == -1)
                } finally {
                    synchronized(this) { peer = null }
                }
            }
        }

        /** Only exchanges bounded metadata, never actual file parts. */
        fun serveProgress(store: ContinuityTaskStore, id: String) {
            check(!remoteOnly && !liveOnly)
            serveInternal(store, id, true)
        }

        /** A host explicitly opens this one-command session for a paired peer.
         * No arbitrary URL, shell, deletion, or filesystem operations. */
        fun serveRemote(store: ContinuityTaskStore, id: String): ContinuityRemoteCommand {
            check(remoteOnly && trusted)
            var executed: ContinuityRemoteCommand? = null
            serveInternal(store, id, false, executed = { executed = it })
            return requireNotNull(executed)
        }

        /** Bounded foreground session, no file payload and no remote control. */
        fun serveLive(store: ContinuityTaskStore, id: String, onChanged: () -> Unit = {}): Int {
            check(liveOnly && trusted)
            var rounds = 0
            serveInternal(store, id, true, liveChanged = onChanged, liveFinished = { rounds = it })
            return rounds
        }

        private fun serveInternal(store: ContinuityTaskStore, id: String, progressOnly: Boolean,
                                  executed: (ContinuityRemoteCommand) -> Unit = {},
                                  liveChanged: () -> Unit = {}, liveFinished: (Int) -> Unit = {},
                                  mapPrepare: ((String) -> ContinuitySourceContext?)? = null,
                                  mapIncludesParts: Boolean = false,
                                  partsPrepare: (() -> Unit)? = null) {
            scope?.let { require(it.first == store.deviceId && it.second == id && it.third == progressOnly) }
            synchronized(this) {
                check(!accepted && !closed)
                accepted = true
            }
            listener.accept().use { socket ->
                synchronized(this) {
                    check(!closed)
                    peer = socket
                }
                try {
                    requireLocal(socket.inetAddress)
                    socket.soTimeout = 30_000
                    socket.tcpNoDelay = true
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    val nonce = randomBytes(32)
                    output.write(nonce); output.flush()
                    val clientNonce = ByteArray(32).also(input::readFully)
                    val proof = ByteArray(32).also(input::readFully)
                    if (!MessageDigest.isEqual(proof, mac(secret, label("client"), nonce, clientNonce)))
                        throw IOException("Invalid invitation")
                    output.write(mac(secret, label("server"), nonce, clientNonce)); output.flush()
                    val inbound = RecordsIn(input, mac(secret, label("c2s"), nonce, clientNonce))
                    val outbound = RecordsOut(output, mac(secret, label("s2c"), nonce, clientNonce))
                    val req = DataInputStream(inbound)
                    val idLength = req.readInt()
                    require(idLength in 1..512)
                    val requestedId = ByteArray(idLength).also(req::readFully).decodeToString(throwOnInvalidSequence = true)
                    require(requestedId == id) { "Wrong download task" }
                    val count = req.readInt()
                    if (mapPrepare != null) {
                        require(count == (if (mapIncludesParts) -7 else -6)) { "Wrong transfer type" }
                        val recipient = req.readUTF()
                        require(recipient.matches(Regex("[A-Za-z0-9_-]{1,128}")) && recipient != store.deviceId)
                        require(req.read() == -1)
                        val source = mapPrepare(recipient)
                        val document = store.exportPassport(id)
                        val decoded = ContinuityDocumentCodec.decode(document)
                        source?.validate(decoded.passport)
                        val context = source?.let { ContinuitySourceCodec.encode(it) }
                        try {
                            val response = DataOutputStream(outbound)
                            response.writeInt(document.size)
                            response.write(document)
                            response.writeInt(context?.size ?: 0)
                            if (context != null) response.write(context)
                            if (mapIncludesParts) ContinuityBundle.writeMissing(store, id, outbound, emptySet())
                            outbound.finish()
                        } finally { context?.fill(0) }
                        return
                    }
                    if (liveOnly) {
                        require(count == -5)
                        socket.soTimeout = 120_000
                        val response = DataOutputStream(outbound)
                        var lastSent: ByteArray? = null
                        var rounds = 0
                        val started = System.nanoTime()
                        while (true) {
                            val size = req.readInt()
                            if (size == -1) {
                                require(req.read() == -1)
                                outbound.finish()
                                liveFinished(rounds)
                                return
                            }
                            require(rounds < LIVE_MAX_ROUNDS && System.nanoTime() - started <= LIVE_MAX_NANOS)
                            require(size in 0..ContinuityDocumentCodec.MAX_BYTES)
                            if (size > 0) {
                                val bytes = ByteArray(size).also(req::readFully)
                                require(ContinuityDocumentCodec.decode(bytes).passport.manifest.downloadId == id)
                                val before = store.exportPassport(id)
                                store.importPassport(bytes)
                                if (!before.contentEquals(store.exportPassport(id))) liveChanged()
                            } else require(rounds > 0)
                            val current = store.exportPassport(id)
                            if (lastSent?.contentEquals(current) == true) response.writeInt(0)
                            else { response.writeInt(current.size); response.write(current); lastSent = current }
                            outbound.flush()
                            rounds++
                        }
                    }
                    if (remoteOnly) {
                        require(count == -4)
                        val identity = ByteArray(32).also(req::readFully)
                        val command = ContinuityRemoteCommand.fromWire(req.readUnsignedByte())
                        require(req.read() == -1)
                        val status = store.remoteControlBound(id, command, identity)
                        val response = DataOutputStream(outbound)
                        response.writeUTF(status.deviceId)
                        response.writeLong(status.downloadedBytes)
                        response.writeLong(status.fileSize)
                        response.writeBoolean(status.paused)
                        response.writeBoolean(status.frozen)
                        response.writeBoolean(status.hasRemainingAssignment)
                        outbound.finish()
                        executed(command)
                        return
                    }
                    if (progressOnly) {
                        require(count == -2) { "This invitation only allows progress synchronization" }
                        val incoming = readDocument(req, id)
                        require(req.read() == -1)
                        store.importPassport(incoming)
                        val merged = store.exportPassport(id)
                        val response = DataOutputStream(outbound)
                        response.writeInt(merged.size)
                        response.write(merged)
                        outbound.finish()
                        return
                    }
                    if (partsPrepare != null) {
                        require(count == -3 || count in -1..ContinuityCoverage.MAX_RECEIPTS)
                        partsPrepare()
                    }
                    if (count == -3) {
                        // An authenticated receiver sends a bounded inventory of
                        // its verified ranges. Never treat it as local ownership.
                        val incoming = ContinuityDocumentCodec.decode(readDocument(req, id)).passport
                        val current = requireNotNull(store.load(id)).passport
                        require(incoming.resourceFingerprint == current.resourceFingerprint &&
                            incoming.strongETag == current.strongETag &&
                            incoming.manifest.fileSize == current.manifest.fileSize &&
                            incoming.manifest.fileName == current.manifest.fileName &&
                            incoming.manifest.expectedSha256 == current.manifest.expectedSha256) {
                            "Different file representation"
                        }
                        val inventoryCount = req.readInt()
                        require(inventoryCount in 0..ContinuityCoverage.MAX_RECEIPTS)
                        require(inventoryCount.toLong() * 16 <= MAX_REQUEST)
                        val claimed = incoming.validate().covered.toHashSet()
                        val inventory = buildSet<ContinuityRange> {
                            repeat(inventoryCount) {
                                val range = ContinuityRange(req.readLong(), req.readLong())
                                require(range in claimed && add(range))
                            }
                        }
                        require(req.read() == -1)
                        // Only exclude ranges whose recorded digest also matches.
                        val remoteHashes = incoming.manifest.receipts.associate { it.range to it.sha256 }
                        val excluded = current.manifest.receipts.filter {
                            it.range in inventory && remoteHashes[it.range] == it.sha256
                        }.map { it.range }.toSet()
                        ContinuityBundle.writeMissing(store, id, outbound, excluded)
                        outbound.finish()
                        return
                    }
                    require(count in -1..ContinuityCoverage.MAX_RECEIPTS)
                    require(count < 0 || count.toLong() * 16 <= MAX_REQUEST)
                    val wanted: Set<ContinuityRange>? = if (count < 0) null else buildSet<ContinuityRange> {
                        repeat(count) { add(ContinuityRange(req.readLong(), req.readLong())) }
                    }
                    require(req.read() == -1)
                    ContinuityBundle.write(store, id, outbound, wanted)
                    outbound.finish()
                } finally { peer = null }
            }
        }
        override fun close() {
            synchronized(this) {
                closed = true
                runCatching { listener.close() }
                runCatching { peer?.close() }
            }
        }
    }

    fun offer(address: String): Offer = createOffer(address, randomBytes(32), false)

    fun offerTrusted(address: String, credential: ContinuityPeerCredential, store: ContinuityTaskStore,
                     id: String, progressOnly: Boolean): Offer {
        require(credential.localId == store.deviceId)
        requireNotNull(store.load(id))
        return createOffer(address, credential.sessionKey(id, true, progressOnly), true,
            Triple(store.deviceId, id, progressOnly))
    }

    fun offerRemote(address: String, credential: ContinuityPeerCredential,
                    store: ContinuityTaskStore, id: String): Offer {
        require(credential.localId == store.deviceId)
        requireNotNull(store.load(id))
        return createOffer(address, credential.sessionKey(id, true, false, remoteControl = true), true,
            Triple(store.deviceId, id, false), remoteOnly = true)
    }

    fun offerLive(address: String, credential: ContinuityPeerCredential,
                  store: ContinuityTaskStore, id: String): Offer {
        require(credential.localId == store.deviceId)
        requireNotNull(store.load(id))
        return createOffer(address, credential.sessionKey(id, true, true, liveSync = true), true,
            Triple(store.deviceId, id, true), liveOnly = true)
    }

    private fun createOffer(address: String, key: ByteArray, trusted: Boolean,
                            scope: Triple<String, String, Boolean>? = null,
                            remoteOnly: Boolean = false, liveOnly: Boolean = false): Offer {
        val listener = ServerSocket()
        try {
            listener.bind(InetSocketAddress(localAddress(address), 0), 1)
            listener.soTimeout = 120_000
            return Offer(listener, key, trusted, scope, remoteOnly, liveOnly)
        } catch (e: Exception) { listener.close(); throw e }
    }

    /** No connection is attempted until the user explicitly supplies a code. */
    class ReceivedMap(val document: ContinuityPassportDocument, val source: ContinuitySourceContext?)

    /** The QR capability authorizes one map only. No permanent pairing or
     * additional passphrase is needed. No bytes are committed by this reader. */
    fun receiveMap(
        store: ContinuityTaskStore, id: String, code: String,
        includeParts: Boolean = false,
        socketFactory: () -> Socket = ::Socket,
        onMap: ((ReceivedMap) -> Unit)? = null,
    ): ReceivedMap {
        val fields = code.trim().split(':')
        require(fields.size == 4 && fields[0] == "HG1" && fields[3].length == 43)
        val address = localAddress(fields[1])
        val port = fields[2].toInt()
        require(port in 1024..65535)
        val secret = Base64.getUrlDecoder().decode(fields[3])
        require(secret.size == 32)
        try {
            socketFactory().use { socket ->
                socket.connect(InetSocketAddress(address, port), 10_000)
                socket.soTimeout = 30_000
                socket.tcpNoDelay = true
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val nonce = ByteArray(32).also(input::readFully)
                val clientNonce = randomBytes(32)
                output.write(clientNonce)
                output.write(mac(secret, label("client"), nonce, clientNonce))
                output.flush()
                val proof = ByteArray(32).also(input::readFully)
                if (!MessageDigest.isEqual(proof, mac(secret, label("server"), nonce, clientNonce)))
                    throw IOException("Invalid peer proof")
                val outbound = RecordsOut(output, mac(secret, label("c2s"), nonce, clientNonce))
                val inbound = RecordsIn(input, mac(secret, label("s2c"), nonce, clientNonce))
                val req = DataOutputStream(outbound)
                val encodedId = id.encodeToByteArray()
                require(encodedId.size in 1..512)
                require(store.deviceId.matches(Regex("[A-Za-z0-9_-]{1,128}")))
                req.writeInt(encodedId.size)
                req.write(encodedId)
                req.writeInt(if (includeParts) -7 else -6)
                req.writeUTF(store.deviceId)
                outbound.finish()
                val response = DataInputStream(inbound)
                val document = ContinuityDocumentCodec.decode(readDocument(response, id))
                val length = response.readInt()
                require(length in 0..ContinuitySourceCodec.MAX_BYTES)
                val source = if (length == 0) null else {
                    val bytes = ByteArray(length).also(response::readFully)
                    try { ContinuitySourceCodec.decode(bytes).also { it.validate(document.passport) } }
                    finally { bytes.fill(0) }
                }
                val map = ReceivedMap(document, source)
                if (includeParts) {
                    onMap?.invoke(map)
                    ContinuityBundle.readMissing(store, response, id)
                } else {
                    require(response.read() == -1)
                    onMap?.invoke(map)
                }
                return map
            }
        } finally { secret.fill(0) }
    }

    /** The consumer must read the entire authenticated stream before publishing files. */
    fun <T> receiveFiles(id: String, code: String, socketFactory: () -> Socket = ::Socket,
                         read: (DataInputStream) -> T): T {
        val fields = code.trim().split(':')
        require(fields.size == 4 && fields[0] == "HG1" && fields[3].length == 43)
        val address = localAddress(fields[1])
        val port = fields[2].toInt()
        require(port in 1024..65535)
        val secret = Base64.getUrlDecoder().decode(fields[3])
        require(secret.size == 32)
        try {
            socketFactory().use { socket ->
                socket.connect(InetSocketAddress(address, port), 10_000)
                socket.soTimeout = 30_000
                socket.tcpNoDelay = true
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val nonce = ByteArray(32).also(input::readFully)
                val clientNonce = randomBytes(32)
                output.write(clientNonce)
                output.write(mac(secret, label("client"), nonce, clientNonce))
                output.flush()
                val proof = ByteArray(32).also(input::readFully)
                if (!MessageDigest.isEqual(proof, mac(secret, label("server"), nonce, clientNonce)))
                    throw IOException("Invalid peer proof")
                val outbound = RecordsOut(output, mac(secret, label("c2s"), nonce, clientNonce))
                val inbound = DataInputStream(RecordsIn(input, mac(secret, label("s2c"), nonce, clientNonce)))
                val req = DataOutputStream(outbound)
                val encodedId = id.encodeToByteArray()
                require(encodedId.size in 1..512)
                req.writeInt(encodedId.size); req.write(encodedId); req.writeInt(-8)
                outbound.flush()
                val result = read(inbound)
                require(inbound.read() == -1)
                req.writeInt(1)
                outbound.finish()
                return result
            }
        } finally { secret.fill(0) }
    }

    fun receive(store: ContinuityTaskStore, id: String, code: String,
                requested: Set<ContinuityRange>? = null,
                socketFactory: () -> Socket = ::Socket): ContinuityTaskState =
        exchange(store, id, code, requested, false, socketFactory = socketFactory)

    fun receiveMissing(store: ContinuityTaskStore, id: String, code: String,
                       socketFactory: () -> Socket = ::Socket): ContinuityTaskState =
        exchange(store, id, code, null, false, missingOnly = true, socketFactory = socketFactory)

    fun synchronizeProgress(store: ContinuityTaskStore, id: String, code: String): ContinuityTaskState =
        exchange(store, id, code, null, true)

    fun connectTrusted(store: ContinuityTaskStore, id: String, endpoint: String,
                       credential: ContinuityPeerCredential, progressOnly: Boolean,
                       requested: Set<ContinuityRange>? = null,
                       missingOnly: Boolean = false): ContinuityTaskState {
        require(credential.localId == store.deviceId)
        require(!missingOnly || (!progressOnly && requested == null))
        val fields = endpoint.trim().split(':')
        require(fields.size == 3 && fields[0] == "HGT1")
        val key = credential.sessionKey(id, false, progressOnly)
        try {
            return exchange(store, id, "HG1:${fields[1]}:${fields[2]}:" +
                Base64.getUrlEncoder().withoutPadding().encodeToString(key), requested, progressOnly, missingOnly)
        } finally { key.fill(0) }
    }

    /** Remote status is distinct from the controller's local task state.
     * Each command uses a fresh authenticated session and explicit host offer. */
    fun commandRemote(store: ContinuityTaskStore, id: String, endpoint: String,
                      credential: ContinuityPeerCredential,
                      command: ContinuityRemoteCommand): ContinuityRemoteStatus {
        require(credential.localId == store.deviceId)
        requireNotNull(store.load(id))
        val fields = endpoint.trim().split(':')
        require(fields.size == 3 && fields[0] == "HGT1")
        val address = localAddress(fields[1])
        val port = fields[2].toInt()
        require(port in 1024..65535)
        val secret = credential.sessionKey(id, false, false, remoteControl = true)
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address, port), 10_000)
                socket.soTimeout = 120_000
                socket.tcpNoDelay = true
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val nonce = ByteArray(32).also(input::readFully)
                val clientNonce = randomBytes(32)
                output.write(clientNonce)
                output.write(mac(secret, label("client"), nonce, clientNonce))
                output.flush()
                val proof = ByteArray(32).also(input::readFully)
                if (!MessageDigest.isEqual(proof, mac(secret, label("server"), nonce, clientNonce)))
                    throw IOException("Invalid remote peer proof")
                val outbound = RecordsOut(output, mac(secret, label("c2s"), nonce, clientNonce))
                val inbound = RecordsIn(input, mac(secret, label("s2c"), nonce, clientNonce))
                val req = DataOutputStream(outbound)
                val encodedId = id.encodeToByteArray()
                require(encodedId.size in 1..512)
                req.writeInt(encodedId.size); req.write(encodedId)
                req.writeInt(-4)
                req.write(requireNotNull(store.load(id)).passport.remoteIdentity())
                req.writeByte(command.wire)
                outbound.finish()
                val response = DataInputStream(inbound)
                val status = ContinuityRemoteStatus(response.readUTF(), response.readLong(),
                    response.readLong(), response.readBoolean(), response.readBoolean(), response.readBoolean())
                require(status.deviceId == credential.peerId)
                require(status.fileSize == requireNotNull(store.load(id)).passport.manifest.fileSize)
                require(response.read() == -1)
                return status
            }
        } finally { secret.fill(0) }
    }

    /** Closeable client, scoped to one explicit foreground session. No
     * background reconnect loop. Only changed portable metadata is sent.
     * Each round has authenticated records and bounded message lengths. */
    class LiveClient internal constructor() : Closeable {
        private val socket = Socket()
        override fun close() { runCatching { socket.close() } }

        fun synchronize(store: ContinuityTaskStore, id: String, endpoint: String,
                        credential: ContinuityPeerCredential,
                        rounds: Int = LIVE_MAX_ROUNDS,
                        intervalMillis: Long = LIVE_INTERVAL_MILLIS,
                        onChanged: () -> Unit = {}): Int {
            require(credential.localId == store.deviceId)
            require(rounds in 1..LIVE_MAX_ROUNDS && intervalMillis in 0..LIVE_INTERVAL_MILLIS)
            val fields = endpoint.trim().split(':')
            require(fields.size == 3 && fields[0] == "HGT1")
            val address = localAddress(fields[1])
            val port = fields[2].toInt()
            require(port in 1024..65535)
            val secret = credential.sessionKey(id, false, true, liveSync = true)
            try {
                socket.connect(InetSocketAddress(address, port), 10_000)
                socket.soTimeout = 120_000
                socket.tcpNoDelay = true
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val nonce = ByteArray(32).also(input::readFully)
                val clientNonce = randomBytes(32)
                output.write(clientNonce)
                output.write(mac(secret, label("client"), nonce, clientNonce))
                output.flush()
                val proof = ByteArray(32).also(input::readFully)
                if (!MessageDigest.isEqual(proof, mac(secret, label("server"), nonce, clientNonce)))
                    throw IOException("Invalid live peer proof")
                val outbound = RecordsOut(output, mac(secret, label("c2s"), nonce, clientNonce))
                val inbound = RecordsIn(input, mac(secret, label("s2c"), nonce, clientNonce))
                val req = DataOutputStream(outbound)
                val response = DataInputStream(inbound)
                val encodedId = id.encodeToByteArray()
                require(encodedId.size in 1..512)
                req.writeInt(encodedId.size); req.write(encodedId); req.writeInt(-5)
                var lastSent: ByteArray? = null
                val started = System.nanoTime()
                var done = 0
                while (done < rounds && System.nanoTime() - started < LIVE_MAX_NANOS) {
                    if (socket.isClosed) throw IOException("Live session closed")
                    val own = store.exportPassport(id)
                    if (lastSent?.contentEquals(own) == true) req.writeInt(0)
                    else { req.writeInt(own.size); req.write(own); lastSent = own }
                    outbound.flush()
                    val size = response.readInt()
                    require(size in 0..ContinuityDocumentCodec.MAX_BYTES)
                    if (size > 0) {
                        val bytes = ByteArray(size).also(response::readFully)
                        require(ContinuityDocumentCodec.decode(bytes).passport.manifest.downloadId == id)
                        val before = store.exportPassport(id)
                        store.importPassport(bytes)
                        if (!before.contentEquals(store.exportPassport(id))) onChanged()
                    } else require(done > 0)
                    done++
                    if (done < rounds && intervalMillis > 0) Thread.sleep(intervalMillis)
                }
                req.writeInt(-1)
                outbound.finish()
                require(response.read() == -1)
                return done
            } finally { secret.fill(0); close() }
        }
    }

    fun liveClient(): LiveClient = LiveClient()

    private fun exchange(store: ContinuityTaskStore, id: String, code: String,
                         requested: Set<ContinuityRange>?, progressOnly: Boolean,
                         missingOnly: Boolean = false,
                         socketFactory: () -> Socket = ::Socket): ContinuityTaskState {
        val fields = code.trim().split(':')
        require(fields.size == 4 && fields[0] == "HG1" && fields[3].length == 43)
        val address = localAddress(fields[1])
        val port = fields[2].toInt()
        require(port in 1024..65535)
        val secret = Base64.getUrlDecoder().decode(fields[3])
        require(secret.size == 32)
        require(requested == null || requested.size <= ContinuityCoverage.MAX_RECEIPTS)
        socketFactory().use { socket ->
            socket.connect(InetSocketAddress(address, port), 10_000)
            socket.soTimeout = 30_000
            socket.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val nonce = ByteArray(32).also(input::readFully)
            val clientNonce = randomBytes(32)
            output.write(clientNonce)
            output.write(mac(secret, label("client"), nonce, clientNonce))
            output.flush()
            val proof = ByteArray(32).also(input::readFully)
            if (!MessageDigest.isEqual(proof, mac(secret, label("server"), nonce, clientNonce)))
                throw IOException("Invalid peer proof")
            val outbound = RecordsOut(output, mac(secret, label("c2s"), nonce, clientNonce))
            val inbound = RecordsIn(input, mac(secret, label("s2c"), nonce, clientNonce))
            val req = DataOutputStream(outbound)
            val encodedId = id.encodeToByteArray()
            require(encodedId.size in 1..512)
            req.writeInt(encodedId.size); req.write(encodedId)
            if (progressOnly) {
                val own = store.exportPassport(id)
                req.writeInt(-2)
                req.writeInt(own.size)
                req.write(own)
                outbound.finish()
                val response = DataInputStream(inbound)
                val merged = readDocument(response, id)
                require(response.read() == -1)
                return store.importPassport(merged)
            }
            if (missingOnly) {
                val snapshot = store.transferSnapshot(id)
                val own = snapshot.document
                val available = snapshot.receipts.map { it.range }.distinct()
                require(available.size <= ContinuityCoverage.MAX_RECEIPTS)
                req.writeInt(-3)
                req.writeInt(own.size)
                req.write(own)
                req.writeInt(available.size)
                available.forEach { req.writeLong(it.start); req.writeLong(it.endExclusive) }
                outbound.finish()
                return ContinuityBundle.readMissing(store, inbound, id)
            }
            req.writeInt(requested?.size ?: -1)
            requested?.forEach { req.writeLong(it.start); req.writeLong(it.endExclusive) }
            outbound.finish()
            return ContinuityBundle.read(store, inbound, id)
        }
    }

    private fun readDocument(input: DataInputStream, id: String): ByteArray {
        val size = input.readInt()
        require(size in 1..ContinuityDocumentCodec.MAX_BYTES)
        val bytes = ByteArray(size)
        input.readFully(bytes)
        require(ContinuityDocumentCodec.decode(bytes).passport.manifest.downloadId == id) { "Wrong task" }
        return bytes
    }

    private fun cipher(mode: Int, key: ByteArray, index: Long, length: Int): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128,
                ByteBuffer.allocate(12).putInt(1).putLong(index).array()))
            updateAAD(ByteBuffer.allocate(12).putLong(index).putInt(length).array())
        }

    private class RecordsOut(private val out: DataOutputStream, private val key: ByteArray) : OutputStream() {
        private val buffer = ByteArray(MAX_FRAME)
        private var used = 0
        private var index = 0L
        private var ended = false
        private fun emit(length: Int) {
            check(index < Long.MAX_VALUE)
            out.writeInt(length)
            out.write(cipher(Cipher.ENCRYPT_MODE, key, index++, length).doFinal(buffer, 0, length))
            used = 0
        }
        override fun write(b: Int) {
            check(!ended); buffer[used++] = b.toByte()
            if (used == buffer.size) emit(used)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            check(!ended)
            var pos = off
            var remaining = len
            while (remaining > 0) {
                val n = minOf(remaining, buffer.size - used)
                b.copyInto(buffer, used, pos, pos + n)
                used += n; pos += n; remaining -= n
                if (used == buffer.size) emit(used)
            }
        }
        override fun flush() { if (used > 0) emit(used); out.flush() }
        fun finish() { if (!ended) { flush(); emit(0); out.flush(); ended = true } }
    }

    private class RecordsIn(private val input: DataInputStream, private val key: ByteArray) : InputStream() {
        private var buffer = ByteArray(0)
        private var offset = 0
        private var index = 0L
        private var ended = false
        private fun ensure(): Boolean {
            if (offset < buffer.size) return true
            if (ended) return false
            val n = input.readInt()
            if (n !in 0..MAX_FRAME || index == Long.MAX_VALUE) throw IOException("Invalid encrypted frame")
            val encrypted = ByteArray(n + 16).also(input::readFully)
            buffer = try { cipher(Cipher.DECRYPT_MODE, key, index++, n).doFinal(encrypted) }
            catch (e: Exception) { throw IOException("Transfer authentication failed", e) }
            offset = 0
            if (n == 0) { ended = true; return false }
            return true
        }
        override fun read(): Int = if (ensure()) buffer[offset++].toInt() and 255 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!ensure()) return -1
            val n = minOf(len, buffer.size - offset)
            buffer.copyInto(b, off, offset, offset + n)
            offset += n
            return n
        }
    }
}
