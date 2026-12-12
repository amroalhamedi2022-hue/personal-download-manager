package ir.amirab.downloader.part

import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.http.isHttpPartResponseAligned
import ir.amirab.downloader.downloaditem.http.validateRemoteFileIdentity
import ir.amirab.downloader.exception.ServerPartIsNotTheSameAsWeExpectException
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import ir.amirab.downloader.utils.hostlimits.HostLimitRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import okio.*


/**
 * @param strictMode
 *  `false` - this is not the purpose of its app, so we don't strict here
 *
 *  download part without checking for length validation
 *  this is where we want to only copy data arrived from server
 *  for example, a web page link that maybe get us different response length
 *  we only need to download it no matter what is inside
 *
 *  `true` - main purpose of this class
 *
 *  validate download size before trying to write to the filesystem
 */
class HttpPartDownloader(
    val credentials: IHttpDownloadCredentials,
    getDestWriter: () -> DestWriter,
    part: RangedPart,
    val client: HttpDownloaderClient,
    val speedLimiters: List<SpeedLimiter>,
    val strictMode: Boolean,
    partSplitLock: Any,
    minPartProvider: MinPartSizeProvider,
    private val hostLimitRegistry: HostLimitRegistry? = null,
) : PartDownloader<RangedPart>(
    part = part,
    getDestWriter = getDestWriter
) {


    private suspend fun establishConnection(
        from: Long,
        to: Long?,
    ): Connection<HttpResponseInfo> {
        val hostPermit = hostLimitRegistry?.acquireForUrl(credentials.link)
        var openedConnection: Connection<HttpResponseInfo>? = null
        try {
            val connect = client.connect(credentials, from, to)
            openedConnection = connect
            // A rejected nonzero range cannot safely fall back to a full body.
            if (strictMode && from > 0 && connect.responseInfo.statusCode == 416) {
                throw ServerPartIsNotTheSameAsWeExpectException(
                    start = from, end = to, expectedLength = null,
                    actualLength = connect.contentLength, critical = true,
                )
            }
            // make sure this is a 2xx response
            kotlin.runCatching {
                connect.responseInfo.expectSuccess()
            }
                .onFailure {
                    // close connection before throwing exception
                    kotlin.runCatching {
                        connect.close()
                    }
                }
                .getOrThrow()
            val limitedSource = chainSpeedLimiters(
                connect.source,
                speedLimiters,
                hostPermit?.speedLimiter,
            )
            val source = hostPermit?.releaseWhenClosed(limitedSource) ?: limitedSource
            return connect.copy(source = source)
        } catch (failure: Throwable) {
            kotlin.runCatching { openedConnection?.close() }
            hostPermit?.close()
            throw failure
        }
    }

    override fun onFinish() {
        synchronized(partSplitSupport) {
            if (part.isBlind) {
                part.setBlindAsCompleted()
            }
        }
        super.onFinish()
    }

    private val partSplitSupport = PartSplitSupport(
        part = part,
        partEndLock = partSplitLock,
        minPartSizeProvider = minPartProvider,
    )

    //this method is invoked only in one thread for every instance
    override fun howMuchCanRead(maxAllowed: Long): Long {
        return partSplitSupport.howMuchCanRead(
            expandToBufferSize = maxAllowed,
            tryToExtendSafeZone = true
        )
    }

    fun canBeSplit(): Boolean {
        return partSplitSupport.canSplit()
    }

    override suspend fun connectAndVerify(): Connection<HttpResponseInfo> {
        //        thisLogger().info("going to copy data to destination")
        //we copy part because maybe part::to property will change during part split,
        //so we make backup of current part to validate http response
        val partCopy = part.copy()
        val conn = establishConnection(partCopy.current, partCopy.to)
//        thisLogger().info("connection established")
        if (stop || !currentCoroutineContext().isActive) {
            conn.close()
            throw CancellationException()
        }
        val contentLength = conn.contentLength.let {
            if (it == -1L) {
                //in case of no end is come from headers
                null
            } else {
                it
            }
        }
        // A same-length response can still be for the wrong offset. Check
        // before the writer receives any bytes, regardless of length equality.
        if (strictMode && !isHttpPartResponseAligned(partCopy.current,
                conn.responseInfo.statusCode, conn.responseInfo.contentRange?.range, contentLength)) {
            conn.close()
            throw ServerPartIsNotTheSameAsWeExpectException(
                start = partCopy.current, end = partCopy.to,
                expectedLength = partCopy.remainingLength, actualLength = contentLength,
                critical = partCopy.current > 0L)
        }
        val item = credentials as? HttpDownloadItem
        if (strictMode && item?.requireRangeOnResume == true && !conn.responseInfo.resumeSupport) {
            conn.close()
            throw ServerPartIsNotTheSameAsWeExpectException(
                start = partCopy.current, end = partCopy.to,
                expectedLength = partCopy.remainingLength, actualLength = contentLength, critical = true)
        }
        if (strictMode && item != null && (item.requireStrongETagOnResume || item.requireRangeOnResume ||
                (item.contentLength >= 0 && conn.responseInfo.totalLength != null))) {
            try {
                validateRemoteFileIdentity(item.contentLength, item.serverETag,
                    conn.responseInfo.totalLength, conn.responseInfo.etag, requireStrongETag = item.requireStrongETagOnResume)
            } catch (failure: Exception) {
                conn.close()
                throw failure
            }
        }
        if (contentLength != partCopy.remainingLength) {
            var throwServerPartIsNotTheSameAsWeExpectException: Boolean
            if (strictMode) {
                throwServerPartIsNotTheSameAsWeExpectException = true
                // allow pass through if the request range start and response range start are the same
                conn.responseInfo.contentRange?.range?.let { range ->
                    if (range.first == partCopy.current) {
                        // if I request from 1..10 then I expect that server give me 1-X the X is not important
                        // but the start should be the same as requested otherwise we can't trust the server response
                        // X may be smaller/bigger than our requested range however we download it as much as we want if it wasn't enough we re request again later
                        throwServerPartIsNotTheSameAsWeExpectException = false
                    }
                }
            } else {
                // Blind/non-resumable HTML bodies may advertise Content-Length
                // despite the absence of an expected range length.
                throwServerPartIsNotTheSameAsWeExpectException = false
            }
            val serverPartIsNotTheSameAsWeExpectException = ServerPartIsNotTheSameAsWeExpectException(
                start = partCopy.current,
                end = partCopy.to,
                expectedLength = partCopy.remainingLength,
                actualLength = contentLength
            )
            if (throwServerPartIsNotTheSameAsWeExpectException) {
                conn.close()
                throw serverPartIsNotTheSameAsWeExpectException
            } else if (strictMode) {
                println("WARNING: ${serverPartIsNotTheSameAsWeExpectException.message}")
            }
        }
        return conn
    }


    //should be sync with part split lock
    fun splitPart(): RangedPart? {
        return partSplitSupport.splitPart()
    }

}

/**
 * Preserve the existing outermost host limiter ordering, without allocating
 * an intermediate per-connection list for every parallel HTTP range request.
 */
internal fun chainSpeedLimiters(
    source: Source,
    jobLimiters: List<SpeedLimiter>,
    hostLimiter: SpeedLimiter?,
): Source {
    var limited = source
    for (limiter in jobLimiters) limited = limiter.source(limited)
    return hostLimiter?.source(limited) ?: limited
}
