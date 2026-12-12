package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityTaskStoreTest {
    @Test
    fun offlineRecheckDetectsChangedLocalBytesWithoutNetworkOrDeletingProgress() {
        val root = Files.createTempDirectory("continuity-offline-recheck").toFile()
        try {
            val data = ByteArray(8192) { (it % 251).toByte() }
            val first = ContinuityReceipt(ContinuityRange(0,4096), hash(data.copyOfRange(0,4096)), "tablet")
            val second = ContinuityReceipt(ContinuityRange(4096,8192), hash(data.copyOfRange(4096,8192)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId="offline",fileName="video.bin",
                fileSize=8192,generation=1,receipts=listOf(first,second)),
                continuityResourceFingerprint("https://example.invalid/file"), "\"v1\"")
            val original = root.resolve("partial").apply { writeBytes(data) }
            val store = ContinuityTaskStore(root.resolve("store"),"tablet")
            store.registerOriginal(passport,original)
            assertEquals(8192L,store.verifiedLocalBytes("offline"))
            java.io.RandomAccessFile(original,"rw").use { it.seek(5000); it.write((data[5000].toInt() xor 1) and 255) }
            assertEquals(4096L,store.verifiedLocalBytes("offline"))
            assertEquals(8192L,store.availableLocalBytes("offline"))
            assertEquals(8192L,store.load("offline")!!.passport.validate().downloadedBytes)
            assertEquals(8192L,original.length())
        } finally { root.deleteRecursively() }
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()

    @Test
    fun deleteLocalTransferKeepsOriginalAndSavedOutputAndOtherTasks() {
        val root = Files.createTempDirectory("continuity-delete").toFile()
        try {
            val data = ByteArray(100) { it.toByte() }
            val original = root.resolve("original.part").apply { writeBytes(data) }
            val saved = root.resolve("saved.bin").apply { writeBytes(data) }
            val receipt = ContinuityReceipt(ContinuityRange(0, 100), hash(data), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "tablet:1",
                fileName = "video.mp4", fileSize = 100, generation = 1, receipts = listOf(receipt),
                expectedSha256 = hash(data)), continuityResourceFingerprint("https://example.com/video"), "\"v1\"")
            val store = ContinuityTaskStore(root.resolve("private"), "tablet")
            store.registerOriginal(passport, original)
            store.registerOriginal(passport.copy(manifest = passport.manifest.copy(downloadId = "tablet:2")), original)
            val staged = store.prepareAssembly("tablet:1").file
            assertTrue(staged.exists())
            assertTrue(store.deleteLocalTask("tablet:1"))
            assertNull(store.load("tablet:1"))
            assertFalse(staged.exists())
            assertNotNull(store.load("tablet:2"))
            assertContentEquals(data, original.readBytes())
            assertContentEquals(data, saved.readBytes())
            assertTrue(store.deleteLocalTask("tablet:1"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun independentRecoveryUsesOnlyLocalVerifiedBytesAndPreservesSharedPlan() {
        val root = Files.createTempDirectory("continuity-independent").toFile()
        try {
            val data = ByteArray(100) { it.toByte() }
            val original = root.resolve("original.part").apply { writeBytes(data) }
            val receipt = ContinuityReceipt(ContinuityRange(0, 42), hash(data.copyOfRange(0, 42)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "tablet:1",
                fileName = "video.mp4", fileSize = 100, generation = 1, receipts = listOf(receipt)),
                continuityResourceFingerprint("https://example.com/video"), "\"v1\"")
            val store = ContinuityTaskStore(root.resolve("private"), "tablet")
            store.registerOriginal(passport, original)
            store.handoffTo("tablet:1", "phone")
            val fork = store.forkIndependent("tablet:1")
            val id = fork.passport.manifest.downloadId
            assertNotEquals("tablet:1", id)
            assertNull(fork.jointPlan)
            assertTrue(fork.freezes.isEmpty())
            assertEquals(42L, store.verifiedLocalBytes(id))
            assertEquals(42L, fork.passport.validate().downloadedBytes)
            assertEquals("phone", store.load("tablet:1")!!.jointPlan!!.devices.first().id)
            assertContentEquals(data, original.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun retireUnsharedOriginalPreservesBytesAndRejectsAllocatedTask() {
        val root = Files.createTempDirectory("continuity-retire").toFile()
        try {
            val data = ByteArray(100) { it.toByte() }
            val file = root.resolve("original.part").apply { writeBytes(data) }
            val receipt = ContinuityReceipt(ContinuityRange(0, 42), hash(data.copyOfRange(0, 42)), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "tablet:1",
                fileName = "video.mp4", fileSize = 100, generation = 1, receipts = listOf(receipt), expectedSha256 = hash(data)),
                continuityResourceFingerprint("https://example.com/video"), "\"v1\"")
            val store = ContinuityTaskStore(root, "tablet")
            store.registerOriginal(passport, file)
            store.retireUnsharedOriginal("tablet:1")
            assertNull(store.load("tablet:1"))
            assertContentEquals(data, file.readBytes())
            store.registerOriginal(passport, file)
            store.handoffTo("tablet:1", "phone")
            assertFailsWith<IllegalArgumentException> { store.retireUnsharedOriginal("tablet:1") }
            assertNotNull(store.load("tablet:1")?.jointPlan)
            assertContentEquals(data, file.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun durableImportFetchRestartManualAssemblyAndStalePassport() {
        val data = ByteArray(100) { (it * 23).toByte() }
        val a = data.copyOfRange(0, 42)
        val b = data.copyOfRange(42, 100)
        val root = Files.createTempDirectory("continuity-store").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { ex ->
            try {
                assertEquals("bytes=42-99", ex.requestHeaders.getFirst("Range"))
                ex.responseHeaders.set("Content-Range", "bytes 42-99/100")
                ex.responseHeaders.set("ETag", "\"v1\"")
                ex.sendResponseHeaders(206, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            } finally { ex.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file"
            val receipt = ContinuityReceipt(ContinuityRange(0, 42), hash(a), "tablet")
            val passport = ContinuityPassport(ContinuityManifest(downloadId = "id",
                fileName = "video.mp4", fileSize = 100, generation = 1,
                receipts = listOf(receipt), expectedSha256 = hash(data)),
                continuityResourceFingerprint(url), "\"v1\"")
            val bytes = ContinuityPassportCodec.encode(passport)
            var store = ContinuityTaskStore(root, "phone")
            assertEquals(42L, store.importPassport(bytes).passport.validate().downloadedBytes)
            assertEquals(0L, store.verifiedLocalBytes("id"))
            store = ContinuityTaskStore(root, "phone")
            assertEquals(42L, store.list().single().passport.validate().downloadedBytes)
            store.fetchNext("id", url, ContinuityRangeFetcher(OkHttpClient()))
            store = ContinuityTaskStore(root, "phone")
            assertEquals(100L, store.importPassport(bytes).passport.validate().downloadedBytes)
            assertEquals(58L, store.verifiedLocalBytes("id"))
            val target = root.resolve("output.mp4")
            assertFailsWith<IOException> { store.assemble("id", target) }
            assertFalse(target.exists())
            assertFailsWith<IOException> {
                store.receivePart("id", receipt) { ByteArrayInputStream(ByteArray(42)) }
            }
            assertEquals(58L, store.verifiedLocalBytes("id"))
            store.receivePart("id", receipt) { ByteArrayInputStream(a) }
            store = ContinuityTaskStore(root, "phone")
            assertEquals(100L, store.verifiedLocalBytes("id"))
            val result = store.assemble("id", target)
            assertTrue(result.matchesExpectedHash)
            assertContentEquals(data, target.readBytes())
            assertFailsWith<IOException> {
                store.verifySavedAssembly("id", result) { ByteArrayInputStream(ByteArray(100)) }
            }
            assertFailsWith<IOException> {
                store.verifySavedAssembly("id", result) { ByteArrayInputStream(data.copyOf(99)) }
            }
            assertEquals(null, store.load("id")?.lastAssembly)
            assertFailsWith<IllegalArgumentException> { store.recordCopiedAssembly("id", result, 99L) }
            val normalSave = store.recordCopiedAssembly("id", result, 100L)
            assertFalse(normalSave.readbackVerified)
            val record = store.verifySavedAssembly("id", result) { target.inputStream() }
            assertTrue(record.readbackVerified)
            store = ContinuityTaskStore(root, "phone")
            assertEquals(record, store.load("id")?.lastAssembly)
            assertEquals(hash(data), record.sha256)
            val next = ContinuityPassportCodec.decode(store.exportPassport("id"))
            assertEquals(2L, next.manifest.generation)
            assertFailsWith<IllegalArgumentException> {
                store.importPassport(ContinuityPassportCodec.encode(passport.copy(
                    manifest = passport.manifest.copy(generation = 3))))
            }
        } finally { server.stop(0); root.deleteRecursively() }
    }
}
