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
import java.io.IOException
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
    fun cannotRecreateStagingUntilStaleOffsetsAreDiscarded() = checkRotation(Reply.FailedCheckpoint)

    @Test
    fun unrelatedReplacementLeavesTheOriginalLinkAndPartialInPlace() = checkRotation(Reply.Unrelated)

    @Test
    fun wrongOffsetWithMatchingLengthRetainsStagedBytes() = checkRotation(Reply.WrongOffset)

    @Test
    fun changedTotalOnDataResponseRetainsStagedBytes() = checkRotation(Reply.ChangedPartTotal)

    @Test
    fun ifRangeMismatchFullBodyRetainsStagedBytes() = checkRotation(Reply.IfRangeMismatch)

    @Test
    fun unsatisfiedRangeRetainsStagedBytes() = checkRotation(Reply.Unsatisfied)

    @Test
    fun ordinaryResumeRejectsChangedPartETag() = checkRotation(Reply.ChangedPartTag, rotate = false)

    @Test
    fun ordinaryResumeRejectsChangedPartTotal() = checkRotation(Reply.ChangedPartTotal, rotate = false)

    @Test
    fun explicitByteVerificationResumesWithoutETag() = checkRotation(Reply.MissingTag, verifyReplacement = true)

    @Test
    fun explicitByteVerificationResumesDifferentResourcePath() = checkRotation(Reply.Unrelated, verifyReplacement = true)

    @Test
    fun explicitByteVerificationRejectsDifferentRetainedBytes() = checkRotation(Reply.CorruptRetained, verifyReplacement = true)

    @Test fun fullComparisonIsOptional() = checkRotation(Reply.MissingTag, verifyReplacement = true, fullCheck = true)
    @Test fun explicitOverrideDoesNotDownloadSavedBytes() = checkRotation(Reply.MissingTag, verifyReplacement = true, skipCheck = true)
    @Test fun samplesRespectSparseAndLargeOffsets() {
        val ranges = listOf(0L..99999L, 5_000_000_000L..5_000_100_000L)
        val samples = httpReplacementSamples(ranges)
        assertTrue(samples.size <= 8)
        assertTrue(samples.sumOf { it.last - it.first + 1 } <= 32768)
        assertTrue(samples.all { sample -> ranges.any { sample.first >= it.first && sample.last <= it.last } })
        assertEquals(0L,samples.first().first)
        assertEquals(ranges.last().last,samples.last().last)
        assertTrue(httpReplacementSamples(emptyList()).isEmpty())
    }
    private enum class Reply {
        Match, MissingTag, ChangedLength, ChangedPartTag, NoRange, Unrelated, MissingLocalStage, FailedCheckpoint, WrongOffset, ChangedPartTotal, IfRangeMismatch, Unsatisfied, CorruptRetained
    }

    private fun checkRotation(reply: Reply, stagePartial: Boolean = true, preferStaging: Boolean = true, rotate: Boolean = true, verifyReplacement: Boolean = false, fullCheck: Boolean = false, skipCheck: Boolean = false) = runBlocking {
        val payload = ByteArray(128 * 1024) { ((it % 251) + 1).toByte() }
        val transferred = payload.size / 2
        val expectedTag = "\"fixture-v1\""
        val folder = Files.createTempDirectory("hyperget-signed-link-").toFile()
        val bodies = CopyOnWriteArrayList<Long>()
        val validators = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/fixture.bin") { exchange ->
            try {
                if (exchange.requestURI.rawQuery != "token=new" && exchange.requestURI.rawQuery != "file=unrelated&token=new") {
                    exchange.sendResponseHeaders(403, -1)
                    return@createContext
                }
                val head = exchange.requestMethod == "HEAD"
                val probe = exchange.requestHeaders.getFirst("Range") ==
                    HttpDownloaderClient.createRangeHeader(0, 255).second
                val returned = when (reply) {
                    Reply.ChangedLength -> payload + byteArrayOf(1)
                    Reply.CorruptRetained -> payload.copyOf().apply { this[1234] = (this[1234].toInt() xor 1).toByte() }
                    else -> payload
                }
                val dataRequest = !head && !probe
                if (dataRequest) validators.add(exchange.requestHeaders.getFirst("If-Range") ?: "<missing>")
                if (dataRequest && reply == Reply.Unsatisfied) {
                    exchange.responseHeaders.add("Content-Range", "bytes */${payload.size}")
                    exchange.sendResponseHeaders(416, -1)
                    return@createContext
                }
                val range = if (reply == Reply.NoRange || (dataRequest && reply == Reply.IfRangeMismatch)) null else exchange.requestHeaders.getFirst("Range")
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
                    val advertisedStart = if (dataRequest && reply == Reply.WrongOffset) from - 1 else from
                    val advertisedEnd = if (dataRequest && reply == Reply.WrongOffset) to - 1 else to
                    val advertisedTotal = if (dataRequest && reply == Reply.ChangedPartTotal) returned.size + 1 else returned.size
                    exchange.responseHeaders.add("Content-Range", "bytes $advertisedStart-$advertisedEnd/$advertisedTotal")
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
        val lostStage = reply == Reply.MissingLocalStage || reply == Reply.FailedCheckpoint
        val item = HttpDownloadItem(
            id = 1, name = "fixture.bin", folder = folder.absolutePath,
            link = if (rotate) "$url?token=expired" else "$url?token=new", status = DownloadStatus.Paused,
            contentLength = payload.size.toLong(), serverETag = expectedTag, startTime = 1,
            usesStagedFile = if (lostStage) true else null,
            maxRetryCount = 0,
        )
        val data = MemoryDownloadListDB()
        data.add(item)
        val partsFolder = folder.resolve("parts").apply { mkdir() }
        PartListFileStorage(partsFolder, TransactionalFileSaver(Json)).setParts(
            item.id, RangedParts(listOf(RangedPart(0, payload.lastIndex.toLong(), transferred.toLong()))),
        )
        val fileSaver = if (reply == Reply.FailedCheckpoint) {
            TransactionalFileSaver(Json) { _, _ -> throw IOException("test checkpoint write failure") }
        } else TransactionalFileSaver(Json)
        val parts = PartListFileStorage(partsFolder, fileSaver)
        val published = folder.resolve(item.name)
        val staged = IncompleteFileUtil.addIncompleteIndicator(published, item.id)
        val partial = if (stagePartial) staged else published
        val stagedBytes = ByteArray(payload.size)
        payload.copyInto(stagedBytes, endIndex = transferred)
        val previousOutput = ByteArray(payload.size) { 42 }
        if (lostStage) {
            published.writeBytes(previousOutput)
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
            if (reply == Reply.Unrelated && !verifyReplacement) {
                assertFailsWith<FileChangedException.UnverifiedReplacement> {
                    manager.updateDownloadItem(item.id, null) { it.link = "$url?file=unrelated&token=new" }
                }
                assertEquals("$url?token=expired", data.getById(item.id)?.link)
                assertContentEquals(stagedBytes, partial.readBytes())
                assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
                assertTrue(bodies.isEmpty())
                return@runBlocking
            }
            if (verifyReplacement) {
                val progress = CopyOnWriteArrayList<Pair<Long, Long>>()
                val updater: (ir.amirab.downloader.downloaditem.IDownloadItem) -> Unit = {
                    it.link = if (reply == Reply.Unrelated) "$url?file=unrelated&token=new" else "$url?token=new"
                    (it as HttpDownloadItem).verifyReplacementOnEdit = true
                    it.fullReplacementCheck = fullCheck
                    it.acceptUnverifiedReplacement = skipCheck
                    it.replacementVerificationProgress = { done, total -> progress.add(done to total) }
                }
                if (reply == Reply.CorruptRetained) {
                    assertFailsWith<IOException> { manager.updateDownloadItem(item.id, null, updater) }
                    assertEquals("$url?token=expired", data.getById(item.id)?.link)
                    assertContentEquals(stagedBytes, partial.readBytes())
                    assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
                    return@runBlocking
                }
                manager.updateDownloadItem(item.id, null, updater)
                val updated = data.getById(item.id) as HttpDownloadItem
                val samples = if (skipCheck) emptyList() else if (fullCheck) listOf(0L until transferred.toLong()) else httpReplacementSamples(listOf(0L until transferred.toLong()))
                val compared = samples.sumOf { it.last - it.first + 1 }
                if (skipCheck) assertTrue(progress.isEmpty()) else {
                    assertEquals(0L to compared, progress.first())
                    assertEquals(compared to compared, progress.last())
                }
                if (!fullCheck) assertTrue(compared <= 32768)
                assertTrue(updated.requireRangeOnResume)
                assertFalse(updated.verifyReplacementOnEdit)
                assertEquals(reply != Reply.MissingTag, updated.requireStrongETagOnResume)
                assertContentEquals(stagedBytes, partial.readBytes())
                manager.resume(item.id)
                val completed = withTimeout(10_000) {
                    while (data.getById(item.id)?.status !in setOf(DownloadStatus.Completed, DownloadStatus.Error)) delay(20)
                    data.getById(item.id)?.status
                }
                assertEquals(DownloadStatus.Completed, completed)
                assertEquals(samples.map { it.first } + transferred.toLong(), bodies)
                assertContentEquals(payload, published.readBytes())
                return@runBlocking
            }
            if (rotate) manager.updateDownloadItem(item.id, null) { it.link = "$url?token=new" }
            assertEquals(rotate, (data.getById(item.id) as HttpDownloadItem).requireStrongETagOnResume)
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
                assertEquals(listOf(expectedTag), validators)
                assertContentEquals(payload, published.readBytes())
                assertFalse(staged.exists())
            } else if (reply == Reply.FailedCheckpoint) {
                assertEquals(DownloadStatus.Error, outcome)
                assertContentEquals(previousOutput, published.readBytes())
                assertFalse(staged.exists())
                assertTrue(bodies.isEmpty())
                assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
            } else {
                assertEquals(DownloadStatus.Error, outcome)
                assertFalse(published.exists())
                assertContentEquals(stagedBytes, staged.readBytes())
                assertEquals(transferred.toLong(), (parts.getParts(item.id) as RangedParts).list.single().current)
                if (reply in setOf(Reply.ChangedPartTag, Reply.WrongOffset, Reply.ChangedPartTotal)) {
                    assertEquals(listOf(transferred.toLong()), bodies)
                }
                if (reply in setOf(Reply.WrongOffset, Reply.ChangedPartTotal, Reply.IfRangeMismatch, Reply.Unsatisfied)) {
                    assertEquals(listOf(expectedTag), validators)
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
