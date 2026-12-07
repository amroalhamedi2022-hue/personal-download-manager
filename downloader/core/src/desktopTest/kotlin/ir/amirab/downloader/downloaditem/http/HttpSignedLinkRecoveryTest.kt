package ir.amirab.downloader.downloaditem.http

import com.sun.net.httpserver.HttpServer
import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.DownloadSettings
import ir.amirab.downloader.DownloaderRegistry
import ir.amirab.downloader.connection.OkHttpHttpDownloaderClient
import ir.amirab.downloader.connection.UserAgentProvider
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.proxy.AutoConfigurableProxyProvider
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.connection.proxy.SystemProxySelectorProvider
import ir.amirab.downloader.db.MemoryDownloadListDB
import ir.amirab.downloader.db.PartListFileStorage
import ir.amirab.downloader.db.TransactionalFileSaver
import ir.amirab.downloader.destination.IncompleteFileUtil
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.exception.FileChangedException
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.part.RangedParts
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import java.io.File
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

class HttpSignedLinkRecoveryTest {
    @Test
    fun matchingValidatorResumesAtPersistedOffset() = checkRotation(Reply.Match)

    @Test
    fun missingValidatorRetainsStagedBytes() = checkRotation(Reply.MissingTag)

    @Test
    fun changedLengthRetainsStagedBytes() = checkRotation(Reply.ChangedLength)

    @Test
    fun alteredPartValidatorRetainsStagedBytes() = checkRotation(Reply.ChangedPartTag)

    @Test
    fun ignoredRangeRetainsStagedBytes() = checkRotation(Reply.NoRange)

    @Test
    fun stagedDownloadSurvivesTurningTheSettingOff() = checkRotation(Reply.Match, preferStaging = false)

    @Test
    fun legacyPartialSurvivesTurningTheSettingOn() = checkRotation(Reply.Match, stagePartial = false)

    @Test
    fun missingStagedFileDoesNotReuseUnrelatedFinalBytes() = checkRotation(Reply.MissingLocalStage)

    @Test
    fun unrelatedReplacementLeavesTheOriginalLinkAndPartialInPlace() = checkRotation(Reply.Unrelated)

    private enum class Reply {
        Match, MissingTag, ChangedLength, ChangedPartTag, NoRange, Unrelated, MissingLocalStage
    }

