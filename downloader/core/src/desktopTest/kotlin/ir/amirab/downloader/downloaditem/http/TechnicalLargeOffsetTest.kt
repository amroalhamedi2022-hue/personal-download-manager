package ir.amirab.downloader.downloaditem.http

import com.sun.net.httpserver.HttpServer
import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.DownloadSettings
import ir.amirab.downloader.DownloaderRegistry
import ir.amirab.downloader.connection.OkHttpHttpDownloaderClient
import ir.amirab.downloader.connection.UserAgentProvider
import ir.amirab.downloader.connection.proxy.AutoConfigurableProxyProvider
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.connection.proxy.SystemProxySelectorProvider
import ir.amirab.downloader.db.MemoryDownloadListDB
import ir.amirab.downloader.db.PartListFileStorage
import ir.amirab.downloader.db.TransactionalFileSaver
import ir.amirab.downloader.destination.IncompleteFileUtil
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.part.RangedParts
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

class TechnicalLargeOffsetTest {
    @Test
    fun resumeRealHttpAcrossFourGiBBoundary() = runBlocking {
        // Sparse staged prefix tests actual 64-bit file offsets without downloading 4 GiB in every CI run.
        val offset = (1L shl 32) + 17
        val tail = ByteArray(64 * 1024) { (it % 251).toByte() }
        val total = offset + tail.size
        val tag = "\"large-v1\""
        val folder = Files.createTempDirectory("hyperget-large-offset-").toFile()
        val requests = CopyOnWriteArrayList<Pair<Long, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/large.bin") { exchange ->
            try {
                val range = exchange.requestHeaders.getFirst("Range")
                val from = range?.substringAfter("bytes=")?.substringBefore('-')?.toLongOrNull()
                val to = range?.substringAfter('-')?.toLongOrNull() ?: (total - 1)
                if (from == null || from < 0 || to >= total || to < from ||
                    to - from >= tail.size || (from != 0L && from != offset)) {
                    exchange.sendResponseHeaders(416, -1)
                    return@createContext
                }
                if (from != 0L) requests.add(from to exchange.requestHeaders.getFirst("If-Range"))
                exchange.responseHeaders.add("Content-Type", "application/octet-stream")
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("ETag", tag)
                exchange.responseHeaders.add("Content-Range", "bytes $from-$to/$total")
                val count = (to - from + 1).toInt()
                exchange.sendResponseHeaders(206, count.toLong())
                exchange.responseBody.write(if (from == 0L) ByteArray(count) else tail.copyOf(count))
            } finally {
                exchange.close()
            }
        }
        server.start()
        val item = HttpDownloadItem(
            id = 1, name = "large.bin", folder = folder.absolutePath,
            link = "http://127.0.0.1:${server.address.port}/large.bin", status = DownloadStatus.Paused,
            contentLength = total, serverETag = tag, startTime = 1,
            usesStagedFile = true, maxRetryCount = 0,
        )
        val data = MemoryDownloadListDB()
        data.add(item)
        val partsFolder = folder.resolve("parts").apply { mkdir() }
        PartListFileStorage(partsFolder, TransactionalFileSaver(Json)).setParts(
            item.id, RangedParts(listOf(RangedPart(0, total - 1, offset))),
        )
        val published = folder.resolve(item.name)
        val staged = IncompleteFileUtil.addIncompleteIndicator(published, item.id)
        RandomAccessFile(staged, "rw").use {
            it.setLength(total)
            it.seek(offset - 1)
            it.write(123)
        }
        val client = OkHttpHttpDownloaderClient(
            okHttpClient = OkHttpClient(),
            customUserAgentProvider = object : UserAgentProvider { override fun getUserAgent() = "HyperGet large test" },
            proxyStrategyProvider = object : ProxyStrategyProvider { override fun getProxyStrategyFor(url: String) = ProxyStrategy.Direct },
            systemProxySelectorProvider = object : SystemProxySelectorProvider { override fun getSystemProxySelector(): ProxySelector? = null },
            autoConfigurableProxyProvider = AutoConfigurableProxyProvider.NoOp(),
        )
        val manager = DownloadManager(
            dlListDb = data,
            partListDb = PartListFileStorage(partsFolder, TransactionalFileSaver(Json)),
            settings = DownloadSettings(defaultThreadCount = 1, appendExtensionToIncompleteDownloads = true),
            emptyFileCreator = EmptyFileCreator(object : IDiskStat {
                override fun getRemainingSpace(path: File) = Long.MAX_VALUE
            }, useSparseFile = { false }),
            downloaderRegistry = DownloaderRegistry().apply { add(HttpDownloader(lazyOf(client))) },
            downloadDataFolder = folder,
        )
        try {
            manager.boot()
            manager.resume(item.id)
            val outcome = withTimeout(30_000) {
                var status = data.getById(item.id)?.status
                while (status != DownloadStatus.Completed && status != DownloadStatus.Error) {
                    delay(20)
                    status = data.getById(item.id)?.status
                }
                status
            }
            assertEquals(DownloadStatus.Completed, outcome)
            assertEquals(listOf(offset to tag), requests.toList())
            assertEquals(total, published.length())
            assertFalse(staged.exists())
            RandomAccessFile(published, "r").use {
                it.seek(offset - 1)
                assertEquals(123, it.read())
                val actual = ByteArray(tail.size)
                it.readFully(actual)
                assertContentEquals(tail, actual)
            }
        } finally {
            manager.downloadJobs.forEach { it.close() }
            manager.scope.cancel()
            server.stop(0)
            folder.deleteRecursively()
        }
    }
}
