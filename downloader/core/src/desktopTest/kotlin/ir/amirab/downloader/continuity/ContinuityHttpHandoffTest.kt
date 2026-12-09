package ir.amirab.downloader.continuity

import com.sun.net.httpserver.HttpServer
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.part.RangedParts
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class ContinuityHttpHandoffTest {
    private fun digest(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).continuityHex()

    @Test
    fun realHttpMissingRangesAndRotatedLinkThenVerifiedAssembly() {
        val data = ByteArray(100) { (it * 17).toByte() }
        val dir = Files.createTempDirectory("hg-handoff").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val mode = java.util.concurrent.atomic.AtomicInteger(0)
        server.createContext("/file") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            seen.add(range ?: "none")
            try {
                val bounds = range.removePrefix("bytes=").split("-").map { it.toInt() }
                val start = bounds[0]
                val end = bounds[1]
                val payload = data.copyOfRange(start, end + 1)
                exchange.responseHeaders.set("ETag", if (mode.get() == 2) "\"changed\"" else "\"v1\"")
                exchange.responseHeaders.set("Content-Range", "bytes $start-$end/100")
                exchange.sendResponseHeaders(if (mode.get() == 1) 200 else 206, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            } finally { exchange.close() }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/file?token=old"
            val newUrl = url.replace("old", "new")
            val item = HttpDownloadItem(link = url, id = 7, folder = dir.path,
                name = "local.bin", status = DownloadStatus.Paused,
                contentLength = 100, serverETag = "\"v1\"", usesStagedFile = false)
            val original = dir.resolve(item.name)
            val partial = ByteArray(100)
            data.copyInto(partial, 0, 0, 20)
            data.copyInto(partial, 60, 60, 82)
            original.writeBytes(partial)
            val parts = RangedParts(listOf(RangedPart(0, 59, 20), RangedPart(60, 99, 82)))
            val snapshot = ContinuitySnapshot.capture(item, parts, "golden", "tablet", 1, digest(data))
            val encoded = ContinuityPassportCodec.encode(snapshot)
            assertFalse(encoded.decodeToString().contains("token=old"))
            val passport = ContinuityPassportCodec.decode(encoded)
            assertEquals(42L, passport.validate().downloadedBytes)
            assertTrue(passport.acceptsLocation(newUrl))
            assertFalse(passport.acceptsLocation(newUrl + "&variant=other"))
            val fetcher = ContinuityRangeFetcher(OkHttpClient())
            val received = mutableMapOf<ContinuityRange, java.io.File>()
            val missing = passport.validate().missing()
            for (badMode in 1..2) {
                mode.set(badMode)
                val rejected = dir.resolve("bad-$badMode")
                assertFailsWith<IOException> {
                    fetcher.fetch(passport, newUrl, missing.first(), "phone", rejected)
                }
                assertFalse(rejected.exists())
            }
            mode.set(0)
            seen.clear()
            val receipts = missing.mapIndexed { i, range ->
                val target = dir.resolve("phone-$i")
                fetcher.fetch(passport, newUrl, range, "phone", target).also { received[range] = target }
            }
            assertEquals(listOf("bytes=20-59", "bytes=82-99"), seen.toList())
            val complete = passport.manifest.copy(receipts = passport.manifest.receipts + receipts)
            val result = dir.resolve("final.bin")
            val verified = ContinuityAssembler.assemble(complete, result) { receipt ->
                if (receipt.deviceId == "phone") received.getValue(receipt.range).inputStream()
                else ByteArrayInputStream(partial.copyOfRange(receipt.range.start.toInt(),
                    receipt.range.endExclusive.toInt()))
            }
            assertTrue(verified.matchesExpectedHash)
            assertContentEquals(data, result.readBytes())
            assertContentEquals(partial, original.readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }
}
