package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class ContinuityLocalPart(val receipt: ContinuityReceipt, val fileId: String)

@Serializable
data class ContinuityTaskState(
    val passport: ContinuityPassport,
    val localParts: List<ContinuityLocalPart> = emptyList(),
)

/**
 * Single-process private storage. Instantiate once per application and use
 * on an I/O dispatcher. A passport is user-supplied metadata, not a trusted
 * assertion of peer availability. No network operation happens on import.
 */
class ContinuityTaskStore(private val root: File, val deviceId: String) {
    init { require(deviceId.isNotBlank() && deviceId.length <= 128) }
    private val json = Json { ignoreUnknownKeys = false }
    private fun folder(id: String): File {
        require(id.isNotBlank() && id.length <= 128)
        return root.resolve(MessageDigest.getInstance("SHA-256")
            .digest(id.encodeToByteArray()).continuityHex())
    }
    private fun stateFile(id: String) = folder(id).resolve("state.json")
    private fun fileFor(id: String, fileId: String): File {
        require(fileId.matches(Regex("[a-f0-9-]{36}")))
        return folder(id).resolve("$fileId.chunk")
    }
    private fun validate(state: ContinuityTaskState): ContinuityTaskState {
        val claims = state.passport.validate().receipts.toHashSet()
        require(state.localParts.size <= ContinuityCoverage.MAX_RECEIPTS)
        require(state.localParts.map { it.receipt.range }.distinct().size == state.localParts.size)
        require(state.localParts.map { it.fileId }.distinct().size == state.localParts.size)
        state.localParts.forEach {
            require(it.receipt in claims)
            fileFor(state.passport.manifest.downloadId, it.fileId)
        }
        return state
    }
    private fun persist(state: ContinuityTaskState) {
        validate(state)
        val target = stateFile(state.passport.manifest.downloadId)
        require(target.parentFile.isDirectory || target.parentFile.mkdirs())
        val bytes = json.encodeToString(ContinuityTaskState.serializer(), state).encodeToByteArray()
        require(bytes.size <= 24 * 1024 * 1024)
        val staged = Files.createTempFile(target.parentFile.toPath(), ".state-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(bytes); it.fd.sync() }
            // Fail closed if atomic replacement is unsupported on this filesystem.
            Files.move(staged, target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(staged) }
    }
    @Synchronized
    fun load(id: String): ContinuityTaskState? {
        val f = stateFile(id)
        if (!f.exists()) return null
        require(f.isFile && f.length() in 1..24L * 1024 * 1024)
        val state = validate(json.decodeFromString(ContinuityTaskState.serializer(), f.readText()))
        require(state.passport.manifest.downloadId == id)
        return state
    }
    @Synchronized
    fun list(): List<ContinuityTaskState> = root.listFiles().orEmpty()
        .filter { it.isDirectory && it.name.matches(Regex("[a-f0-9]{64}")) }
        .mapNotNull { dir ->
            val f = dir.resolve("state.json")
            if (!f.isFile) null else {
                require(f.length() in 1..24L * 1024 * 1024)
                val state = validate(json.decodeFromString(ContinuityTaskState.serializer(), f.readText()))
                require(folder(state.passport.manifest.downloadId).name == dir.name)
                state
            }
        }
    /** Accept a new task or strictly compatible, non-regressing snapshot.
     * A stale compatible import is idempotent; divergent claims are rejected.
     * Explicit transfer/merge protocols will resolve such conflicts later.
     */
    @Synchronized
    fun importPassport(bytes: ByteArray): ContinuityTaskState {
        val incoming = ContinuityPassportCodec.decode(bytes)
        val m = incoming.manifest
        val old = load(m.downloadId)
        if (old == null) {
            require(m.receipts.none { it.deviceId == deviceId }) { "Unknown local claims" }
            return ContinuityTaskState(incoming).also { persist(it) }
        }
        val previous = old.passport.manifest
        require(incoming.resourceFingerprint == old.passport.resourceFingerprint &&
            incoming.strongETag == old.passport.strongETag &&
            m.fileSize == previous.fileSize && m.fileName == previous.fileName &&
            m.expectedSha256 == previous.expectedSha256) { "Conflicting task identity" }
        val priorClaims = previous.receipts.toSet()
        val newClaims = m.receipts.toSet()
        if (priorClaims.containsAll(newClaims) && m.generation <= previous.generation) return old
        require(m.generation > previous.generation && newClaims.containsAll(priorClaims)) {
            "Divergent or stale task snapshot"
        }
        require((newClaims - priorClaims).none { it.deviceId == deviceId }) { "Unknown local claims" }
        return old.copy(passport = incoming).also { persist(it) }
    }
    @Synchronized
    fun exportPassport(id: String): ByteArray =
        ContinuityPassportCodec.encode(requireNotNull(load(id)).passport)

    /** One bounded, durable chunk per call; callers may stop between chunks.
     * A crash before metadata publication can leave an unclaimed orphan, never
     * a false completed receipt. Do not reuse or delete orphan data implicitly.
     */
    @Synchronized
    fun fetchNext(id: String, currentUrl: String, fetcher: ContinuityRangeFetcher): ContinuityTaskState {
        val state = requireNotNull(load(id))
        val passport = state.passport
        val missing = passport.validate().missing().firstOrNull() ?: return state
        require(passport.manifest.generation < Long.MAX_VALUE)
        require(passport.manifest.receipts.size < ContinuityCoverage.MAX_RECEIPTS)
        val range = ContinuityRange(missing.start,
            missing.start + minOf(missing.length, 16L * 1024 * 1024))
        val fileId = UUID.randomUUID().toString()
        val receipt = fetcher.fetch(passport, currentUrl, range, deviceId, fileFor(id, fileId))
        val m = passport.manifest
        val next = state.copy(
            passport = passport.copy(manifest = m.copy(generation = m.generation + 1,
                receipts = m.receipts + receipt)),
            localParts = state.localParts + ContinuityLocalPart(receipt, fileId),
        )
        persist(next)
        return next
    }

    /** Import a previously claimed range from USB, a peer stream, or other
     * explicitly selected source. The original contributor is unchanged.
     * No data is published locally until length and digest match.
     */
    @Synchronized
    fun receivePart(id: String, receipt: ContinuityReceipt, open: () -> InputStream): ContinuityTaskState {
        val state = requireNotNull(load(id))
        require(receipt in state.passport.manifest.receipts)
        val existing = state.localParts.firstOrNull { it.receipt.range == receipt.range }
        if (existing != null && verifyPart(id, existing)) return state
        val fileId = UUID.randomUUID().toString()
        val dest = fileFor(id, fileId)
        val staged = Files.createTempFile(dest.parentFile.toPath(), ".receive-", ".tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            FileOutputStream(staged.toFile()).use { output ->
                open().use { input ->
                    var remaining = receipt.range.length
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (read <= 0) throw IOException("Incomplete part")
                        output.write(buffer, 0, read); digest.update(buffer, 0, read); remaining -= read
                    }
                    if (input.read() != -1) throw IOException("Unexpected part length")
                }
                output.fd.sync()
            }
            if (digest.digest().continuityHex() != receipt.sha256) throw IOException("Part checksum mismatch")
            Files.move(staged, dest.toPath())
            return state.copy(localParts = state.localParts.filterNot { it.receipt.range == receipt.range } +
                ContinuityLocalPart(receipt, fileId)).also { persist(it) }
        } finally { Files.deleteIfExists(staged) }
    }
    private fun verifyPart(id: String, local: ContinuityLocalPart): Boolean {
        val file = fileFor(id, local.fileId)
        if (!file.isFile || file.length() != local.receipt.range.length) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) return false
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().continuityHex() == local.receipt.sha256
    }
    @Synchronized
    fun verifiedLocalBytes(id: String): Long = requireNotNull(load(id)).localParts
        .filter { verifyPart(id, it) }.sumOf { it.receipt.range.length }
    @Synchronized
    fun assemble(id: String, destination: File): ContinuityAssembler.Result {
        val state = requireNotNull(load(id))
        val byRange = state.localParts.associateBy { it.receipt.range }
        return ContinuityAssembler.assemble(state.passport.manifest, destination) { receipt ->
            val part = byRange[receipt.range] ?: throw IOException("Part not present locally")
            fileFor(id, part.fileId).inputStream()
        }
    }
}
