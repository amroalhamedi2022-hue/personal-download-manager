package ir.amirab.downloader.continuity

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/**
 * Portable part archive for user-selected offline transfer, separate from the
 * metadata-only .hget. No filesystem paths, arbitrary filenames or credentials
 * are accepted. Individual verified parts survive interrupted archive imports.
 * The archive itself is not encrypted; share only with trusted devices.
 */
object ContinuityBundle {
    private const val MAGIC = 0x48475031 // HGP1

    /** Format detection only. A matching prefix is not validation or trust. */
    fun hasArchivePrefix(prefix: ByteArray): Boolean =
        prefix.size >= 4 && prefix[0] == 0x48.toByte() && prefix[1] == 0x47.toByte() &&
            prefix[2] == 0x50.toByte() && prefix[3] == 0x31.toByte()

    fun write(store: ContinuityTaskStore, id: String, output: OutputStream,
              requested: Set<ContinuityRange>? = null) {
        writeInternal(store, id, output, requested, emptySet(), false)
    }

    /** Network-only variant: exclude verified receiver ranges even when its
     * passport is stale. An empty response can still carry useful metadata.
     * The public .hgparts archive format continues to require payload. */
    internal fun writeMissing(store: ContinuityTaskStore, id: String, output: OutputStream,
                              alreadyPresent: Set<ContinuityRange>): Long =
        writeInternal(store, id, output, null, alreadyPresent, true)

    private fun writeInternal(store: ContinuityTaskStore, id: String, output: OutputStream,
                              requested: Set<ContinuityRange>?, excluded: Set<ContinuityRange>,
                              allowEmpty: Boolean): Long {
        val snapshot = store.transferSnapshot(id)
        val passport = snapshot.document
        val receipts = ContinuityDocumentCodec.decode(passport).passport.manifest.receipts
        val available = snapshot.receipts
            .filter { (requested == null || it.range in requested) && it.range !in excluded }
        require(allowEmpty || available.isNotEmpty()) { "No verified local parts" }
        val indexByReceipt = receipts.withIndex().associate { it.value to it.index }
        val indexes = available.map { indexByReceipt.getValue(it) }
        val out = DataOutputStream(output)
        out.writeInt(MAGIC)
        out.writeInt(passport.size)
        out.write(passport)
        out.writeInt(indexes.size)
        val buffer = ByteArray(64 * 1024)
        for ((i, receipt) in available.withIndex()) {
            out.writeInt(indexes[i])
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            store.openLocalPartForCopy(id, receipt).use { input ->
                var remaining = receipt.range.length
                while (remaining > 0L) {
                    val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (n <= 0) throw IOException("Part disappeared")
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    remaining -= n
                }
                if (input.read() != -1) throw IOException("Unexpected extra data")
            }
            if (digest.digest().continuityHex() != receipt.sha256) throw IOException("Part checksum mismatch; recheck local parts")
        }
        out.flush()
        return available.sumOf { it.range.length }
    }

    fun read(store: ContinuityTaskStore, input: InputStream,
             expectedId: String? = null): ContinuityTaskState =
        readInternal(store, input, expectedId, false)

    internal fun readMissing(store: ContinuityTaskStore, input: InputStream,
                             expectedId: String): ContinuityTaskState =
        readInternal(store, input, expectedId, true)

    private fun readInternal(store: ContinuityTaskStore, input: InputStream,
                             expectedId: String?, allowEmpty: Boolean): ContinuityTaskState {
        val src = DataInputStream(input)
        require(src.readInt() == MAGIC) { "Unknown part archive" }
        val length = src.readInt()
        require(length in 1..ContinuityPassportCodec.MAX_BYTES)
        val encoded = ByteArray(length)
        src.readFully(encoded)
        val passport = ContinuityDocumentCodec.decode(encoded).passport
        val id = passport.manifest.downloadId
        require(expectedId == null || expectedId == id) { "Wrong task" }
        val count = src.readInt()
        require(count in (if (allowEmpty) 0 else 1)..passport.manifest.receipts.size)
        var state = store.importPassport(encoded)
        val seen = HashSet<ContinuityRange>()
        val scratch = ByteArray(64 * 1024)
        repeat(count) {
            val index = src.readInt()
            require(index in passport.manifest.receipts.indices)
            val receipt = passport.manifest.receipts[index]
            require(seen.add(receipt.range)) { "Duplicate archive range" }
            val part = BoundedInput(src, receipt.range.length)
            state = store.receivePart(id, receipt) { part }
            // Existing verified ranges are skipped without publishing them again.
            while (part.remaining > 0L) {
                if (part.read(scratch) <= 0) throw IOException("Truncated archive")
            }
        }
        if (src.read() != -1) throw IOException("Unexpected archive trailer")
        return state
    }

    private class BoundedInput(private val source: InputStream, var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining == 0L) return -1
            val n = source.read()
            if (n < 0) throw IOException("Truncated archive range")
            remaining--
            return n
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining == 0L) return -1
            val n = source.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n <= 0) throw IOException("Truncated archive range")
            remaining -= n
            return n
        }
        override fun close() {} // enclosing stream belongs to the caller
    }
}