    private fun checkRotation(reply: Reply, stagePartial: Boolean = true, preferStaging: Boolean = true) = runBlocking {
        val payload = ByteArray(128 * 1024) { ((it % 251) + 1).toByte() }
        val transferred = payload.size / 2
        val expectedTag = "\"fixture-v1\""
        val folder = Files.createTempDirectory("hyperget-signed-link-").toFile()
        val bodies = CopyOnWriteArrayList<Long>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/fixture.bin") { exchange ->
            try {
                if (exchange.requestURI.rawQuery != "token=new") {
                    exchange.sendResponseHeaders(403, -1)
                    return@createContext
                }
                val head = exchange.requestMethod == "HEAD"
                val probe = exchange.requestHeaders.getFirst("Range") ==
                    HttpDownloaderClient.createRangeHeader(0, 255).second
                val returned = if (reply == Reply.ChangedLength) payload + byteArrayOf(1) else payload
                val range = if (reply == Reply.NoRange) null else exchange.requestHeaders.getFirst("Range")
                val from = range?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                val to = range?.substringAfter('-')?.toIntOrNull() ?: returned.lastIndex
                val byteCount = to - from + 1
                exchange.responseHeaders.add("Content-Type", "application/octet-stream")
                exchange.responseHeaders.add("Content-Length", byteCount.toString())
                if (reply != Reply.MissingTag) {
                    val responseTag = if (reply == Reply.ChangedPartTag && !head && !probe) "\"fixture-v2\"" else expectedTag
                    exchange.responseHeaders.add("ETag", responseTag)
                }
                if (range != null) {
                    exchange.responseHeaders.add("Accept-Ranges", "bytes")
                    exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${returned.size}")
                }
                if (!head && !probe) bodies.add(from.toLong())
                exchange.sendResponseHeaders(if (range == null) 200 else 206, if (head) -1 else byteCount.toLong())
                if (!head) exchange.responseBody.write(returned, from, byteCount)
            } finally {
                exchange.close()
            }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/fixture.bin"
        val item = HttpDownloadItem(
            id = 1, name = "fixture.bin", folder = folder.absolutePath,
            link = "$url?token=expired", status = DownloadStatus.Paused,
            contentLength = payload.size.toLong(), serverETag = expectedTag, startTime = 1,
            usesStagedFile = true.takeIf { reply == Reply.MissingLocalStage },
        )
        val data = MemoryDownloadListDB()
        data.add(item)
        val partsFolder = folder.resolve("parts").apply { mkdir() }
        PartListFileStorage(partsFolder, TransactionalFileSaver(Json)).setParts(
            item.id, RangedParts(listOf(RangedPart(0, payload.lastIndex.toLong(), transferred.toLong()))),
        )
        val parts = PartListFileStorage(partsFolder, TransactionalFileSaver(Json))
        val published = folder.resolve(item.name)
        val staged = IncompleteFileUtil.addIncompleteIndicator(published, item.id)
        val partial = if (stagePartial) staged else published
        val stagedBytes = ByteArray(payload.size)
        payload.copyInto(stagedBytes, endIndex = transferred)
        if (reply == Reply.MissingLocalStage) {
            published.writeBytes(ByteArray(payload.size) { 42 })
        } else {
            partial.writeBytes(stagedBytes)
        }

        val client = OkHttpHttpDownloaderClient(
            okHttpClient = OkHttpClient(),
            customUserAgentProvider = object : UserAgentProvider {
                override fun getUserAgent() = "HyperGet signed link test"
            },
            proxyStrategyProvider = object : ProxyStrategyProvider {
                override fun getProxyStrategyFor(url: String) = ProxyStrategy.Direct
            },
            systemProxySelectorProvider = object : SystemProxySelectorProvider {
                override fun getSystemProxySelector(): ProxySelector? = null
            },
            autoConfigurableProxyProvider = AutoConfigurableProxyProvider.NoOp(),
        )
        val manager = DownloadManager(
            dlListDb = data,
            partListDb = parts,
            settings = DownloadSettings(defaultThreadCount = 1, appendExtensionToIncompleteDownloads = preferStaging),
            emptyFileCreator = EmptyFileCreator(
                diskStat = object : IDiskStat {
                    override fun getRemainingSpace(path: File) = Long.MAX_VALUE
                },
                useSparseFile = { false },
            ),
            downloaderRegistry = DownloaderRegistry().apply { add(HttpDownloader(lazyOf(client))) },
            downloadDataFolder = folder,
        )
        try {
            manager.boot()
            if (reply == Reply.Unrelated) {
                assertFailsWith<FileChangedException.UnverifiedReplacement> {
                    manager.updateDownloadItem(item.id, null) { it.link = "$url?file=unrelated&token=new" }
                }
                assertEquals("$url?token=expired", data.getById(item.id)?.link)
                assertContentEquals(stagedBytes, partial.readBytes())
                assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
                assertTrue(bodies.isEmpty())
                return@runBlocking
            }
            manager.updateDownloadItem(item.id, null) { it.link = "$url?token=new" }
            assertTrue((data.getById(item.id) as HttpDownloadItem).requireStrongETagOnResume)
            manager.resume(item.id)
            val outcome = withTimeout(10_000) {
                var current = data.getById(item.id)?.status
                while (current != DownloadStatus.Completed && current != DownloadStatus.Error) {
                    delay(20)
                    current = data.getById(item.id)?.status
                }
                current
            }
            if (reply == Reply.Match || reply == Reply.MissingLocalStage) {
                assertEquals(DownloadStatus.Completed, outcome)
                val expectedOffset = if (reply == Reply.MissingLocalStage) 0L else transferred.toLong()
                assertEquals(listOf(expectedOffset), bodies)
                assertContentEquals(payload, published.readBytes())
                assertFalse(staged.exists())
            } else {
                assertEquals(DownloadStatus.Error, outcome)
                assertFalse(published.exists())
                assertContentEquals(stagedBytes, staged.readBytes())
                assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
                if (reply == Reply.ChangedPartTag) {
                    assertEquals(listOf(transferred.toLong()), bodies)
                }
            }
        } finally {
            manager.downloadJobs.forEach { it.close() }
            manager.scope.cancel()
            server.stop(0)
            folder.deleteRecursively()
        }
    }
}
