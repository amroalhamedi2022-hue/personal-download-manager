package ir.amirab.downloader.monitor

import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.util.flow.saved
import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.downloaditem.DownloadJob
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.queue.ManualDownloadQueue
import ir.amirab.util.flow.combineStateFlows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DownloadMonitor(
    private val downloadManager: DownloadManager,
    private val manualDownloadQueue: ManualDownloadQueue,
    downloadItemStateFactory: Lazy<DownloadItemStateFactory<IDownloadItem, DownloadJob>>
) : IDownloadMonitor {
    val downloadItemStateFactory by downloadItemStateFactory

    private val scope = CoroutineScope(SupervisorJob())

    private var avSpeedCollectorJob: Job? = null
    override var useAverageSpeed = false
        set(value) {
            if (value == field) return
            field = value
            //always cancel current job
            updateUseAverageSpeedFlow(value)
        }

    private fun updateUseAverageSpeedFlow(useAverageSpeed: Boolean) {
        avSpeedCollectorJob?.cancel()
        avSpeedCollectorJob = if (useAverageSpeed) {
            // enabling average speed calculator flow only if nececary
            // it will add a subscriber count into averageSpeedFlow and causes to start working
            scope.launch { averageDownloadSpeedFlow.collect() }
        } else {
            // disable average speed
            null
        }
    }

    override val activeDownloadListFlow = MutableStateFlow<List<ProcessingDownloadItemState>>(emptyList())
    override val completedDownloadListFlow = MutableStateFlow<List<CompletedDownloadItemState>>(emptyList())
    override val downloadListFlow: StateFlow<List<IDownloadItemState>> =
        combineStateFlows(activeDownloadListFlow, completedDownloadListFlow) { a, b -> a + b }



    private val downloadSpeedFlow = MutableStateFlow<SpeedAtTime>(SpeedAtTime.empty())

    private val averageDownloadSpeedFlow = downloadSpeedFlow
        .saved(5)
        .map { lastSpeedHistory ->
            val lastSpeeds = lastSpeedHistory.lastOrNull()?.speed ?: return@map SpeedAtTime.empty()
            SpeedAtTime(
                lastSpeeds
                    .mapValues { (id, _) ->
                        lastSpeedHistory
                            .mapNotNull { it.speed.getOrElse(id) { null } }
                            .average()
                            .toLong()
                    }
            )
        }.stateIn(scope, SharingStarted.WhileSubscribed(), SpeedAtTime.empty())

    private var speedMeterJob: Job? = null
    private fun startSpeedMeter() {
        speedMeterJob?.cancel()
        updateUseAverageSpeedFlow(useAverageSpeed)
        speedMeterJob = scope.launch {
            var lastWrites = emptyMap<Long, Long>()
            var lastSample = System.nanoTime()
            while (isActive) {
                val newWrites = downloadManager.downloadJobs.asSequence()
                    .filter { it.status.value is DownloadJobStatus.IsActive }
                    .associate { it.id to it.getDownloadedSize() }
                val now = System.nanoTime()
                val speeds = calculateTransferSpeeds(lastWrites, newWrites, now - lastSample)
                // Do not emit a new timestamp or wake observers each second
                // when there are no running transfers.
                if (speeds.isNotEmpty() || downloadSpeedFlow.value.speed.isNotEmpty()) {
                    downloadSpeedFlow.value = SpeedAtTime(speeds)
                }
                lastWrites = newWrites
                lastSample = now
                delay(if (newWrites.isEmpty()) 2.seconds else 1.seconds)
            }
        }
    }

    private fun stopSpeedMeter() {
        speedMeterJob?.cancel()
        speedMeterJob = null
        downloadSpeedFlow.value = SpeedAtTime.empty()
        avSpeedCollectorJob?.cancel()
        avSpeedCollectorJob = null
    }


    private fun getPreferedSpeedFlow(): StateFlow<SpeedAtTime> {
        return when {
            useAverageSpeed -> averageDownloadSpeedFlow
            else -> downloadSpeedFlow
        }

    }

    private fun getSpeedOf(id: Long): Long {
        val speed = getPreferedSpeedFlow().value.speed.getOrElse(id) { -1 }
//        println("speed of $id is $speed")
        return speed
    }

    private var completedDownloadListUpdaterJob: Job? = null
    private fun startUpdateCompletedList() {
        completedDownloadListUpdaterJob?.cancel()
        completedDownloadListUpdaterJob = scope.launch {
            val initialData = downloadManager.getDownloadList().filter {
                it.status == DownloadStatus.Completed
            }.map {
                downloadItemStateFactory.createCompletedDownloadItemState(it)
            }
            completedDownloadListFlow.update { initialData }
            downloadManager.listOfJobsEvents
                .onEach { event ->

                    when (event) {
                        is DownloadManagerEvents.OnJobCompleted -> {
                            val item = downloadItemStateFactory
                                .createCompletedDownloadItemState(event.downloadItem)
                            completedDownloadListFlow.update { current ->
                                //replace if this id is already in the completed list
                                // this is happened when we are creating a job from a completed download
                                val found = current.find { it.id == item.id }
                                if (found != null) {
                                    current.map {
                                        if (it.id == item.id) {
                                            item
                                        } else {
                                            it
                                        }
                                    }
                                } else {
                                    current + item
                                }
                            }
                        }

                        is DownloadManagerEvents.OnJobRemoved -> {
                            completedDownloadListFlow.update {
                                it.filter {
                                    it.id != event.downloadItem.id
                                }
                            }
                        }

                        is DownloadManagerEvents.OnJobChanged -> {
                            val shouldAdd = event.downloadItem.status == DownloadStatus.Completed
                            completedDownloadListFlow.update { current ->
                                if (shouldAdd) {
                                    val item =
                                        downloadItemStateFactory.createCompletedDownloadItemState(event.downloadItem)
                                    val exists = current.find {
                                        it.id == item.id
                                    } != null
                                    if (exists) {
                                        //replace existing
                                        current.map {
                                            if (it.id == item.id) {
                                                item
                                            } else {
                                                it
                                            }
                                        }
                                    } else {
                                        current + item
                                    }
                                } else {
                                    current.filter {
                                        it.id != event.downloadItem.id
                                    }
                                }
                            }
                        }

                        else -> {}
                    }
                }
                .launchIn(this)
        }

    }

    private fun stopUpdateCompletedList() {
        completedDownloadListUpdaterJob?.cancel()
        completedDownloadListUpdaterJob = null
    }


    private var downloadListUpdaterJob: Job? = null
    private val headlessQueuePendingItemsFlow = manualDownloadQueue.pendingItems
    private fun startUpdateActiveDownloadList() {
        downloadListUpdaterJob?.cancel()
        downloadListUpdaterJob = merge(
            downloadManager.listOfJobsEvents.map { },
            downloadSpeedFlow,
            headlessQueuePendingItemsFlow,
            flow {
                while (currentCoroutineContext().isActive) {
                    emit(Unit)
                    // Lifecycle events and queue changes still refresh immediately;
                    // use a slower safety poll when all transfers are paused/idle.
                    val active = downloadManager.downloadJobs.any {
                        it.status.value is DownloadJobStatus.IsActive
                    }
                    delay(if (active) 500.milliseconds else 2.seconds)
                }
            }
        ).onEach {
            val waitingIds = headlessQueuePendingItemsFlow.value.toHashSet()
            val newList = downloadManager.downloadJobs.filter {
                it.status.value != DownloadJobStatus.Finished
            }.map {
                val status = it.status.value
                val speed = if (status is DownloadJobStatus.IsActive) {
                    getSpeedOf(it.id)
                } else 0L
                val isWaiting = it.id in waitingIds
                downloadItemStateFactory.createProcessingDownloadItemState(
                    ProcessingDownloadItemFactoryInputs(
                        downloadJob = it,
                        speed = speed,
                        isWaiting = isWaiting,
                    )
                )
            }
            activeDownloadListFlow.update { newList }
        }
            .launchIn(scope)
    }

    private fun stopUpdateDownloadList() {
        downloadListUpdaterJob?.cancel()
//        println("turn off list updater")
        downloadListUpdaterJob = null
    }


    override val activeDownloadCount = downloadManager.listOfJobsEvents.map {
        downloadManager.getActiveCount()
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        downloadManager.getActiveCount()
    )

    override suspend fun waitForDownloadToFinishOrCancel(
        id: Long,
    ) {
        val event = downloadManager
            .listOfJobsEvents
            .filter {
                it.downloadItem.id == id
            }
            .first {
                when (it) {
                    is DownloadManagerEvents.OnJobAdded -> false
                    is DownloadManagerEvents.OnJobCanceled -> true
                    is DownloadManagerEvents.OnJobChanged -> false
                    is DownloadManagerEvents.OnJobCompleted -> true
                    is DownloadManagerEvents.OnJobRemoved -> true
                    is DownloadManagerEvents.OnJobStarted -> false
                    is DownloadManagerEvents.OnJobStarting -> false
                }
            }
        if (event is DownloadManagerEvents.OnJobCanceled) {
            throw event.e
        }
    }

    // Subscription collectors can execute immediately on Dispatchers.Default.
    // Start them only after every flow and updater job field is initialized.
    init {
        activeDownloadListFlow
            .subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .onEach { isUsed ->
                if (isUsed) {
                    downloadManager.awaitBoot()
                    startUpdateActiveDownloadList()
                    startSpeedMeter()
                } else {
                    stopUpdateDownloadList()
                    stopSpeedMeter()
                }
            }
            .launchIn(scope)
        completedDownloadListFlow
            .subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .onEach { isUsed ->
                if (isUsed) {
                    //wait for boot to initialize part downloaders!
                    downloadManager.awaitBoot()
                    startUpdateCompletedList()
                } else {
                    stopUpdateCompletedList()
                }
            }.launchIn(scope)
    }
}

data class SpeedAtTime(
    val speed: Map<Long, Long>,
    val time: Long = System.currentTimeMillis(),
) {
    companion object {
        fun empty() = SpeedAtTime(emptyMap())
    }
}
