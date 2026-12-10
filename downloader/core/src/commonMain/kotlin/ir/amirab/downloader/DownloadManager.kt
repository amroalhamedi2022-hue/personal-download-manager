package ir.amirab.downloader

import arrow.core.Some
import ir.amirab.downloader.db.IDownloadListDb
import ir.amirab.downloader.db.IDownloadPartListDb
import ir.amirab.downloader.downloaditem.*
import ir.amirab.downloader.downloaditem.contexts.DuplicateRemoval
import ir.amirab.downloader.downloaditem.contexts.RemovedBy
import ir.amirab.downloader.downloaditem.contexts.StoppedBy
import ir.amirab.downloader.downloaditem.contexts.ResumedBy
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.utils.DuplicateFilterByPath
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.FileNameUtil
import ir.amirab.downloader.utils.OnDuplicateStrategy.*
import ir.amirab.util.FileNameValidator
import ir.amirab.util.PathValidator
import ir.amirab.util.suspendGuardedEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import ir.amirab.downloader.utils.hostlimits.HostLimitRegistry
import ir.amirab.downloader.utils.hostlimits.HostLimits
import java.io.File

internal fun isContinuityProtected(item: IDownloadItem?): Boolean =
    (item as? ir.amirab.downloader.downloaditem.http.HttpDownloadItem)?.continuityProtectionId != null

class ContinuityProtectedDownloadException : IllegalStateException(
    "This download contains retained Continuity parts. Manage it from Continuity or Assembly.")

internal fun requireContinuityUnprotected(item: IDownloadItem?) {
    if (isContinuityProtected(item)) throw ContinuityProtectedDownloadException()
}

internal fun <T> countActiveJobs(items: List<T>, statusOf: (T) -> DownloadJobStatus): Int =
    items.count { statusOf(it) is DownloadJobStatus.IsActive }

internal fun shouldDeleteDownloadOutput(
    status: DownloadStatus,
    removeCompletedFile: Boolean,
): Boolean = status != DownloadStatus.Completed || removeCompletedFile

/** Replacing pause/resume command context must discard previous opposite actor. */
internal fun contextForLifecyclePause(
    previous: DownloadItemContext,
    command: DownloadItemContext,
): DownloadItemContext = previous.minusKey(StoppedBy).minusKey(ResumedBy) + command

internal fun contextForLifecycleResume(
    previous: DownloadItemContext,
    command: DownloadItemContext,
): DownloadItemContext = previous.minusKey(StoppedBy).minusKey(ResumedBy) + command

internal fun pendingDownloadsToBoot(
    items: List<IDownloadItem>,
): List<IDownloadItem> = items
    .asSequence()
    .filter { it.status != DownloadStatus.Completed }
    // Storage must never turn one persisted task into multiple live jobs after restart.
    .distinctBy { it.id }
    .toList()

/**
 * Stop All must include pending retries and every active lifecycle phase, rather
 * than only the Downloading status. A persisted retry clock also counts even
 * when the in-memory status has not yet transitioned after startup.
 */
internal fun shouldStopOnStopAll(
    status: DownloadJobStatus,
    retryAt: Long?,
): Boolean = status is DownloadJobStatus.IsActive || retryAt != null

