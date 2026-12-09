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

    fun write(store: ContinuityTaskStore, id: String, output: OutputStream,
              requested: Set<ContinuityRange>? = null) {
        val state = requireNotNull(store.load(id))
        val passport = ContinuityDocumentCodec.encode(ContinuityPassportDocument(state.passport, state.jointPlan, freezes = state.freezes))
        val receipts = state.passport.manifest.receipts
        val available = store.verifiedLocalReceipts(id)
            .filter { requested == null || it.range in requested }
        require(available.isNotEmpty()) { "No verified local parts" }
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
            store.openLocalPart(id, receipt).use { input ->
                var remaining = receipt.range.length
                while (remaining > 0L) {
                    val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (n <= 0) throw IOException("Part disappeared")
                    out.write(buffer, 0, n)
                    remaining -= n
                }
                if (input.read() != -1) throw IOException("Unexpected extra data")
            }
        }
        out.flush()
    }

    fun read(store: ContinuityTaskStore, input: InputStream,
             expectedId: String? = null): ContinuityTaskState {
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
        require(count in 1..passport.manifest.receipts.size)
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
