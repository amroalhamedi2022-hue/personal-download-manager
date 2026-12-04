package ir.amirab.downloader.packagegroup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

data class PackagePart(
    val downloadId: Long,
    val index: Int?,
    internal val sourceFingerprint: String,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = null,
    val completed: Boolean = false,
)

data class DownloadPackage(
    val id: UUID,
    val name: String,
    val expectedPartCount: Int?,
    val parts: List<PackagePart>,
) {
    /** Null means unknown: a list of currently attached parts is not proof of the total. */
    val missingIndices: List<Int>?
        get() = expectedPartCount?.let { count ->
            val observed = parts.mapNotNull(PackagePart::index).toHashSet()
            (1..count).filterNot(observed::contains)
        }

    val complete: Boolean
        get() = expectedPartCount?.let { count ->
            parts.size == count && missingIndices!!.isEmpty() && parts.all(PackagePart::completed)
        } ?: false

    val downloadedBytes: Long get() = sumOrNull(parts.map(PackagePart::downloadedBytes)) ?: Long.MAX_VALUE
    val totalBytes: Long?
        get() {
            if (missingIndices?.isEmpty() != true || parts.size != expectedPartCount) return null
            return sumOrNull(parts.map { it.totalBytes ?: return null })
        }

    private fun sumOrNull(values: List<Long>): Long? {
        var sum = 0L
        for (value in values) {
            if (value > Long.MAX_VALUE - sum) return null
            sum += value
        }
        return sum
    }
}

/**
 * Durable desktop grouping foundation. References existing download IDs; it never writes or deletes
 * downloaded data. Only a digest of the exact source (including signed query parameters) is stored.
 * Use one metadata file inside the application profile, not in a download destination.
 */
class PackageService(metadataFile: Path) {
    private val file = metadataFile.toAbsolutePath().normalize()
    private val lockFile = file.resolveSibling("${file.fileName}.lock")

    fun list(): List<DownloadPackage> = read()
    fun get(id: UUID): DownloadPackage? = read().firstOrNull { it.id == id }

    fun create(name: String, expectedPartCount: Int? = null): DownloadPackage =
        mutate { groups ->
            require(groups.size < MAX_PACKAGES) { "Package limit reached" }
            DownloadPackage(UUID.randomUUID(), checkedName(name), expectedPartCount, emptyList()).also {
                requireValid(it)
                groups.add(it)
            }
        }

    fun rename(id: UUID, name: String): DownloadPackage = edit(id) { it.copy(name = checkedName(name)) }

    fun setExpectedPartCount(id: UUID, count: Int?): DownloadPackage = edit(id) { group ->
        group.copy(expectedPartCount = count)
    }

