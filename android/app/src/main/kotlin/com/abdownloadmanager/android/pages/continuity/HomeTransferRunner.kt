package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import ir.amirab.downloader.continuity.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** User-driven local worker. No permanent listener, polling, remote commands
 * or Android service. Work persists per committed range; process death only
 * interrupts the in-flight range. Home controls operate on this same worker. */
internal object HomeTransferRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client by lazy { OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build() }
    private data class Work(val stop: AtomicBoolean, val job: Job)
    private val jobs = mutableMapOf<String, Work>()
    private val panelLeases = mutableSetOf<String>()
    private val _active = MutableStateFlow<Set<String>>(emptySet())
    val active: StateFlow<Set<String>> = _active
    private val _messages = MutableStateFlow<Map<String, String>>(emptyMap())
    val messages: StateFlow<Map<String, String>> = _messages

    private fun publish() { _active.value = jobs.keys.toSet() + panelLeases }
    @Synchronized fun acquirePanel(id: String): Boolean {
        if (id in jobs || !panelLeases.add(id)) return false
        publish()
        return true
    }
    @Synchronized fun releasePanel(id: String) {
        panelLeases.remove(id)
        publish()
    }
    @Synchronized fun pause(id: String) {
        jobs[id]?.stop?.set(true)
        if (id in jobs) _messages.value = _messages.value + (id to "Pausing…")
    }
    suspend fun pauseAndJoin(id: String) {
        val job = synchronized(this) {
            check(id !in panelLeases) { "Pause the current download first" }
            jobs[id]?.also { it.stop.set(true) }?.job
        }
        job?.join()
    }
    fun clearError(id: String) = message(id, null)
    @Synchronized private fun message(id: String, value: String?) {
        _messages.value = if (value == null) _messages.value - id else _messages.value + (id to value)
    }
    @Synchronized fun start(context: Context, id: String): Boolean {
        if (id in jobs || id in panelLeases) return false
        val app = context.applicationContext
        val stop = AtomicBoolean(false)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val store = AndroidContinuity.store(app)
                val state = requireNotNull(store.load(id))
                if (state.passport.validate().allBytesClaimed) return@launch
                val vault = ContinuitySourceVault(app)
                val source = vault.load(id) ?: throw ContinuityFetchException("Update the download link")
                source.validate(state.passport)
                var committed = store.setLocalPaused(id, false, manualResume = true)
                var lastUpdate = android.os.SystemClock.elapsedRealtime()
                val fetcher = ContinuityRangeFetcher(client, source)
                AndroidContinuity.notifyChanged()
                while (!stop.get()) {
                    val before = committed
                    committed = store.fetchNext(id, source.url, fetcher, manualResume = true)
                    if (committed.localPaused || committed.passport.validate().allBytesClaimed || committed == before) break
                    // Coalesce UI inventory scans, never the durable chunk commits.
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 600L) {
                        AndroidContinuity.notifyChanged()
                        lastUpdate = now
                    }
                }
                if (stop.get() && !committed.passport.validate().allBytesClaimed) store.setLocalPaused(id, true)
                message(id, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(id, when (e) {
                    is ContinuityFetchException -> e.message ?: "Update the download link"
                    is java.net.SocketTimeoutException -> "Source timed out. Tap Resume."
                    else -> "Download interrupted. Tap for details."
                })
            } finally {
                synchronized(this@HomeTransferRunner) {
                    jobs.remove(id)
                    publish()
                }
                AndroidContinuity.notifyChanged()
            }
        }
        jobs[id] = Work(stop, job)
        message(id, null)
        publish()
        job.start()
        return true
    }
}