class DownloadManager(
    val dlListDb: IDownloadListDb,
    val partListDb: IDownloadPartListDb,
    val settings: DownloadSettings,
    val emptyFileCreator: EmptyFileCreator,
    private val downloaderRegistry: DownloaderRegistry,
    val downloadDataFolder: File
) : DownloadManagerMinimalControl {

    val scope = CoroutineScope(SupervisorJob())

    private val bootGuard = suspendGuardedEntry()
    suspend fun awaitBoot() {
        bootGuard.awaitDone()
    }

    //make ready to resume download
    suspend fun boot() {
        bootGuard.action {
            createJobForPendingDownloads()
        }
    }

    private val contextContainer = ContextProvider()

    private suspend fun createJobForPendingDownloads() {
        pendingDownloadsToBoot(dlListDb.getAll())
            .forEach {
                createJob(it).also { job ->
                    job.boot()
                    if (!isContinuityProtected(job.downloadItem)) job.restoreInterruptedRetry()
                }
            }
    }

    // All registry mutations share the lifecycle registry lock. Rebuild the
    // read-only ordered snapshot lazily instead of copying it on every insert.
    private val jobsById = linkedMapOf<Long, DownloadJob>()
    private var jobsSnapshot: List<DownloadJob>? = emptyList()
    val downloadJobs: List<DownloadJob>
        get() = synchronized(jobModificationLock) {
            jobsSnapshot ?: jobsById.values.toList().also { jobsSnapshot = it }
        }

    private val dbAddSync = Mutex()

    suspend fun addDownload(
        props: NewDownloadItemProps
    ): Long {
        val newItem = props.downloadItem
        val onDuplicateStrategy = props.onDuplicateStrategy
        val context = props.context
        val extraConfig = props.extraConfig
        newItem.validateItem()
        require(PathValidator.isValidPath(newItem.folder)) { "folder of new download is not valid: ${newItem.folder}" }
        require(PathValidator.canWriteToThisPath(newItem.folder)) { "can't write to this new download's folder: ${newItem.folder}" }
        require(FileNameValidator.isValidFileName(newItem.name)) { "name of new download is not valid: ${newItem.name}" }
//        thisLogger().info("adding download")
        val job = dbAddSync.withLock {
            val allDownloads = dlListDb.getAll()
            val duplicateFinder = DuplicateFilterByPath(File(newItem.folder, newItem.name))
            val foundItems = allDownloads.filter(duplicateFinder::isDuplicate)
            var removedItems = emptyList<IDownloadItem>()
            if (foundItems.isNotEmpty()) {
                when (onDuplicateStrategy) {
                    AddNumbered -> {
                        //we do nothing here instead we increment file name after all if necessary
                    }

                    OverrideDownload -> {
                        foundItems.forEach {
                            deleteDownload(it.id, { true }, RemovedBy(DuplicateRemoval))
                        }
                        removedItems = foundItems
                    }

                    Abort -> {
                        error("Aborting add download that already exists")
                    }
                }
            }

            val name = FileNameUtil.numberedIfExists(
                File(newItem.folder, newItem.name)
            ).first { candidateNewFile ->
                val withSameDestination = allDownloads
                    .filter { it !in removedItems }
                    .find {
                        it.name == candidateNewFile.name && it.folder == candidateNewFile.parent
                    }
                withSameDestination == null
            }.name

            val id = dlListDb.getLastId() + 1
            val dateAdded = newItem.dateAdded
                .takeIf { it != 0L }
                ?: System.currentTimeMillis()

            val downloadItem = newItem.copy(
                id = Some(id),
                name = Some(name),
                dateAdded = Some(dateAdded),
                startTime = Some(null),
                completeTime = Some(null),
                status = Some(DownloadStatus.Added)
            )
            dlListDb.add(downloadItem)
            createJob(downloadItem)
                .apply { boot() }
                .apply {
                    extraConfig?.let {
                        extraConfigsReceived(it)
                    }
                }
        }
        contextContainer.setContext(job.id, context)
        onDownloadAdded(job.downloadItem)
//        thisLogger().info("this download added $downloadItem")
//        println("download created ${job.id}")
        return job.id
    }

    private val jobModificationLock = Any()
    private val jobLifecycleLocks = mutableMapOf<Long, Mutex>()
    private fun jobLifecycleLock(id: Long): Mutex = synchronized(jobModificationLock) {
        jobLifecycleLocks.getOrPut(id) { Mutex() }
    }

    private suspend fun <T> withJobLifecycleLock(id: Long, block: suspend () -> T): T =
        jobLifecycleLock(id).withLock { block() }

    // Job lookup+creation must be atomic across concurrent Resume/Reset calls.
    private fun createJob(downloadItem: IDownloadItem): DownloadJob =
        synchronized(jobModificationLock) {
            jobsById[downloadItem.id]
                ?: downloaderRegistry.createJob(downloadItem, this).also { job ->
                    jobsById[job.id] = job
                    jobsSnapshot = null
                }
        }

    suspend fun deleteDownload(
        id: Long,
        alsoRemoveFile: (IDownloadItem) -> Boolean,
        context: DownloadItemContext = EmptyContext,
    ) = withJobLifecycleLock(id) {
        val itemToDelete = dlListDb.getById(id) ?: return@withJobLifecycleLock
        requireContinuityUnprotected(getDownloadJob(id)?.downloadItem ?: itemToDelete)
        requireContinuityUnprotected(itemToDelete)
        // Decide from the persisted state before booting/pausing a job. A normal
        // pause changes the mutable item status to Paused; using that mutated
        // status would delete a completed output even when the user chose to
        // remove only its history entry.
        val originalStatus = itemToDelete.status
        val removeOutputFile = shouldDeleteDownloadOutput(
            status = originalStatus,
            removeCompletedFile = originalStatus == DownloadStatus.Completed &&
                alsoRemoveFile(itemToDelete),
        )
        val job = getDownloadJob(id) ?: createJob(itemToDelete).apply { boot() }
        // Do not call manager.pause() here: it would re-acquire this item's lock.
        contextContainer.updateContext(id) { it + context }
        if (originalStatus != DownloadStatus.Completed) {
            // Deletion is fail-closed: never remove files or persisted state if
            // the active worker could not be stopped and joined successfully.
            job.pause()
        }
        job.downloadRemoved(removeOutputFile = removeOutputFile)
        deleteJob(job.id)
        dlListDb.remove(itemToDelete)
        partListDb.removeParts(id)
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobRemoved(itemToDelete, contextContainer.getContext(id))
        )
        contextContainer.removeContext(id)
    }

    private fun deleteJob(
        id: Long,
    ) {
        synchronized(jobModificationLock) {
            jobsById[id]?.let {
                it.close()
                jobsById.remove(id)
                jobsSnapshot = null
            }
        }
    }

    suspend fun pause(id: Long, context: DownloadItemContext = EmptyContext) {
        withJobLifecycleLock(id) {
            val job = getDownloadJob(id) ?: return@withJobLifecycleLock
            contextContainer.updateContext(id) { contextForLifecyclePause(it, context) }
            job.pause()
        }
    }

    /**
     * Export metadata from the real HTTP job after stopping its writers.
     * The lifecycle lock prevents manager resume/reset/delete during hashing.
     * If checkpoint persistence failed, refuse to export the newer offsets.
     * Registering a retained source locks the ordinary job before the passport is returned.
     * Export without a registration callback remains a read-only snapshot.
     */
    suspend fun exportContinuityPassport(
        id: Long,
        continuityId: String,
        deviceId: String,
        generation: Long,
        expectedSha256: String? = null,
        onCaptured: ((ir.amirab.downloader.continuity.ContinuityPassport, File) -> Unit)? = null,
    ): ByteArray = withJobLifecycleLock(id) {
        val job = getDownloadJob(id) as? ir.amirab.downloader.downloaditem.http.HttpDownloadJob
            ?: error("An existing HTTP job is required")
        require(job.downloadItem.status != DownloadStatus.Completed)
        require(job.downloadItem.continuityProtectionId == null ||
            job.downloadItem.continuityProtectionId == continuityId)
        job.pause()
        val saved = partListDb.getParts(id) as? ir.amirab.downloader.part.RangedParts
            ?: error("No durable range checkpoint")
        require(saved.list == job.getParts().map { it.copy() }) {
            "Unable to persist the latest download checkpoint"
        }
        val item = job.downloadItem.copy()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val passport = ir.amirab.downloader.continuity.ContinuitySnapshot.capture(
                item, saved, continuityId, deviceId, generation, expectedSha256,
            )
            val encoded = ir.amirab.downloader.continuity.ContinuityPassportCodec.encode(passport)
            val output = calculateOutputFile(item)
            val source = if (item.usesStagedFile == true)
                ir.amirab.downloader.destination.IncompleteFileUtil.addIncompleteIndicator(output, id) else output
            if (onCaptured != null) {
                // Lock first: failure/crash between storage registration and export
                // may require explicit recovery, but must never allow deleting the source.
                job.downloadItem.continuityProtectionId = continuityId
                dlListDb.update(job.downloadItem.copy())
                onCaptured.invoke(passport, source)
            }
            encoded
        }
    }

    /** Explicit release only. Does not erase parts or modify Continuity receipts.
     * The caller must warn that other devices may depend on the retained bytes.
     */
    suspend fun releaseContinuityProtection(id: Long, continuityId: String) = withJobLifecycleLock(id) {
        val persisted = dlListDb.getById(id) as? ir.amirab.downloader.downloaditem.http.HttpDownloadItem
            ?: return@withJobLifecycleLock
        val live = getDownloadJob(id)?.downloadItem as? ir.amirab.downloader.downloaditem.http.HttpDownloadItem
        require(persisted.continuityProtectionId == null || persisted.continuityProtectionId == continuityId)
        require(live?.continuityProtectionId == null || live.continuityProtectionId == continuityId)
        dlListDb.update(persisted.copy(continuityProtectionId = null))
        live?.continuityProtectionId = null
        onDownloadItemChange(live ?: persisted.copy(continuityProtectionId = null))
    }

    suspend fun resume(id: Long, context: DownloadItemContext = EmptyContext) {
        if (!beginStartCommand()) return
        try {
            withJobLifecycleLock(id) {
                val job = getDownloadJob(id) ?: dlListDb.getById(id)?.let { createJob(it) }
                job?.let {
                    if (isContinuityProtected(it.downloadItem) || isContinuityProtected(dlListDb.getById(id))) return@withJobLifecycleLock
                    contextContainer.updateContext(id) { contextForLifecycleResume(it, context) }
                    // A persisted retry should use its original countdown, not start a new job.
                    if (it.downloadItem.retryAt != null) it.restoreInterruptedRetry()
                    else it.resume()
                }
            }
        } finally {
            endStartCommand()
        }
    }

    suspend fun reset(id: Long, context: DownloadItemContext = EmptyContext) {
        withJobLifecycleLock(id) {
            val job = getDownloadJob(id) ?: dlListDb.getById(id)?.let { createJob(it) }
            job?.let {
                requireContinuityUnprotected(it.downloadItem)
                requireContinuityUnprotected(dlListDb.getById(id))
                contextContainer.updateContext(id) { it + context }
                it.reset()
            }
        }
    }

    private fun getDownloadJob(id: Long): DownloadJob? {
//        thisLogger().info("finding job for $id")
        return synchronized(jobModificationLock) {
            jobsById[id]
        }.also {
            if (it == null) {
//                thisLogger().info("there is no job for dl_$id")
            } else {
//                thisLogger().info("job found for dl_$id")
            }
        }
    }

    suspend fun getDownloadList(): List<IDownloadItem> {
        return dlListDb.getAll()
    }

    fun onDownloadResuming(downloadItem: IDownloadItem) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobStarting(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadResumed(downloadItem: IDownloadItem) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobStarted(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadAdded(downloadItem: IDownloadItem) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobAdded(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadCanceled(downloadItem: IDownloadItem, throwable: Throwable) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobCanceled(
                downloadItem,
                contextContainer.getContext(downloadItem.id), throwable
            )
        )
    }

    fun onDownloadFinished(downloadItem: IDownloadItem) {
        scope.launch {
            // Completion must not disappear if the event buffer is temporarily full.
            listOfJobsEvents.emit(
                DownloadManagerEvents.OnJobCompleted(
                    downloadItem,
                    contextContainer.getContext(downloadItem.id)
                )
            )
            deleteJob(downloadItem.id)
        }
    }

    fun onDownloadItemChange(downloadItem: IDownloadItem) {
        scope.launch {
            listOfJobsEvents.tryEmit(
                DownloadManagerEvents.OnJobChanged(
                    downloadItem,
                    contextContainer.getContext(downloadItem.id)
                )
            )
        }
    }

    override suspend fun startJob(id: Long, context: DownloadItemContext) {
        resume(id, context)
    }

    override suspend fun stopJob(id: Long, context: DownloadItemContext) {
        pause(id, context)
    }

    override fun canActivateJob(id: Long): Boolean {
        val job = getDownloadJob(id)
        val status = job?.status?.value
//        println("job status $status")
        return !isContinuityProtected(job?.downloadItem) && status is DownloadJobStatus.CanBeResumed
    }

    private val startAdmissionLock = Mutex()
    private val stopAllLock = Mutex()
    @Volatile private var stopAllInProgress = false
    private var startsInFlight = 0
    private var startsDrained = CompletableDeferred(Unit).apply { complete(Unit) }

    private suspend fun beginStartCommand(): Boolean = startAdmissionLock.withLock {
        if (stopAllInProgress) return@withLock false
        if (startsInFlight == 0) startsDrained = CompletableDeferred()
        startsInFlight++
        true
    }

    private suspend fun endStartCommand() {
        startAdmissionLock.withLock {
            startsInFlight--
            check(startsInFlight >= 0) { "Negative active start command count" }
            if (startsInFlight == 0) startsDrained.complete(Unit)
        }
    }

    suspend fun stopAll(
        context: DownloadItemContext = EmptyContext,
    ) = stopAllLock.withLock {
        val pendingStarts = startAdmissionLock.withLock {
            stopAllInProgress = true
            startsDrained.takeIf { startsInFlight > 0 }
        }
        try {
            // Wait outside the admission lock; no new starts can enter meantime.
            pendingStarts?.await()
            synchronized(jobModificationLock) {
                downloadJobs.filter {
                    shouldStopOnStopAll(it.status.value, it.downloadItem.retryAt)
                }
            }.map { job ->
                scope.async { pause(job.id, context) }
            }.awaitAll()
        } finally {
            startAdmissionLock.withLock { stopAllInProgress = false }
        }
    }

    fun getActiveCount(): Int {
        // Capture the job registry atomically: lifecycle callbacks may replace it
        // while the scheduler is counting active transfers.
        val jobs = synchronized(jobModificationLock) { downloadJobs }
        return countActiveJobs(jobs) { it.status.value }
    }

    fun calculateOutputFile(downloadItem: IDownloadItem): File {
        return File(downloadItem.folder, downloadItem.name)
    }

    fun getJobStatusOf(id: Long): DownloadJobStatus? {
        return getDownloadJob(id)?.status?.value
    }

    override val listOfJobsEvents: MutableSharedFlow<DownloadManagerEvents> =
        MutableSharedFlow(extraBufferCapacity = 64)

    //global speed limiter
    internal val speedLimiter = SpeedLimiter()
    internal val hostLimitRegistry = HostLimitRegistry()

    fun limitGlobalSpeed(bytePerSecond: Long) {
        speedLimiter.bytesPerSecond(bytePerSecond)
    }

    fun configureHostLimits(
        host: String,
        maxConnections: Int = 0,
        bytesPerSecond: Long = 0,
    ) {
        hostLimitRegistry.configure(
            host = host,
            limits = HostLimits(
                maxConnections = maxConnections,
                bytesPerSecond = bytesPerSecond,
            ),
        )
    }

    fun replaceHostLimits(limitsByHostPattern: Map<String, HostLimits>) {
        hostLimitRegistry.replaceLimits(limitsByHostPattern)
    }

    fun reloadSetting() {
        for (downloadJob in downloadJobs) {
            downloadJob.reloadSettings()
        }
    }

    suspend fun updateDownloadItem(
        id: Long,
        downloadJobExtraConfig: DownloadJobExtraConfig?,
        updater: (IDownloadItem) -> Unit,
    ) = withJobLifecycleLock(id) {
        var wasCreated = false
        val job = getDownloadJob(id) ?: dlListDb.getById(id)?.let {
            wasCreated = true
            createJob(it)
        } ?: return@withJobLifecycleLock
        requireContinuityUnprotected(job.downloadItem)
        requireContinuityUnprotected(dlListDb.getById(id))
        val updated = job.changeConfig(updater, downloadJobExtraConfig)
        if (wasCreated && updated.status == DownloadStatus.Completed) deleteJob(job.id)
        onDownloadItemChange(updated)
    }

}

private class ContextProvider {
    val contexts = mutableMapOf<Long, DownloadItemContext>()
    @Synchronized
    fun getContext(id: Long): DownloadItemContext {
        return contexts.getOrDefault(id, EmptyContext)
    }

    @Synchronized
    fun setContext(id: Long, context: DownloadItemContext) {
        if (context == EmptyContext) {
            removeContext(id)
            return
        }
        contexts[id] = context
    }

    @Synchronized
    fun removeContext(id: Long) {
        contexts.remove(id)
    }

    @Synchronized
    fun updateContext(id: Long, block: (DownloadItemContext) -> DownloadItemContext) {
        setContext(id, getContext(id).let(block))
    }
}