    fun addPart(id: UUID, downloadId: Long, exactSource: String, index: Int? = null): DownloadPackage {
        require(exactSource.isNotBlank() && exactSource.length <= 32_768) { "Invalid package source" }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(exactSource.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return edit(id) { group ->
            require(group.parts.size < MAX_PARTS) { "Part limit reached" }
            group.copy(parts = group.parts + PackagePart(downloadId, index, fingerprint))
        }
    }

    fun setPartIndex(id: UUID, downloadId: Long, index: Int?): DownloadPackage = edit(id) { group ->
        require(group.parts.any { it.downloadId == downloadId }) { "Unknown part" }
        group.copy(parts = group.parts.map { if (it.downloadId == downloadId) it.copy(index = index) else it })
    }

    fun removePart(id: UUID, downloadId: Long): DownloadPackage = edit(id) { group ->
        require(group.parts.any { it.downloadId == downloadId }) { "Unknown part" }
        group.copy(parts = group.parts.filterNot { it.downloadId == downloadId })
    }

    fun reorder(id: UUID, downloadIds: List<Long>): DownloadPackage = edit(id) { group ->
        val byId = group.parts.associateBy(PackagePart::downloadId)
        require(downloadIds.size == byId.size && downloadIds.toSet() == byId.keys) { "Invalid part order" }
        group.copy(parts = downloadIds.map(byId::getValue))
    }

    fun reconcilePart(
        id: UUID, downloadId: Long, downloadedBytes: Long, totalBytes: Long?, completed: Boolean,
    ): DownloadPackage = edit(id) { group ->
        require(group.parts.any { it.downloadId == downloadId }) { "Unknown part" }
        group.copy(parts = group.parts.map {
            if (it.downloadId == downloadId) {
                it.copy(downloadedBytes = downloadedBytes, totalBytes = totalBytes, completed = completed)
            } else it
        })
    }

    fun remove(id: UUID): Boolean = mutate { it.removeIf { group -> group.id == id } }

    private fun edit(id: UUID, edit: (DownloadPackage) -> DownloadPackage): DownloadPackage =
        mutate { groups ->
            val index = groups.indexOfFirst { it.id == id }
            require(index >= 0) { "Unknown package" }
            edit(groups[index]).also {
                requireValid(it)
                groups[index] = it
            }
        }

    private fun <T> mutate(change: (MutableList<DownloadPackage>) -> T): T {
        Files.createDirectories(file.parent)
        // Refuse competing writers. Read again under the lock; independent service instances
        // must not overwrite each other's latest snapshot.
        FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
            .use { channel ->
                val lock = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
                (lock ?: throw IOException("Package metadata is busy")).use {
                    val groups = read().toMutableList()
                    val result = change(groups)
                    write(groups)
                    return result
                }
            }
    }

    private fun read(): List<DownloadPackage> {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE_BYTES) {
            throw IOException("Invalid package metadata file")
        }
        try {
            DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).buffered()).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) throw IOException("Unsupported package metadata")
                val count = input.readInt()
                require(count in 0..MAX_PACKAGES)
                val groups = List(count) {
                    val id = UUID(input.readLong(), input.readLong())
                    val name = input.readUTF()
                    val expected = input.readInt().let { if (it == -1) null else it }
                    val partsCount = input.readInt()
                    require(partsCount in 0..MAX_PARTS)
                    val parts = List(partsCount) {
                        PackagePart(
                            input.readLong(), input.readInt().let { if (it == -1) null else it },
                            input.readUTF(), input.readLong(),
                            input.readLong().let { if (it == -1L) null else it },
                            input.readBoolean(),
                        )
                    }
                    DownloadPackage(id, name, expected, parts).also(::requireValid)
                }
                require(groups.map(DownloadPackage::id).toSet().size == groups.size)
                if (input.read() != -1) throw IOException("Unexpected bytes after package metadata")
                return groups
            }
        } catch (e: IllegalArgumentException) {
            throw IOException("Corrupt package metadata", e)
        }
    }

    private fun write(groups: List<DownloadPackage>) {
        val temporary = Files.createTempFile(file.parent, ".packages-", ".tmp")
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE).use { channel ->
                val out = DataOutputStream(Channels.newOutputStream(channel).buffered())
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(groups.size)
                for (group in groups) {
                    out.writeLong(group.id.mostSignificantBits)
                    out.writeLong(group.id.leastSignificantBits)
                    out.writeUTF(group.name)
                    out.writeInt(group.expectedPartCount ?: -1)
                    out.writeInt(group.parts.size)
                    for (part in group.parts) {
                        out.writeLong(part.downloadId)
                        out.writeInt(part.index ?: -1)
                        out.writeUTF(part.sourceFingerprint)
                        out.writeLong(part.downloadedBytes)
                        out.writeLong(part.totalBytes ?: -1)
                        out.writeBoolean(part.completed)
                    }
                }
                out.flush()
                if (channel.size() > MAX_FILE_BYTES) throw IOException("Package metadata limit reached")
                channel.force(true)
            }
            // No non-atomic fallback: preserve the previous batch if the filesystem cannot do this.
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun requireValid(group: DownloadPackage) {
        require(group.name == checkedName(group.name))
        val expected = group.expectedPartCount
        require(expected == null || expected in 1..MAX_PARTS) { "Invalid expected part count" }
        require(group.parts.size <= (expected ?: MAX_PARTS)) { "Too many package parts" }
        val ids = HashSet<Long>()
        val indices = HashSet<Int>()
        val fingerprints = HashSet<String>()
        for (part in group.parts) {
            require(part.downloadId >= 0 && ids.add(part.downloadId)) { "Invalid or duplicate download ID" }
            require(part.index == null || part.index in 1..(expected ?: MAX_PARTS) && indices.add(part.index)) {
                "Invalid or duplicate part index"
            }
            require(part.sourceFingerprint.matches(SHA256) && fingerprints.add(part.sourceFingerprint)) {
                "Invalid or duplicate source"
            }
            require(part.downloadedBytes >= 0)
            require(part.totalBytes == null || part.downloadedBytes <= part.totalBytes)
            require(!part.completed || part.totalBytes == null || part.downloadedBytes == part.totalBytes)
        }
    }

    private fun checkedName(name: String): String = name.trim().also {
        require(it.isNotEmpty() && it.length <= 255 && it.none(Char::isISOControl)) { "Invalid package name" }
    }

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
        const val MAGIC = 0x48504750
        const val VERSION = 1
        const val MAX_PACKAGES = 256
        const val MAX_PARTS = 4096
        const val MAX_FILE_BYTES = 16L * 1024 * 1024
    }
}
