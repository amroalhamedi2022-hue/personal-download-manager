package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.ui.LiquidProgressClock
import com.abdownloadmanager.android.ui.LiquidProgressTrack
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.continuity.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.core.context.GlobalContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Single in-process instance; files are app-private and no work runs when idle. */
internal object AndroidContinuity {
    private val _revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> = _revision
    @Synchronized fun notifyChanged() { _revision.value = _revision.value + 1L }
    private var store: ContinuityTaskStore? = null
    @Synchronized fun existingStore(context: Context): ContinuityTaskStore? {
        if (store != null) return store
        val id = context.getSharedPreferences("continuity",Context.MODE_PRIVATE).getString("deviceId",null)
            ?: return null
        return ContinuityTaskStore(File(context.filesDir,"continuity"),id).also { store = it }
    }
    @Synchronized fun store(context: Context): ContinuityTaskStore {
        store?.let { return it }
        val prefs = context.getSharedPreferences("continuity", Context.MODE_PRIVATE)
        val id = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("deviceId", it).commit())
        }
        return ContinuityTaskStore(File(context.filesDir, "continuity"), id).also { store = it }
    }
}

private fun InputStream.readPassport(): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        if (n == 0) error("Unable to read passport")
        require(out.size() <= ContinuityTransferEnvelope.MAX_BYTES - n)
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

@Composable
internal fun ContinuityPanel(existing: List<Pair<Long, String>>, assemblyOnly: Boolean = false,
                             initialTaskId: String? = null,
                             resumeOnOpen: Boolean = false,
                             initialSource: Triple<Long,String,String>? = null,
                             externalUri: android.net.Uri? = null,
                             onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourceVault = remember(context) { ContinuitySourceVault(context.applicationContext) }
    var store by remember { mutableStateOf<ContinuityTaskStore?>(null) }
    var tasks by remember { mutableStateOf<List<ContinuityTaskState>>(emptyList()) }
    var selected by remember { mutableStateOf(initialTaskId) }
    var sourceRequest by remember { mutableStateOf(initialSource) }
    var pendingExternal by remember { mutableStateOf(externalUri) }
    var previewPassport by remember { mutableStateOf<ByteArray?>(null) }
    var externalArchiveReady by remember { mutableStateOf(false) }
    var unreadableTasks by remember { mutableStateOf(0) }
    var preferences by remember { mutableStateOf(ContinuityPreferences.load(context)) }
    var showPreferences by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(when {
        initialSource != null -> "transfer"
        externalUri != null -> "receive_map"
        initialTaskId != null && assemblyOnly -> "assemble"
        initialTaskId != null || resumeOnOpen -> "resume"
        else -> "home"
    }) }
    var showAdvanced by remember { mutableStateOf(false) }
    val assemblyView = if (page == "advanced") assemblyOnly else page in listOf("send_parts", "receive_parts", "assemble")

    var confirmLocalRecovery by remember { mutableStateOf(false) }
    var taskFilter by remember { mutableStateOf("All") }
    var taskSearch by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var showLinkEditor by remember { mutableStateOf(false) }
    var pendingAutoResume by remember { mutableStateOf(resumeOnOpen) }
    var activeDownload by remember { mutableStateOf(false) }
    var showTaskList by remember { mutableStateOf(initialTaskId == null) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var stop by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var pendingHandoff by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showLan by remember { mutableStateOf(false) }
    var protectedImport by remember { mutableStateOf<ByteArray?>(null) }
    var unlockCode by remember { mutableStateOf("") }
    var exportCode by remember { mutableStateOf("") }
    var newJoint by remember { mutableStateOf(false) }
    var newRemote by remember { mutableStateOf(false) }
    var newLink by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newPeers by remember { mutableStateOf("") }
    var showJointSetup by remember { mutableStateOf(false) }
    var handoffTarget by remember { mutableStateOf("") }
    var confirmHandoff by remember { mutableStateOf(false) }
    var rebalanceDevices by remember { mutableStateOf("") }
    var peerIds by remember { mutableStateOf("") }
    var localWeight by remember { mutableStateOf("1") }
    var jointMode by remember { mutableStateOf(JointMode.EQUAL) }
    var pendingBundle by remember { mutableStateOf<String?>(null) }
    var pendingAssembly by remember { mutableStateOf<String?>(null) }
    var assemblyProgress by remember { mutableStateOf<Long?>(null) }
    var assemblyPreparing by remember { mutableStateOf(false) }
    val cancelAssembly = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var confirmDiscardCheckpoint by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<ContinuityLan.Offer?>(null) }
    var invitation by remember { mutableStateOf("") }
    var incomingCode by remember { mutableStateOf("") }
    var partsTicket by remember { mutableStateOf("") }
    var quickInvitation by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var localVerified by remember { mutableStateOf<Long?>(null) }
    var confirmRelease by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<String>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var advertiseOffer by remember { mutableStateOf(preferences.discoverable) }
    var peerVault by remember { mutableStateOf<ContinuityPeerVault?>(null) }
    var trustedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var peerLabels by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var showPairing by remember { mutableStateOf(false) }
    var pairBusy by remember { mutableStateOf(false) }
    var nearbyPairDevices by remember { mutableStateOf<List<ContinuityPairingDiscovery.Nearby>>(emptyList()) }
    var pairComparison by remember { mutableStateOf<Pair<String,String>?>(null) }
    var pairDecision by remember { mutableStateOf<kotlinx.coroutines.CompletableDeferred<Boolean>?>(null) }
    var pairListener by remember { mutableStateOf<ContinuityPairing.Listener?>(null) }
    var pairJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun peerLabel(id: String) = peerLabels[id] ?: "Device " + id.take(8)
    var trustedPeer by remember { mutableStateOf<String?>(null) }
    var pairingTarget by remember { mutableStateOf("") }
    var pairingInput by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var confirmRevoke by remember { mutableStateOf<String?>(null) }
    var trustedOffer by remember { mutableStateOf(false) }
    var remoteOffer by remember { mutableStateOf<ContinuityLan.Offer?>(null) }
    var remoteJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var remoteEndpoint by remember { mutableStateOf("") }
    var remoteListening by remember { mutableStateOf(false) }
    var remoteNotice by remember { mutableStateOf("") }
    var remoteStatus by remember { mutableStateOf<ContinuityRemoteStatus?>(null) }
    var remoteInput by remember { mutableStateOf("") }
    var armRemoteStart by remember { mutableStateOf(false) }
    var liveRunning by remember { mutableStateOf(false) }
    var liveResource by remember { mutableStateOf<java.io.Closeable?>(null) }
    var liveJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var liveEndpoint by remember { mutableStateOf("") }
    var liveInput by remember { mutableStateOf("") }
    var liveNotice by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        onDispose {
            offer?.close(); remoteOffer?.close(); remoteJob?.cancel()
            liveResource?.close(); liveJob?.cancel()
            pairDecision?.complete(false); pairListener?.close(); pairJob?.cancel()
            cancelAssembly.set(true)
        }
    }

    suspend fun refresh() {
        val s = store ?: return
        val inventory = withContext(Dispatchers.IO) { s.inventory() }
        tasks = inventory.tasks
        unreadableTasks = inventory.unreadableTasks
        AndroidContinuity.notifyChanged()
        if (selected == null || tasks.none { it.passport.manifest.downloadId == selected }) selected = (if (assemblyView) tasks.firstOrNull { it.passport.validate().allBytesClaimed }
            ?: tasks.firstOrNull() else tasks.firstOrNull())?.passport?.manifest?.downloadId
    }
    fun runOperation(allowLive: Boolean = false, block: suspend () -> Unit) {
        if (busy || remoteListening || (liveRunning && !allowLive)) return
        busy = true
        stop = false
        notice = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val reason = when (e) {
                    is ContinuityFetchException -> e.message ?: "Source rejected this download"
                    is java.net.SocketTimeoutException -> "The source did not respond. Try again."
                    is java.net.UnknownHostException -> "Cannot reach the source. Check your network."
                    is java.io.IOException -> "Storage or network operation failed"
                    is IllegalArgumentException -> "File identity, checkpoint or allocation rejected"
                    is IllegalStateException -> "Task state or checkpoint is unavailable"
                    else -> "Operation could not finish"
                }
                notice = "$reason. Existing parts were retained."
            }
            finally { busy = false }
        }
    }

    suspend fun sourceFor(id: String): ContinuitySourceContext? = withContext(Dispatchers.IO) {
        val s = requireNotNull(store)
        val state = requireNotNull(s.load(id))
        sourceVault.load(id)?.let { saved ->
            saved.validate(state.passport)
            return@withContext saved
        }
        val originalId = id.takeIf { it.startsWith("${s.deviceId}:") }?.substringAfterLast(':')?.toLongOrNull()
            ?: return@withContext null
        val item = GlobalContext.get().get<DownloadManager>().getDownloadList()
            .firstOrNull { it.id == originalId } as? HttpDownloadItem
        item?.let { ContinuitySourceContext.from(it).also { source ->
            source.validate(state.passport); sourceVault.save(id,source)
        } }
    }
    suspend fun acceptEnvelope(bytes: ByteArray, code: String? = null): ContinuityTaskState = withContext(Dispatchers.IO) {
        val s = requireNotNull(store)
        val route = ContinuityTransferEnvelope.route(bytes)
        val peer = if (route.sender.isNotBlank()) {
            require(route.target == s.deviceId) { "Passport belongs to a different device" }
            ContinuityPeerVault(context.applicationContext,s.deviceId).load(route.sender)
        } else null
        val opened = ContinuityTransferEnvelope.open(bytes,peer,code)
        val imported = s.importPassport(ContinuityDocumentCodec.encode(opened.document))
        sourceVault.save(imported.passport.manifest.downloadId,opened.source)
        imported
    }
    suspend fun sealTransfer(id: String, target: String? = null): ContinuityTransferEnvelope.Sealed {
        val source = requireNotNull(sourceFor(id)) { "A valid source link is required" }
        return withContext(Dispatchers.IO) {
            val s = requireNotNull(store)
            val document = ContinuityDocumentCodec.decode(s.exportPassport(id))
            val peer = target?.takeIf { it in trustedIds }?.let {
                ContinuityPeerVault(context.applicationContext,s.deviceId).load(it)
            }
            ContinuityTransferEnvelope.seal(document,source,peer)
        }
    }

    suspend fun downloadAssigned(id: String, link: String, clearPause: Boolean) {
        val s = requireNotNull(store)
        val cleanLink = link.trim()
        val state = withContext(Dispatchers.IO) { requireNotNull(s.load(id)) }
        val source = (sourceFor(id)?.copy(url=cleanLink) ?: ContinuitySourceContext(cleanLink))
        if (!state.passport.acceptsLocation(cleanLink)) throw ContinuityFetchException("This link does not match the original file. Update the original download link.")
        source.validate(state.passport)
        withContext(Dispatchers.IO) { sourceVault.save(id,source) }
        if (clearPause) withContext(Dispatchers.IO) { s.setLocalPaused(id, false) }
        val fetcher = ContinuityRangeFetcher(OkHttpClient.Builder()
            .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build(),source)
        activeDownload = true
        notice = "Connecting to source…"
        try {
        while (!stop) {
            val block = withContext(Dispatchers.IO) { preferences.downloadBlockReason(context) }
            if (block != null) {
                withContext(Dispatchers.IO) { s.setLocalPaused(id,true) }
                refresh()
                notice = block + " You can continue on another device using the handoff option."
                return
            }
            val next = withContext(Dispatchers.IO) { s.fetchNext(id, cleanLink, fetcher) }
            refresh()
            val coverage = next.passport.validate()
            notice = "Downloading · ${continuitySize(coverage.downloadedBytes)} / ${continuitySize(coverage.fileSize)}"
            if (next.localPaused || coverage.allBytesClaimed ||
                (next.jointPlan?.let { it.nextRange(s.deviceId, coverage) == null } == true)) break
        }
        val final = withContext(Dispatchers.IO) {
            if (stop) s.setLocalPaused(id,true) else requireNotNull(s.load(id))
        }
        refresh()
        notice = when {
            stop || final.localPaused -> "Paused after the last committed chunk."
            final.passport.validate().allBytesClaimed -> "Downloaded · assembly pending."
            else -> "Your assigned parts are complete. Share progress with the other device."
        }
        } finally { activeDownload = false }
    }

    LaunchedEffect(selected, store) {
        val id = selected ?: return@LaunchedEffect
        if (store == null) return@LaunchedEffect
        try {
            val source = sourceFor(id)
            if (selected == id && source != null) url = source.url
            if (pendingAutoResume && selected == id) {
                pendingAutoResume = false
                if (source != null) runOperation { downloadAssigned(id,source.url,clearPause=true) }
                else { showLinkEditor = true; notice = "This older transfer needs its original link once." }
            }
        } catch (_: Exception) { if (selected == id) notice = "Saved source unavailable. Update the link to resume." }
    }

    LaunchedEffect(showLan, showAdvanced) {
        if ((showLan || showAdvanced) && address.isBlank()) {
            address = withContext(Dispatchers.IO) {
                runCatching { java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>()
                    .firstOrNull { it.isSiteLocalAddress }?.hostAddress.orEmpty() }.getOrDefault("")
            }
        }
    }
    suspend fun confirmPair(peer: ContinuityPairing.Device, code: String): Boolean =
        withContext(Dispatchers.Main) {
            val decision = kotlinx.coroutines.CompletableDeferred<Boolean>()
            pairDecision = decision
            pairComparison = peer.name to code
            try { kotlinx.coroutines.withTimeoutOrNull(60_000) { decision.await() } == true }
            finally { pairDecision = null; pairComparison = null }
        }

    fun beginPairing(nearby: ContinuityPairingDiscovery.Nearby? = null) {
        if (pairBusy || busy || store == null || peerVault == null) return
        pairBusy = true
        notice = if (nearby == null) "Ready to pair. Search from the other device." else "Connecting to device…"
        pairJob = scope.launch {
            try {
                val device = ContinuityPairing.Device(requireNotNull(store).deviceId,ContinuityPairingDiscovery.localName())
                val result = if (nearby == null) {
                    val listener = withContext(Dispatchers.IO) {
                        ContinuityPairing.listen(ContinuityPairingDiscovery.localAddress()
                            ?: throw ContinuityFetchException("Connect both devices to Wi-Fi or hotspot."))
                    }
                    pairListener = listener
                    try {
                        val registration = ContinuityPairingDiscovery.advertise(context.applicationContext,listener.port,device.name)
                        try { withContext(Dispatchers.IO) { listener.accept(device,::confirmPair) } }
                        finally { registration.close() }
                    } finally { listener.close(); pairListener = null }
                } else {
                    val endpoint = ContinuityPairingDiscovery.endpoint(nearby)
                    withContext(Dispatchers.IO) { ContinuityPairing.connect(endpoint.address,endpoint.port,device,::confirmPair) }
                }
                val vault = requireNotNull(peerVault)
                val updated = withContext(Dispatchers.IO) {
                    vault.save(result.credential)
                    vault.rememberName(result.peer.id,result.peer.name)
                    vault.ids() to vault.labels()
                }
                trustedIds = updated.first; peerLabels = updated.second
                trustedPeer = result.peer.id; handoffTarget = result.peer.id; peerIds = result.peer.id
                showPairing = false
                notice = "Paired with " + result.peer.name
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                notice = if (e is ContinuityFetchException) e.message.orEmpty()
                    else "Pairing did not finish. Check the network, or forget an old pairing on both devices and retry."
            } finally { pairBusy = false; pairComparison = null; pairDecision = null }
        }
    }
    fun cancelPairing() {
        pairDecision?.complete(false); pairListener?.close(); pairJob?.cancel()
        notice = "Pairing cancelled."
    }

    LaunchedEffect(Unit) {
        try {
            store = withContext(Dispatchers.IO) { AndroidContinuity.store(context.applicationContext) }
            refresh()
            val vault = ContinuityPeerVault(context.applicationContext, requireNotNull(store).deviceId)
            peerVault = vault
            val savedPeers = withContext(Dispatchers.IO) { vault.ids() to vault.labels() }
            trustedIds = savedPeers.first; peerLabels = savedPeers.second
        } catch (_: Exception) { notice = "Unable to open Continuity storage." }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingExport
        val handoff = pendingHandoff
        pendingExport = null
        pendingHandoff = null
        if (handoff != null) {
            if (uri == null) {
                notice = "Transfer not sent. You may resume here if no other device received the task."
            } else runOperation {
                val s = requireNotNull(store)
                withContext(Dispatchers.IO) {
                    // Commit the exclusive allocation only after a destination was selected,
                    // before exposing the passport to another device.
                    val source = sourceVault.load(handoff.first) ?: error("Missing source context")
                    val peer = handoff.second.takeIf { it in trustedIds }?.let {
                        ContinuityPeerVault(context.applicationContext,s.deviceId).load(it)
                    }
                    s.handoffTo(handoff.first, handoff.second)
                    val document = ContinuityDocumentCodec.decode(s.exportPassport(handoff.first))
                    val sealed = ContinuityTransferEnvelope.seal(document,source,peer)
                    requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { it.write(sealed.bytes) }
                    sealed.code
                }.let { exportCode = it.orEmpty() }
                confirmHandoff = false
                handoffTarget = ""
                refresh()
                notice = if (exportCode.isEmpty()) "Transfer saved. Open it on the paired device." else "Transfer saved. Share the unlock code privately."
            }
        } else if (uri != null && bytes != null) runOperation {
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { it.write(bytes) }
            }
            notice = if (exportCode.isNotEmpty()) "Protected passport saved. Share its unlock code separately."
                else "Passport saved. Share only with a trusted device."
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runOperation {
            val s = requireNotNull(store)
            val bytes = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readPassport() }
            }
            if (ContinuityTransferEnvelope.isEnvelope(bytes) && ContinuityTransferEnvelope.route(bytes).sender.isNotBlank()) {
                val imported = acceptEnvelope(bytes)
                selected = imported.passport.manifest.downloadId
                url = sourceFor(requireNotNull(selected))?.url.orEmpty()
                showTaskList = false; showLinkEditor = false
                refresh()
                page = "resume"; showAdvanced = false
                notice = "Download received. Tap Resume."
                return@runOperation
            }
            if (ContinuityProtectedPassport.isProtected(bytes) || ContinuityTransferEnvelope.isEnvelope(bytes)) {
                protectedImport = bytes
                unlockCode = ""
                notice = "Protected passport selected. Enter its private unlock code."
                return@runOperation
            }
            val imported = withContext(Dispatchers.IO) { s.importPassport(bytes) }
            selected = imported.passport.manifest.downloadId
            url = sourceFor(requireNotNull(selected))?.url.orEmpty(); localVerified = null; showJointSetup = false
            showTaskList = false; showLinkEditor = url.isBlank()
            refresh()
            page = "resume"; showAdvanced = false
            notice = if (imported.jointPlan != null) "Download received. Tap Resume."
                else "Imported progress is last-known across devices, not a local completed file."
        }
    }

    val bundleSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = pendingBundle
        pendingBundle = null
        if (uri != null && id != null) runOperation {
            val s = requireNotNull(store)
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use {
                    ContinuityBundle.write(s, id, it.buffered())
                }
            }
            notice = "Part archive exported. It contains real file bytes; share only with trusted devices."
        }
    }
    val bundleOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runOperation {
            val s = requireNotNull(store)
            val imported = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).use {
                    ContinuityBundle.read(s, it.buffered())
                }
            }
            selected = imported.passport.manifest.downloadId
            refresh()
            localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(imported.passport.manifest.downloadId) }
            page = "assemble"
            notice = "Parts received and verified."
        }
    }
    val assemblySave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = pendingAssembly
        pendingAssembly = null
        if (uri != null && id != null) runOperation {
            val s = requireNotNull(store)
            val verified = withContext(Dispatchers.IO) {
                val prepared = s.prepareAssembly(id)
                requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { output ->
                    prepared.file.inputStream().use { it.copyTo(output, 64 * 1024) }
                }
                s.verifySavedAssembly(id, prepared.result) {
                    requireNotNull(context.contentResolver.openInputStream(uri))
                }
                // A cleanup error must not hide an already verified save.
                runCatching { s.discardAssemblyCheckpoint(id) }
                prepared.result
            }
            assemblyProgress = null
            refresh()
            notice = if (verified.matchesExpectedHash) "File saved · original SHA-256 matched." else
                "File saved · all recorded range checks passed. No trusted original checksum was supplied."
        }
    }
    suspend fun offerQuickMap(id: String, mode: String) {
        val s = requireNotNull(store)
        val source = sourceFor(id)
        if (mode != "update") requireNotNull(source)
        val ip = withContext(Dispatchers.IO) { ContinuityPairingDiscovery.localAddress()?.hostAddress }
            ?: throw ContinuityFetchException("Connect both devices to Wi-Fi or hotspot.")
        val active = withContext(Dispatchers.IO) { ContinuityLan.offer(ip) }
        offer = active
        quickInvitation = ContinuityQuickQr.ticket(id, active.code, map = true)
        try {
            withContext(Dispatchers.IO) {
                active.serveMap(s, id) { receiver ->
                    val latest = requireNotNull(s.load(id))
                    when (mode) {
                        "handoff" -> s.handoffTo(id, receiver)
                        "joint" -> {
                            require(latest.jointPlan == null)
                            val plan = ContinuityJointPlan.create(latest.passport,
                                listOf(JointDevice(s.deviceId,1), JointDevice(receiver,1)), JointMode.EQUAL)
                            s.activateJointPlan(plan)
                        }
                        "update" -> Unit
                        else -> error("Invalid transfer mode")
                    }
                    val state = requireNotNull(s.load(id))
                    val document = ContinuityDocumentCodec.decode(s.exportPassport(id))
                    // A progress copy for a non-worker does not expose the source URL.
                    val sendSource = source != null && state.jointPlan?.devices?.any { it.id == receiver } == true
                    if (sendSource) {
                        val sealed = ContinuityTransferEnvelope.seal(document, requireNotNull(source), null)
                        ContinuityLan.MapPayload(sealed.bytes, sealed.code.orEmpty())
                    } else ContinuityLan.MapPayload(ContinuityDocumentCodec.encode(document), "")
                }
            }
            refresh()
            notice = "Download map sent."
        } finally {
            active.close()
            offer = null
            quickInvitation = ""
        }
    }
    fun receiveQuickParts(ticket: String) {
        runOperation {
            val parsed = ContinuityQuickQr.parse(ticket)
            val s = requireNotNull(store)
            require(parsed.map == (page == "receive_map")) { "Open the correct Receive action" }
            val imported = if (parsed.map) {
                val payload = withContext(Dispatchers.IO) { ContinuityLan.receiveMap(s, parsed.id, parsed.code) }
                val document = if (ContinuityTransferEnvelope.isEnvelope(payload.bytes)) {
                    withContext(Dispatchers.IO) {
                        val opened = ContinuityTransferEnvelope.open(payload.bytes, null, payload.unlockCode)
                        require(opened.document.passport.manifest.downloadId == parsed.id)
                    }
                    acceptEnvelope(payload.bytes, payload.unlockCode)
                } else withContext(Dispatchers.IO) {
                    require(ContinuityDocumentCodec.decode(payload.bytes).passport.manifest.downloadId == parsed.id)
                    s.importPassport(payload.bytes)
                }
                document
            } else withContext(Dispatchers.IO) {
                if (s.load(parsed.id) == null) ContinuityLan.receive(s, parsed.id, parsed.code)
                else ContinuityLan.receiveMissing(s, parsed.id, parsed.code)
            }
            selected = imported.passport.manifest.downloadId
            if (parsed.map) {
                url = sourceFor(imported.passport.manifest.downloadId)?.url.orEmpty()
                page = "resume"
            } else {
                localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(imported.passport.manifest.downloadId) }
                page = "assemble"
            }
            partsTicket = ""
            refresh()
            notice = if (parsed.map) "Map received. Tap Resume." else "Parts received and verified."
        }
    }
    val scanParts = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val ticket = runCatching { ContinuityQuickQr.decode(bitmap) }.getOrNull()
            if (ticket == null) notice = "QR not read. Try again or paste the transfer code."
            else {
                partsTicket = ticket
                receiveQuickParts(ticket)
            }
        }
    }
    val current = tasks.firstOrNull { it.passport.manifest.downloadId == selected }
    val canNavigate = !busy && !remoteListening && !liveRunning && !pairBusy
    fun goTo(next: String) {
        if (!canNavigate) return
        page = next
        showAdvanced = next == "advanced"
        showPairing = false
        showLan = false
        confirmHandoff = false
        showJointSetup = false
        confirmLocalRecovery = false
        showTaskList = false
        taskSearch = ""
        taskFilter = "All"
        notice = ""
    }
    Dialog(onDismissRequest = { if (!busy && !remoteListening && !liveRunning && !pairBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !busy && !remoteListening && !liveRunning && !pairBusy, dismissOnClickOutside = !busy && !remoteListening && !liveRunning && !pairBusy)) {
        Column(Modifier.fillMaxWidth(.94f).widthIn(max = 580.dp).heightIn(max = 720.dp)
            .hyperGetGlass(24.dp, surface = GlassSurface.Panel)
            .padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                if (page != "home" && sourceRequest == null && !showPairing)
                    Text("‹", modifier = Modifier.clickable(enabled = canNavigate) { goTo("home") }.padding(12.dp), fontSize = 25.sp)
                Text(when {
                    showPairing || pairBusy -> "Connect devices"
                    sourceRequest != null -> "Transfer download"
                    page == "send_map" -> "Send download map"
                    page == "receive_map" -> "Receive download map"
                    page == "send_parts" -> "Send file parts"
                    page == "receive_parts" -> "Receive file parts"
                    page == "assemble" -> "Assemble file"
                    page == "resume" -> "Resume download"
                    page == "advanced" -> "Advanced options"
                    else -> "File transfer"
                }, modifier = Modifier.weight(1f), fontSize = 21.sp)
                Text("Close",modifier = Modifier.clickable(enabled = canNavigate,onClick = onDismiss).padding(12.dp), fontSize = 16.sp)
            }
            if (notice.isNotBlank()) Text(notice,color = myColors.onBackground, fontSize = 16.sp)
                    if (quickInvitation.isNotBlank()) {
                        Text("Scan with the receiving device", fontSize = 17.sp)
                        ContinuityQuickQr.Display(quickInvitation)
                        ContinuityAction("Copy transfer code", true) {
                            val clip = ClipData.newPlainText("HyperGet transfer code", quickInvitation)
                            if (android.os.Build.VERSION.SDK_INT >= 33)
                                clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                        }
                        ContinuityAction("Cancel sending", true) { offer?.close() }
                    }

            if (activeDownload) ContinuityAction("Pause download", true) { stop = true }
            if (page == "home" && !showPairing && !pairBusy && pendingExternal == null && protectedImport == null) {
                Text("Choose an action", fontSize = 17.sp)
                ContinuityTileRow("Send map", "send", "Receive map", "receive", canNavigate,
                    { goTo("send_map") }, { goTo("receive_map") })
                ContinuityTileRow("Send parts", "upload", "Receive parts", "download", canNavigate,
                    { goTo("send_parts") }, { goTo("receive_parts") })
                ContinuityTileRow("Assemble file", "assemble", "Resume download", "play", canNavigate,
                    { goTo("assemble") }, { goTo("resume") })
                Spacer(Modifier.height(8.dp))
                ContinuityAction("Advanced options", canNavigate) { goTo("advanced") }
            } else if (showPairing || pairBusy) {
                Text("Connect a device")
                if (pairComparison != null) {
                    val comparison = requireNotNull(pairComparison)
                    Text(comparison.first)
                    Text(comparison.second, fontSize = 28.sp)
                    Text("Check that both devices show the same number.")
                    ContinuityAction("Numbers match", pairDecision != null) { pairDecision?.complete(true) }
                    ContinuityAction("Cancel pairing", true) { cancelPairing() }
                } else if (pairBusy) {
                    ContinuityAction("Cancel pairing", true) { cancelPairing() }
                } else {
                    ContinuityAction("Receive · Make visible", store != null) { beginPairing() }
                    ContinuityAction("Send · Find nearby devices", !busy) {
                        runOperation {
                            nearbyPairDevices = ContinuityPairingDiscovery.search(context.applicationContext)
                            if (nearbyPairDevices.isEmpty()) notice = "No devices found. On the other device, tap Make this device available."
                        }
                    }
                    for (nearby in nearbyPairDevices) ContinuityAction(nearby.label + "  ›", !busy) { beginPairing(nearby) }
                    ContinuityAction("Back", !busy) { showPairing = false }
                }
            } else {
            if (page == "advanced" && peerVault != null && !busy)
                ContinuityAction("Connect a device", true) { showPairing = true }
            if (page == "receive_map" && sourceRequest == null && pendingExternal == null && protectedImport == null) {
                Text("Scan the QR on the sending device.", fontSize = 16.sp)
                ContinuityAction("Scan QR", canNavigate && store != null) {
                    try { scanParts.launch(null) }
                    catch (_: Exception) { notice = "Camera unavailable. Paste the transfer code instead." }
                }
                ContinuityAction("Open map file", canNavigate && store != null) { open.launch(arrayOf("*/*")) }
                Text("Or paste transfer code", fontSize = 15.sp)
                ContinuityInput(partsTicket, { partsTicket = it }, canNavigate)
                ContinuityAction("Receive map", canNavigate && store != null && partsTicket.isNotBlank()) { receiveQuickParts(partsTicket) }
            }
            if (page == "receive_parts" && sourceRequest == null && pendingExternal == null) {
                Text("Scan the QR on the sending device.", fontSize = 16.sp)
                ContinuityAction("Scan QR", canNavigate && store != null) {
                    try { scanParts.launch(null) }
                    catch (_: Exception) { notice = "Camera unavailable. Paste the transfer code instead." }
                }
                ContinuityAction("Open parts file", canNavigate && store != null) { bundleOpen.launch(arrayOf("*/*")) }
                Text("Or paste transfer code", fontSize = 15.sp)
                ContinuityInput(partsTicket, { partsTicket = it }, canNavigate)
                ContinuityAction("Receive parts", canNavigate && store != null && partsTicket.isNotBlank()) { receiveQuickParts(partsTicket) }
            }
            if (page == "send_map" && sourceRequest == null) {
                Text("Choose an active download or an existing map.", fontSize = 16.sp)
                for ((id, name) in existing.take(50)) {
                    ContinuityAction(name, canNavigate && store != null) {
                        sourceRequest = Triple(id,name,"choose")
                        page = "transfer"
                    }
                }
            }
            sourceRequest?.let { request ->
                Text(request.second)
                if (request.third == "choose") {
                    ContinuityTileRow("Continue elsewhere", "send", "Download together", "assemble", canNavigate,
                        { sourceRequest = request.copy(third = "handoff") },
                        { sourceRequest = request.copy(third = "joint") })
                } else {
                    Text("Connect both devices to the same Wi-Fi or hotspot.", fontSize = 16.sp)
                    ContinuityAction("Send by QR", canNavigate && store != null) {
                        runOperation {
                            val s = requireNotNull(store)
                            val id = "${s.deviceId}:${request.first}"
                            if (withContext(Dispatchers.IO) { s.load(id) } == null) {
                                val manager = GlobalContext.get().get<DownloadManager>()
                                val item = manager.getDownloadList().firstOrNull { it.id == request.first } as? HttpDownloadItem
                                    ?: error("Original HTTP download unavailable")
                                val source = ContinuitySourceContext.from(item)
                                manager.exportContinuityPassport(request.first,id,s.deviceId,System.currentTimeMillis(),
                                    onCaptured = { passport,file ->
                                        source.validate(passport); sourceVault.save(id,source); s.registerOriginal(passport,file)
                                    })
                            }
                            selected = id
                            refresh()
                            offerQuickMap(id,request.third)
                            sourceRequest = null
                            page = "home"
                        }
                    }
                    ContinuityAction(if (showAdvanced) "Hide other methods" else "Other methods", canNavigate) { showAdvanced = !showAdvanced }
                    if (showAdvanced) {
                    Text(if (request.third == "handoff") "Choose destination" else "Choose a device to share the download")
                    if (trustedIds.isEmpty()) Text("Open Receive on the other device.", fontSize = 16.sp)
                    for (id in trustedIds) {
                        ContinuityAction(peerLabel(id) + if (trustedPeer == id) " · selected" else "", !busy) {
                            trustedPeer = id
                            handoffTarget = id
                            peerIds = id
                        }
                    }
                    ContinuityAction("Find nearby device", !busy && peerVault != null) {
                        showPairing = true
                        runOperation {
                            nearbyPairDevices = ContinuityPairingDiscovery.search(context.applicationContext)
                            if (nearbyPairDevices.isEmpty()) notice = "Open Receive on the other device and try again."
                        }
                    }
                    if (showAdvanced) {
                        Text("Device ID")
                        ContinuityInput(if (request.third == "handoff") handoffTarget else peerIds, {
                            if (request.third == "handoff") handoffTarget = it else peerIds = it
                        }, !busy)
                    }
                    Text("Preparing pauses this download and protects its existing parts.")
                    }
                    ContinuityAction("Back", canNavigate) {
                        sourceRequest = request.copy(third = "choose")
                        showAdvanced = false
                    }
                }
                if (request.third != "choose" && showAdvanced) ContinuityAction("Next", !busy && !remoteListening && !liveRunning && store != null &&
                    request.third != "choose" && (if (request.third == "handoff") handoffTarget.isNotBlank() || trustedPeer != null else peerIds.isNotBlank() || trustedPeer != null)) {
                    runOperation {
                        val s = requireNotNull(store)
                        val id = "${s.deviceId}:${request.first}"
                        val saved = withContext(Dispatchers.IO) { s.load(id) }
                        if (saved == null) {
                            val manager = GlobalContext.get().get<DownloadManager>()
                            val item = manager.getDownloadList().firstOrNull { it.id == request.first } as? HttpDownloadItem
                                ?: error("Original HTTP download unavailable")
                            val source = ContinuitySourceContext.from(item)
                            manager.exportContinuityPassport(request.first,id,s.deviceId,System.currentTimeMillis(),
                                onCaptured = { passport,file ->
                                    source.validate(passport)
                                    sourceVault.save(id,source)
                                    s.registerOriginal(passport,file)
                                })
                        }
                        selected = id
                        url = sourceFor(id)?.url.orEmpty()
                        showTaskList = false
                        refresh()
                        val current = withContext(Dispatchers.IO) { requireNotNull(s.load(id)) }
                        val allocation = current.jointPlan
                        confirmHandoff = request.third == "handoff" &&
                            (allocation == null || allocation.devices.first().id == s.deviceId)
                        showJointSetup = request.third == "joint" && allocation == null
                        if (handoffTarget.isBlank()) handoffTarget = trustedPeer.orEmpty()
                        if (peerIds.isBlank()) peerIds = trustedPeer.orEmpty()
                        sourceRequest = null
                        page = if (request.third == "handoff") "handoff" else "joint"
                        showAdvanced = false
                        notice = "Ready to send."
                    }
                }
                ContinuityAction("Resume on this device", !busy && store != null) { confirmLocalRecovery = true }
                if (confirmLocalRecovery) {
                    Text("Only continue if no passport or parts were sent to another device. All existing file bytes will be retained.")
                    ContinuityAction("Confirm local recovery", !busy) {
                        runOperation {
                            val s = requireNotNull(store)
                            val id = "${s.deviceId}:${request.first}"
                            withContext(Dispatchers.IO) { s.retireUnsharedOriginal(id) }
                            val manager = GlobalContext.get().get<DownloadManager>()
                            manager.releaseContinuityProtection(request.first, id)
                            manager.resume(request.first)
                            confirmLocalRecovery = false
                            sourceRequest = null
                            page = "home"
                            refresh()
                            notice = "Download resumed. Existing parts retained."
                        }
                    }
                    ContinuityAction("Keep protected", !busy) { confirmLocalRecovery = false }
                }
                ContinuityAction("Cancel", !busy) { onDismiss() }
            }
            pendingExternal?.let { uri ->
                Text("Incoming Continuity file")
                Text("Only import a passport or archive from a device you trust. Nothing is downloaded from the internet automatically.")
                ContinuityAction("Inspect shared file", !busy && !remoteListening && !liveRunning && store != null) {
                    runOperation {
                        previewPassport = null; externalArchiveReady = false
                        val result = withContext(Dispatchers.IO) {
                            require(uri.scheme == "content")
                            requireNotNull(context.contentResolver.openInputStream(uri)).buffered().use { input ->
                                input.mark(4)
                                val prefix = ByteArray(4)
                                java.io.DataInputStream(input).readFully(prefix)
                                input.reset()
                                if (ContinuityBundle.hasArchivePrefix(prefix)) null else input.readPassport()
                            }
                        }
                        if (result == null) {
                            notice = "Part archive detected. Confirm importing its verified file parts below."
                            previewPassport = null
                            // Keep URI permission; read the actual archive only after explicit confirmation.
                            externalArchiveReady = true
                        } else if (ContinuityTransferEnvelope.isEnvelope(result) && ContinuityTransferEnvelope.route(result).sender.isNotBlank()) {
                            val imported = acceptEnvelope(result)
                            selected = imported.passport.manifest.downloadId
                            url = sourceFor(requireNotNull(selected))?.url.orEmpty()
                            pendingExternal = null; showTaskList = false; showLinkEditor = false
                            refresh()
                            page = "resume"
                            notice = "Download received. Tap Resume."
                        } else if (ContinuityProtectedPassport.isProtected(result) || ContinuityTransferEnvelope.isEnvelope(result)) {
                            protectedImport = result; unlockCode = ""
                            pendingExternal = null
                            notice = "Protected passport detected. Unlock to import."
                        } else {
                            withContext(Dispatchers.IO) { ContinuityDocumentCodec.decode(result) }
                            previewPassport = result
                            notice = "Passport inspected. Review the file and confirm import."
                        }
                    }
                }
                if (externalArchiveReady) {
                    ContinuityAction("Import verified .hgparts archive", !busy && store != null) {
                        runOperation {
                            val s = requireNotNull(store)
                            val imported = withContext(Dispatchers.IO) {
                                requireNotNull(context.contentResolver.openInputStream(uri)).buffered().use {
                                    ContinuityBundle.read(s,it)
                                }
                            }
                            selected = imported.passport.manifest.downloadId
                            localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(imported.passport.manifest.downloadId) }
                            pendingExternal = null; externalArchiveReady = false
                            refresh()
                            page = "assemble"
                            notice = "Parts received and verified."
                        }
                    }
                }
                previewPassport?.let { bytes ->
                    val preview = remember(bytes) { ContinuityDocumentCodec.decode(bytes) }
                    val p = preview.passport
                    Text(p.manifest.fileName)
                    Text("${continuitySize(p.validate().downloadedBytes)} / ${continuitySize(p.manifest.fileSize)}")
                    ContinuityAction("Confirm passport import", !busy && store != null) {
                        runOperation {
                            val s = requireNotNull(store)
                            val imported = withContext(Dispatchers.IO) { s.importPassport(bytes) }
                            selected = imported.passport.manifest.downloadId
                            url = sourceFor(requireNotNull(selected))?.url.orEmpty(); localVerified = null; showJointSetup = false
                            showTaskList = false; showLinkEditor = url.isBlank()
                            pendingExternal = null; previewPassport = null
                            refresh()
                            notice = "Passport imported. No download has started."
                        }
                    }
                }
                ContinuityAction("Dismiss shared file", !busy) {
                    pendingExternal = null; previewPassport = null; externalArchiveReady = false
                }
            }
            if (unreadableTasks > 0) Text("$unreadableTasks task record(s) cannot be read. Their files were retained; healthy tasks remain available.")
            if (showAdvanced) {
            ContinuityAction(if (showPreferences) "Hide Continuity settings" else "Continuity settings",
                !busy && !remoteListening && !liveRunning) { showPreferences = !showPreferences }
            if (showPreferences) {
                Text("Local preferences · ordinary downloads are unaffected")
                ContinuityAction("Discoverable offers · " + if (preferences.discoverable) "On" else "Off", !busy) {
                    runOperation {
                        val updated = preferences.copy(discoverable = !preferences.discoverable)
                        withContext(Dispatchers.IO) { updated.save(context) }
                        preferences = updated; advertiseOffer = updated.discoverable
                    }
                }
                ContinuityAction("Unmetered HTTP downloads only · " + if (preferences.unmeteredDownloadOnly) "On" else "Off", !busy) {
                    runOperation {
                        val updated = preferences.copy(unmeteredDownloadOnly = !preferences.unmeteredDownloadOnly)
                        withContext(Dispatchers.IO) { updated.save(context) }
                        preferences = updated
                    }
                }
                ContinuityAction("Low-battery protection (15%) · " + if (preferences.batteryProtection) "On" else "Off", !busy) {
                    runOperation {
                        val updated = preferences.copy(batteryProtection = !preferences.batteryProtection)
                        withContext(Dispatchers.IO) { updated.save(context) }
                        preferences = updated
                    }
                }
                ContinuityAction("Live sync interval · ${preferences.syncIntervalMillis / 1000}s", !busy) {
                    runOperation {
                        val updated = preferences.copy(syncIntervalMillis =
                            if (preferences.syncIntervalMillis == 3000L) 1000L else 3000L)
                        withContext(Dispatchers.IO) { updated.save(context) }
                        preferences = updated
                    }
                }
                Text("Automatic assembly and deletion remain off. All source parts are kept until you explicitly release them.")
            }
            }
            if (showAdvanced) ContinuityAction("Import .hget", !busy && !remoteListening && !liveRunning && store != null) { open.launch(arrayOf("*/*")) }
            if (protectedImport != null) {
                Text("Unlock protected passport")
                BasicTextField(unlockCode, { unlockCode = it }, enabled = !busy,
                    singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    textStyle = TextStyle(color = myColors.onBackground),
                    modifier = Modifier.fillMaxWidth().background(myColors.surface).padding(12.dp))
                ContinuityAction("Unlock and import", !busy && !remoteListening && !liveRunning && unlockCode.isNotBlank()) {
                    val bytes = requireNotNull(protectedImport)
                    val code = unlockCode
                    runOperation {
                        val s = requireNotNull(store)
                        val imported = if (ContinuityTransferEnvelope.isEnvelope(bytes)) acceptEnvelope(bytes,code) else withContext(Dispatchers.IO) {
                            val opened = ContinuityProtectedPassport.open(bytes, code)
                            val state = s.importPassport(ContinuityDocumentCodec.encode(opened.document))
                            sourceVault.save(state.passport.manifest.downloadId,ContinuitySourceContext(opened.url))
                            state
                        }
                        selected = imported.passport.manifest.downloadId
                        url = sourceFor(requireNotNull(selected))?.url.orEmpty(); localVerified = null; showJointSetup = false; newJoint = false
                        showTaskList = false; showLinkEditor = false
                        protectedImport = null; unlockCode = ""
                        refresh()
                        page = "resume"; showAdvanced = false
                        notice = "Download received. Tap Resume."
                    }
                }
                ContinuityAction("Discard protected document", !busy) { protectedImport = null; unlockCode = "" }
            }
            if (exportCode.isNotEmpty()) {
                Text("Private unlock code · share separately from .hget")
                Text(exportCode)
                ContinuityAction("Copy unlock code", !busy) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("HyperGet private unlock code", exportCode)
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        clip.description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    }
                    clipboard.setPrimaryClip(clip)
                }
                ContinuityAction("Hide unlock code", !busy) { exportCode = "" }
            }
            if (!assemblyView && showAdvanced) {
                Text("Download Together")
                ContinuityAction("Copy my device ID", !busy && store != null) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("HyperGet device ID", requireNotNull(store).deviceId))
                    notice = "Device ID copied. This identifies an assignment; it is not an authentication secret."
                }
                Text("Import .hget to join a shared plan or update progress.")
                ContinuityAction(if (newJoint && !newRemote) "Cancel new download" else "New shared download", !busy && !remoteListening && !liveRunning && store != null) {
                    newJoint = !(newJoint && !newRemote)
                    newRemote = false
                    newLink = ""; newName = ""; newPeers = ""
                }
                ContinuityAction(if (newJoint && newRemote) "Cancel remote download" else "Download on another device", !busy && !remoteListening && !liveRunning && store != null) {
                    newJoint = !(newJoint && newRemote)
                    newRemote = newJoint
                    newLink = ""; newName = ""; newPeers = trustedPeer.orEmpty()
                }
                if (newJoint) {
                    Text("Direct HTTP(S) link")
                    ContinuityInput(newLink, { newLink = it }, !busy)
                    Text("File name")
                    ContinuityInput(newName, { newName = it }, !busy)
                    Text(if (newRemote) "Target device ID · all bytes assigned to this device"
                        else "Other device IDs, separated by commas · equal initial split")
                    ContinuityInput(newPeers, { newPeers = it }, !busy)
                    ContinuityAction(if (newRemote) "Create protected remote download passport" else "Create shared download and passport",
                        !busy && newLink.isNotBlank() && newName.isNotBlank() && newPeers.isNotBlank()) {
                        val link = newLink.trim()
                        val name = newName.trim()
                        val peers = newPeers
                        val remote = newRemote
                        runOperation {
                            val s = requireNotNull(store)
                            val result = withContext(Dispatchers.IO) {
                                val client = OkHttpClient.Builder()
                                    .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
                                val passport = ContinuitySourceProbe.create(client, link, name)
                                val id = passport.manifest.downloadId
                                if (remote) {
                                    val target = peers.trim()
                                    val created = s.createRemoteDownload(passport, target)
                                    val doc = ContinuityPassportDocument(created.passport, created.jointPlan, freezes = created.freezes)
                                    val sealed = ContinuityProtectedPassport.seal(doc, link)
                                    Triple(id, sealed.bytes, sealed.code)
                                } else {
                                    val devices = listOf(JointDevice(s.deviceId)) + peers.split(',').map { JointDevice(it.trim()) }
                                    require(devices.size in 2..32 && devices.map { it.id }.distinct().size == devices.size)
                                    val created = ContinuityJointPlan.create(passport, devices, JointMode.EQUAL)
                                    s.activateJointPlan(created)
                                    Triple(id, s.exportPassport(id), "")
                                }
                            }
                            selected = result.first
                            url = link
                            localVerified = null; showJointSetup = false
                            newJoint = false; newRemote = false; newLink = ""; newName = ""; newPeers = ""
                            exportCode = result.third; pendingExport = result.second
                            refresh()
                            save.launch("continuity.hget")
                        }
                    }
                }
            }
            if (assemblyView && showAdvanced) ContinuityAction("Import parts from file (.hgparts)", !busy && store != null) {
                bundleOpen.launch(arrayOf("*/*"))
            }
            if (peerVault != null && showAdvanced) {
                Text("Trusted devices")
                Text("Pair once using a private code. Verify the full device ID in person or through a trusted channel.")
                if (!assemblyView) {
                    Text("Other device ID")
                    ContinuityInput(pairingTarget, { pairingTarget = it }, !busy)
                    ContinuityAction("Create private pairing code", !busy && !remoteListening && !liveRunning && pairingTarget.isNotBlank()) {
                        val target = pairingTarget.trim()
                        runOperation {
                            val credential = ContinuityPeerCredential.create(requireNotNull(store).deviceId, target)
                            val vault = requireNotNull(peerVault)
                            trustedIds = withContext(Dispatchers.IO) { vault.save(credential); vault.ids() }
                            pairingCode = credential.privateCode()
                            pairingTarget = ""; trustedPeer = target
                            notice = "Credential saved. Trust is not confirmed until the peer accepts and connects."
                        }
                    }
                    if (pairingCode.isNotBlank()) {
                        Text("Private pairing code · do not send publicly")
                        ContinuityAction("Copy pairing code", !busy) {
                            val clip = ClipData.newPlainText("HyperGet private pairing code", pairingCode)
                            if (android.os.Build.VERSION.SDK_INT >= 33)
                                clip.description.extras = android.os.PersistableBundle().apply {
                                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                                }
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                        }
                        ContinuityAction("Hide pairing code", !busy) { pairingCode = "" }
                    }
                    Text("Accept private pairing code")
                    BasicTextField(pairingInput, { pairingInput = it }, enabled = !busy, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        textStyle = TextStyle(color = myColors.onBackground),
                        modifier = Modifier.fillMaxWidth().background(myColors.surface).padding(12.dp))
                    ContinuityAction("Accept pairing", !busy && !remoteListening && !liveRunning && pairingInput.isNotBlank()) {
                        val code = pairingInput.trim()
                        runOperation {
                            val credential = ContinuityPeerCredential.accept(requireNotNull(store).deviceId, code)
                            val vault = requireNotNull(peerVault)
                            trustedIds = withContext(Dispatchers.IO) { vault.save(credential); vault.ids() }
                            pairingInput = ""; trustedPeer = credential.peerId
                            notice = "Pair credential saved. Each connection must authenticate."
                        }
                    }
                }
                ContinuityAction("Use one-time invitation", !busy && !remoteListening && !liveRunning) { trustedPeer = null; armRemoteStart = false; remoteStatus = null }
                for (id in trustedIds) {
                    ContinuityAction(peerLabel(id) + if (trustedPeer == id) " · selected" else "", !busy && !remoteListening && !liveRunning) {
                        trustedPeer = id; confirmRevoke = null; armRemoteStart = false; remoteStatus = null
                    }
                    if (!assemblyView) {
                        ContinuityAction("Forget " + peerLabel(id), !busy && !remoteListening && !liveRunning) { confirmRevoke = id }
                        if (confirmRevoke == id) {
                            Text("Remove this device's local trust? Existing parts remain intact. The other device should forget this pairing too.")
                            ContinuityAction("Cancel", !busy) { confirmRevoke = null }
                            ContinuityAction("Confirm forget", !busy && !remoteListening && !liveRunning) {
                                runOperation {
                                    val vault = requireNotNull(peerVault)
                                    trustedIds = withContext(Dispatchers.IO) { vault.revoke(id); vault.ids() }
                                    if (trustedPeer == id) trustedPeer = null
                                    confirmRevoke = null; pairingCode = ""
                                    notice = "Local trust removed."
                                }
                            }
                        }
                    }
                }
            }
            if (sourceRequest == null && page != "home" && page != "receive_map" && page != "receive_parts") {
            if (tasks.size > 1 || showTaskList && current == null) ContinuityAction(if (showTaskList) "Hide files" else "Choose file (${tasks.size})", !busy) { showTaskList = !showTaskList }
            if (tasks.isEmpty() && store != null) Text(if (assemblyView)
                "No files yet. Receive parts first." else "No saved download maps yet.", fontSize = 16.sp)
            val queue = remember(tasks, store?.deviceId, unreadableTasks) {
                ContinuityQueueSummary.from(tasks, store?.deviceId.orEmpty(), unreadableTasks)
            }
            if (showTaskList && tasks.size > 1 && showAdvanced) {
                Text("${queue.unfinished} unfinished · ${queue.pendingAssembly} awaiting assembly")
                ContinuityInput(taskSearch, { taskSearch = it }, !busy && !remoteListening && !liveRunning)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (filter in listOf("All","Pending","Assembly","Saved")) {
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(if (taskFilter == filter) myColors.surface else myColors.background)
                            .clickable(enabled = !busy && !remoteListening && !liveRunning) { taskFilter = filter }
                            .padding(8.dp)) { Text(filter) }
                    }
                }
            }
            val matching = queue.entries.filter { entry ->
                entry.name.contains(taskSearch, ignoreCase = true) && when (taskFilter) {
                    "Pending" -> entry.status != ContinuityQueueStatus.SAVED_PREVIOUSLY
                    "Assembly" -> entry.status == ContinuityQueueStatus.AWAITING_ASSEMBLY
                    "Saved" -> entry.status == ContinuityQueueStatus.SAVED_PREVIOUSLY
                    else -> true
                }
            }
            val taskMap = remember(tasks) { tasks.associateBy { it.passport.manifest.downloadId } }
            val visibleTasks = (if (assemblyView) matching.sortedByDescending {
                it.status == ContinuityQueueStatus.AWAITING_ASSEMBLY
            } else matching).mapNotNull { taskMap[it.id] }
            for (task in visibleTasks.filter { showTaskList && tasks.size > 1 && it.passport.manifest.downloadId != selected }) {
                val m = task.passport.manifest
                val state = when {
                    task.lastAssembly != null -> " · saved previously"
                    task.passport.validate().allBytesClaimed -> " · awaiting assembly"
                    task.freezes.any { it.deviceId == store?.deviceId } -> " · waiting for peer"
                    task.localPaused -> " · paused"
                    else -> " · ready / incomplete"
                }
                ContinuityAction(m.fileName + state + if (selected == m.downloadId) " · selected" else "", !busy && !remoteListening && !liveRunning) {
                    selected = m.downloadId; url = ""; showTaskList = false; showLinkEditor = false; localVerified = null; assemblyProgress = null; confirmDiscardCheckpoint = false; confirmRelease = false; showJointSetup = false; rebalanceDevices = ""; remoteStatus = null; remoteNotice = ""; armRemoteStart = false; confirmHandoff = false; handoffTarget = ""; liveInput = ""; liveNotice = ""
                }
            }
            if (current != null) {
                val m = current.passport.manifest
                val coverage = remember(current.passport) { current.passport.validate() }
                val percent = (coverage.downloadedBytes.toDouble() / m.fileSize * 100).toInt()
                Text(m.fileName, fontSize = 18.sp)
                Text("$percent% · ${continuitySize(coverage.downloadedBytes)} / ${continuitySize(m.fileSize)}", fontSize = 16.sp)
                DeviceProgress(coverage, store?.deviceId, activeDownload || assemblyPreparing, showAdvanced, false)
                if (showAdvanced) Text(when {
                    current.lastAssembly != null -> "Saved and verified previously · output may have been moved"
                    coverage.allBytesClaimed -> "All bytes claimed · awaiting verified assembly"
                    else -> "Missing ranges remain"
                })
                if (page == "send_map") {
                    if (current.jointPlan != null || coverage.allBytesClaimed)
                        ContinuityAction("Send map by QR", canNavigate) { runOperation { offerQuickMap(m.downloadId, "update") } }
                    if (current.jointPlan == null && !coverage.allBytesClaimed) {
                        ContinuityTileRow("Continue elsewhere", "send", "Download together", "assemble", canNavigate,
                            { runOperation { offerQuickMap(m.downloadId, "handoff") } },
                            { runOperation { offerQuickMap(m.downloadId, "joint") } })
                    }
                }
                if (page == "send_parts") {
                    ContinuityAction("Send over Wi-Fi · QR", canNavigate && store != null) {
                        runOperation {
                            val s = requireNotNull(store)
                            val address = withContext(Dispatchers.IO) { ContinuityPairingDiscovery.localAddress()?.hostAddress }
                                ?: throw ContinuityFetchException("Connect both devices to Wi-Fi or hotspot.")
                            val active = withContext(Dispatchers.IO) { ContinuityLan.offer(address) }
                            offer = active
                            quickInvitation = ContinuityQuickQr.ticket(m.downloadId, active.code)
                            try {
                                withContext(Dispatchers.IO) { active.serve(s, m.downloadId) }
                                refresh()
                                notice = "Parts sent."
                            } finally {
                                active.close()
                                offer = null
                                quickInvitation = ""
                            }
                        }
                    }
                    ContinuityAction("Save parts file", canNavigate) {
                        pendingBundle = m.downloadId
                        bundleSave.launch("continuity.hgparts")
                    }
                }
                val plan = current.jointPlan
                val frozen = current.freezes.any { it.deviceId == store?.deviceId }
                val myNext = if (plan != null && store != null && !frozen)
                    plan.nextRange(requireNotNull(store).deviceId, coverage) else null
                val canHandoff = plan == null || (plan.devices.first().id == store?.deviceId &&
                    plan.devices.filter { it.id != store?.deviceId }.all { worker ->
                        current.freezes.any { it.deviceId == worker.id }
                    })
                val recoveryId = m.downloadId.takeIf { it.startsWith("${store?.deviceId}:") }
                    ?.substringAfterLast(':')?.toLongOrNull()
                if ((page == "resume" || showAdvanced) && plan == null && current.originalSource != null && recoveryId != null) {
                    ContinuityAction("Resume on this device", !busy && !remoteListening && !liveRunning) { confirmLocalRecovery = true }
                    if (confirmLocalRecovery) {
                        Text("Confirm that no other device received a passport or parts.")
                        ContinuityAction("Confirm local recovery", !busy) {
                            runOperation {
                                val s = requireNotNull(store)
                                withContext(Dispatchers.IO) { s.retireUnsharedOriginal(m.downloadId) }
                                val manager = GlobalContext.get().get<DownloadManager>()
                                manager.releaseContinuityProtection(recoveryId, m.downloadId)
                                manager.resume(recoveryId)
                                confirmLocalRecovery = false
                                confirmHandoff = false
                                showJointSetup = false
                                refresh()
                                notice = "Local resume requested. Original bytes retained."
                            }
                        }
                        ContinuityAction("Keep protected", !busy) { confirmLocalRecovery = false }
                    }
                }
                if ((page == "resume" || showAdvanced) && !assemblyView && !coverage.allBytesClaimed && !frozen && (plan == null || myNext != null)) {
                    if (url.isBlank() || showLinkEditor) {
                        Text(if (url.isBlank()) "Source link needed for this older transfer" else "Update source link")
                        ContinuityInput(url, { url = it }, !busy)
                    }
                    ContinuityAction(if (activeDownload) "Downloading…" else "Resume download", !busy && !remoteListening && url.isNotBlank()) {
                        val link = url
                        runOperation(allowLive = true) { downloadAssigned(m.downloadId, link, clearPause = true) }
                    }
                    if (url.isNotBlank() && !activeDownload) ContinuityAction(if (showLinkEditor) "Hide link" else "Update link", !busy) { showLinkEditor = !showLinkEditor }
                }
                if ((page == "handoff" || showAdvanced) && !assemblyView && !coverage.allBytesClaimed && canHandoff) {
                    if (showAdvanced) ContinuityAction(if (confirmHandoff) "Cancel handoff" else "Continue on another device",
                        !busy && !remoteListening && !liveRunning) { confirmHandoff = !confirmHandoff }
                    if (confirmHandoff) {
                        Text(if (handoffTarget.isBlank()) "Choose a device first."
                            else "To · " + peerLabel(handoffTarget), fontSize = 17.sp)
                        if (showAdvanced) {
                            Text("Target device ID")
                            ContinuityInput(handoffTarget, { handoffTarget = it }, !busy)
                        }
                        trustedPeer?.let { peer ->
                            ContinuityAction("Use selected trusted device", !busy) { handoffTarget = peer }
                        }
                        ContinuityAction("Transfer download", !busy && handoffTarget.isNotBlank()) {
                            runOperation {
                                val source = requireNotNull(sourceFor(m.downloadId) ?: url.trim().takeIf { it.isNotBlank() }?.let { ContinuitySourceContext(it) })
                                source.validate(current.passport)
                                withContext(Dispatchers.IO) { sourceVault.save(m.downloadId,source) }
                                pendingHandoff = m.downloadId to handoffTarget.trim()
                                pendingExport = null
                                exportCode = ""
                                save.launch("continuity.hget")
                            }
                        }
                    }
                }
                if ((page == "joint" || showAdvanced) && !assemblyView && !coverage.allBytesClaimed && plan == null) {
                    if (showAdvanced) ContinuityAction(if (showJointSetup) "Cancel shared setup" else "Download Together", !busy) {
                        showJointSetup = !showJointSetup
                    }
                    if (showJointSetup) {
                        Text("Share the remaining download. Each device receives its own parts.")
                        if (showAdvanced || jointMode != JointMode.EQUAL) {
                        for (mode in JointMode.entries) {
                            val name = when (mode) {
                                JointMode.EQUAL -> "Equal split"
                                JointMode.CUSTOM -> "Custom ratio"
                                JointMode.WEIGHTED -> "Speed-weighted split (manual speed estimates)"
                            }
                            ContinuityAction(name + if (jointMode == mode) " · selected" else "", !busy) {
                                jointMode = mode
                            }
                        }
                        if (jointMode != JointMode.EQUAL) {
                            Text("This device weight (positive whole number)")
                            ContinuityInput(localWeight, { localWeight = it }, !busy)
                        }
                        Text(if (jointMode == JointMode.EQUAL) "Other device IDs, separated by commas" else
                            "Other device IDs and weights: ID=weight,ID=weight")
                        ContinuityInput(peerIds, { peerIds = it }, !busy)
                        } else Text(if (peerIds.isBlank()) "Choose a device first." else "Device · " + peerIds.split(',').joinToString(", ") { peerLabel(it.trim()) }, fontSize = 16.sp)
                        ContinuityAction("Create shared download", !busy && peerIds.isNotBlank()) {
                            val peers = peerIds
                            val mode = jointMode
                            val weight = localWeight
                            runOperation {
                                val s = requireNotNull(store)
                                val source = requireNotNull(sourceFor(m.downloadId)) { "Update the source link first" }
                                val sealed = withContext(Dispatchers.IO) {
                                    val devices = listOf(JointDevice(s.deviceId,
                                        if (mode == JointMode.EQUAL) 1 else weight.trim().toInt())) +
                                        peers.split(',').map { entry ->
                                            val fields = entry.trim().split('=')
                                            require(fields.size == if (mode == JointMode.EQUAL) 1 else 2)
                                            JointDevice(fields[0].trim(), if (mode == JointMode.EQUAL) 1 else fields[1].trim().toInt())
                                        }
                                    val latest = requireNotNull(s.load(m.downloadId))
                                    val created = ContinuityJointPlan.create(latest.passport, devices, mode)
                                    val target = devices.drop(1).singleOrNull()?.id
                                    val peer = target?.takeIf { it in trustedIds }?.let {
                                        ContinuityPeerVault(context.applicationContext,s.deviceId).load(it)
                                    }
                                    val envelope = ContinuityTransferEnvelope.seal(ContinuityPassportDocument(latest.passport, created),source,peer)
                                    s.activateJointPlan(created)
                                    envelope
                                }
                                pendingExport = sealed.bytes; exportCode = sealed.code.orEmpty()
                                refresh()
                                showJointSetup = false
                                save.launch("continuity.hget")
                            }
                        }
                    }
                }
                if (plan != null && showAdvanced) {
                    Text(when {
                        plan.handoffFrom != null -> "Exclusive handoff · target " + plan.devices.first().id.take(8)
                        plan.devices.size == 1 -> "Single-device continuation · protected allocation"
                        else -> "Shared plan · " + plan.mode.name
                    })
                    for (device in plan.devices) {
                        val assigned = plan.assignments.filter { it.deviceId == device.id }.sumOf { it.range.length }
                        val label = if (device.id == store?.deviceId) "This device" else peerLabel(device.id)
                        Text("$label · ${continuitySize(assigned)}")
                    }
                    if (!assemblyView && !coverage.allBytesClaimed && showAdvanced) {
                        Text("Adaptive balance · coordinated plan change")
                        val coordinator = plan.devices.first().id == store?.deviceId
                        val confirmed = current.freezes.map { it.deviceId }.toSet()
                        Text("Workers stopped: ${confirmed.size} / ${plan.devices.size}")
                        if (current.measuredBytesPerSecond > 0)
                            Text("Measured throughput: ${current.measuredBytesPerSecond / 1024} KiB/s")
                        if (frozen) Text("Your previous allocation is locked. Import the coordinator's successor passport before resuming.")
                        else {
                            ContinuityAction("Freeze my allocation and export .hget", !busy) {
                                runOperation {
                                    val s = requireNotNull(store)
                                    pendingExport = withContext(Dispatchers.IO) {
                                        s.freezeJointPlan(m.downloadId)
                                        s.exportPassport(m.downloadId)
                                    }
                                    exportCode = ""
                                    refresh()
                                    save.launch("continuity.hget")
                                }
                            }
                            Text("Freezing stops further downloads under this plan. All workers must freeze before the coordinator can redistribute.")
                            if (myNext == null)
                                Text("Your assigned ranges are complete. Sync progress with other devices.")
                        }
                        if (coordinator && confirmed.size == plan.devices.size) {
                            Text("New worker IDs (excluding this device), comma separated. Include all devices that should keep downloading.")
                            ContinuityInput(rebalanceDevices, { rebalanceDevices = it }, !busy)
                            ContinuityAction("Keep current participants", !busy) {
                                rebalanceDevices = plan.devices.drop(1).joinToString(",") { it.id }
                            }
                            ContinuityAction("Continue on this device only", !busy && plan.devices.size > 1) {
                                runOperation {
                                    val s = requireNotNull(store)
                                    withContext(Dispatchers.IO) {
                                        s.rebalanceJointPlan(m.downloadId, listOf(s.deviceId))
                                    }
                                    rebalanceDevices = ""
                                    refresh()
                                    notice = "All old workers are frozen. Only this device is assigned the remaining bytes."
                                }
                            }
                            ContinuityAction("Create speed-weighted successor plan", !busy && rebalanceDevices.isNotBlank()) {
                                val ids = rebalanceDevices
                                runOperation {
                                    val s = requireNotNull(store)
                                    pendingExport = withContext(Dispatchers.IO) {
                                        s.rebalanceJointPlan(m.downloadId, listOf(s.deviceId) +
                                            ids.split(',').map { it.trim() })
                                        s.exportPassport(m.downloadId)
                                    }
                                    exportCode = ""
                                    rebalanceDevices = ""
                                    refresh()
                                    save.launch("continuity.hget")
                                    notice = "Successor created. Distribute this passport to all new workers before continuing."
                                }
                            }
                        } else if (coordinator) Text("Collect all freeze acknowledgements via .hget or progress synchronization.")
                    }
                }
                if (showAdvanced && !assemblyView && !activeDownload) ContinuityAction("Send download map", !busy) {
                    runOperation {
                        val s = requireNotNull(store)
                        val source = sourceFor(m.downloadId)
                        val sealed = if (source != null) sealTransfer(m.downloadId,trustedPeer) else null
                        val bytes = sealed?.bytes ?: withContext(Dispatchers.IO) { s.exportPassport(m.downloadId) }
                        exportCode = sealed?.code.orEmpty()
                        val intent = withContext(Dispatchers.IO) { ContinuityShare.prepare(context,bytes) }
                        context.startActivity(android.content.Intent.createChooser(intent,"Share download"))
                        notice = if (exportCode.isNotBlank()) "Share the private unlock code separately." else "Download ready to share."
                    }
                }
                if (showAdvanced) {
                ContinuityAction("Export updated .hget", !busy) {
                    runOperation {
                        exportCode = ""
                        pendingExport = withContext(Dispatchers.IO) {
                            requireNotNull(store).exportPassport(m.downloadId)
                        }
                        save.launch("continuity.hget")
                    }
                }
                ContinuityAction("Share .hget directly", !busy && !remoteListening && !liveRunning) {
                    runOperation {
                        val s = requireNotNull(store)
                        val intent = withContext(Dispatchers.IO) {
                            ContinuityShare.prepare(context,s.exportPassport(m.downloadId))
                        }
                        context.startActivity(android.content.Intent.createChooser(intent,"Share Continuity passport"))
                        notice = "Metadata-only passport ready to share. No file parts are included."
                    }
                }
                if (!assemblyView && url.isNotBlank()) {
                    ContinuityAction("Share protected .hget with current URL", !busy && !remoteListening && !liveRunning) {
                        val link = url.trim()
                        runOperation {
                            val s = requireNotNull(store)
                            val (intent,code) = withContext(Dispatchers.IO) {
                                val doc = ContinuityDocumentCodec.decode(s.exportPassport(m.downloadId))
                                val sealed = ContinuityProtectedPassport.seal(doc,link)
                                ContinuityShare.prepare(context,sealed.bytes) to sealed.code
                            }
                            exportCode = code
                            context.startActivity(android.content.Intent.createChooser(intent,"Share protected passport"))
                            notice = "Send the private unlock code separately."
                        }
                    }
                    ContinuityAction("Export protected .hget with current URL", !busy) {
                        val link = url.trim()
                        runOperation {
                            val s = requireNotNull(store)
                            val sealed = withContext(Dispatchers.IO) {
                                val doc = ContinuityDocumentCodec.decode(s.exportPassport(m.downloadId))
                                ContinuityProtectedPassport.seal(doc, link)
                            }
                            exportCode = sealed.code
                            pendingExport = sealed.bytes
                            save.launch("continuity.hget")
                        }
                    }
                }
                }
                if (page == "assemble" || (assemblyView && showAdvanced)) {
                Text("File assembly", fontSize = 18.sp)
                assemblyProgress?.let { Text("Verified assembly: ${continuitySize(it)} / ${continuitySize(m.fileSize)}") }
                localVerified?.let { Text("On this device: ${continuitySize(it)} / ${continuitySize(m.fileSize)}") }
                if (showAdvanced) ContinuityAction("Check available parts", !busy) {
                    runOperation {
                        localVerified = withContext(Dispatchers.IO) {
                            requireNotNull(store).verifiedLocalBytes(m.downloadId)
                        }
                    }
                }
                val originalId = m.downloadId.takeIf { it.startsWith("${store?.deviceId}:") }
                    ?.substringAfterLast(':')?.toLongOrNull()
                if (showAdvanced && current.originalSource != null && originalId != null && current.lastAssembly != null) {
                    ContinuityAction("Release original download protection", !busy) { confirmRelease = true }
                    if (confirmRelease) {
                        Text("Only release if all other devices no longer need these parts. Reset or delete may destroy them.")
                        ContinuityAction("Keep protected", !busy) { confirmRelease = false }
                        ContinuityAction("Release protection", !busy) {
                            confirmRelease = false
                            runOperation {
                                GlobalContext.get().get<DownloadManager>()
                                    .releaseContinuityProtection(originalId, m.downloadId)
                                notice = "Protection released. Original bytes have not been deleted."
                            }
                        }
                    }
                }
                if (showAdvanced && localVerified != null && localVerified!! < coverage.downloadedBytes) {
                    Text("Repair from source")
                    if (url.isBlank() || showLinkEditor) ContinuityInput(url, { url = it }, !busy)
                    ContinuityAction("Repair one missing local part", !busy && url.isNotBlank()) {
                        val link = url
                        runOperation {
                            val s = requireNotNull(store)
                            val source = sourceFor(m.downloadId)?.copy(url=link.trim()) ?: ContinuitySourceContext(link.trim())
                            localVerified = withContext(Dispatchers.IO) {
                                val fetcher = ContinuityRangeFetcher(OkHttpClient.Builder()
                                    .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build(),source)
                                check(preferences.downloadBlockReason(context) == null) { "Download protection active" }
                                s.repairFirstLocalPart(m.downloadId, link.trim(), fetcher)
                                s.verifiedLocalBytes(m.downloadId)
                            }
                            refresh()
                            notice = "Repair checked against original part digest."
                        }
                    }
                }
                if (showAdvanced) ContinuityAction("Export local parts (.hgparts)", !busy) {
                    pendingBundle = m.downloadId
                    bundleSave.launch("continuity.hgparts")
                }
                if (showAdvanced && trustedIds.size > 1) {
                    for (id in trustedIds) ContinuityAction(peerLabel(id) + if (trustedPeer == id) " · selected" else "", !busy) {
                        trustedPeer = id
                    }
                }
                if (!showAdvanced) ContinuityAction("Receive more parts", canNavigate) { goTo("receive_parts") }
                ContinuityAction("Assemble file", !busy && coverage.allBytesClaimed) {
                    runOperation {
                        val s = requireNotNull(store)
                        val id = m.downloadId
                        notice = "Checking verified parts…"
                        localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(id) }
                        if ((localVerified ?: 0L) < m.fileSize) {
                            if (!showAdvanced) throw ContinuityFetchException("Some file parts are missing. Receive them first.")
                            val peer = trustedPeer ?: trustedIds.singleOrNull()
                                ?: throw ContinuityFetchException("Choose the paired device holding the missing parts.")
                            notice = "Collecting missing parts from " + peerLabel(peer) + "…"
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext,peer)
                                ?: throw ContinuityFetchException("Open the part transfer on " + peerLabel(peer) + " and try again.")
                            withContext(Dispatchers.IO) {
                                ContinuityLan.connectTrusted(s,id,endpoint,requireNotNull(peerVault).load(peer),
                                    false,missingOnly=true)
                            }
                            refresh()
                            localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(id) }
                            if ((localVerified ?: 0L) < m.fileSize)
                                throw ContinuityFetchException("Some parts are still missing. Select another device or import its parts.")
                        }
                        assemblyPreparing = true
                        cancelAssembly.set(false)
                        assemblyProgress = 0L
                        val progress = java.util.concurrent.atomic.AtomicLong(0L)
                        val updater = scope.launch {
                            while (true) {
                                assemblyProgress = progress.get()
                                kotlinx.coroutines.delay(250)
                            }
                        }
                        try {
                            val prepared = withContext(Dispatchers.IO) {
                                s.prepareAssembly(id, checkpoint = { progress.set(it) },
                                    shouldStop = { cancelAssembly.get() })
                            }
                            assemblyProgress = prepared.file.length()
                            notice = "Assembly verified. Choose where to save the final file."
                            pendingAssembly = id
                            assemblySave.launch(m.fileName)
                        } catch (_: ContinuityAssemblyPausedException) {
                            assemblyProgress = progress.get()
                            notice = "Assembly paused. Verified checkpoint and all source parts retained."
                        } finally {
                            updater.cancel()
                            assemblyPreparing = false
                        }
                    }
                }
                if (assemblyPreparing) ContinuityAction("Pause assembly", true) { cancelAssembly.set(true) }
                if (showAdvanced) {
                ContinuityAction("Discard temporary assembly checkpoint", !busy) { confirmDiscardCheckpoint = true }
                if (confirmDiscardCheckpoint) {
                    Text("Discard only the private temporary assembled copy? Original downloaded parts remain unchanged.")
                    ContinuityAction("Keep checkpoint", !busy) { confirmDiscardCheckpoint = false }
                    ContinuityAction("Confirm discard checkpoint", !busy) {
                        runOperation {
                            withContext(Dispatchers.IO) { requireNotNull(store).discardAssemblyCheckpoint(m.downloadId) }
                            confirmDiscardCheckpoint = false
                            assemblyProgress = null
                            notice = "Temporary assembly checkpoint removed. Source parts retained."
                        }
                    }
                }
                ContinuityAction("Check assembly checkpoint", !busy) {
                    runOperation {
                        val staged = withContext(Dispatchers.IO) {
                            requireNotNull(store).assemblyCheckpointBytes(m.downloadId)
                        }
                        notice = "$staged staged bytes. They will be rechecked before resume."
                    }
                }
                }
                }
                if (!assemblyView && trustedPeer != null && showAdvanced) {
                    Text("Live progress sync · trusted device only")
                    Text("Start a temporary session on both devices before downloading. Changed progress and allocation metadata are exchanged automatically; actual file parts stay on their devices.")
                    ContinuityAction("Open live sync session", !busy && !liveRunning && !remoteListening && address.isNotBlank()) {
                        val s = requireNotNull(store)
                        val id = m.downloadId
                        val peer = requireNotNull(trustedPeer)
                        val bindAddress = address
                        liveRunning = true
                        liveNotice = "Opening live session"
                        liveJob = scope.launch {
                            val created = java.util.concurrent.atomic.AtomicReference<ContinuityLan.Offer?>(null)
                            val refreshQueued = java.util.concurrent.atomic.AtomicBoolean(false)
                            try {
                                val active = withContext(Dispatchers.IO) {
                                    ContinuityLan.offerLive(bindAddress, requireNotNull(peerVault).load(peer), s, id)
                                        .also { created.set(it) }
                                }
                                liveResource = active
                                liveEndpoint = active.endpoint
                                liveNotice = "Waiting for the paired device to connect"
                                val registration = if (advertiseOffer) runCatching {
                                    ContinuityDiscovery.advertise(context.applicationContext, active.port, s.deviceId)
                                }.getOrNull() else null
                                val rounds = try {
                                    withContext(Dispatchers.IO) {
                                        active.serveLive(s, id) {
                                            if (refreshQueued.compareAndSet(false, true)) scope.launch {
                                                try { refresh(); liveNotice = "New peer progress received" }
                                                finally { refreshQueued.set(false) }
                                            }
                                        }
                                    }
                                } finally { registration?.close(); active.close() }
                                refresh()
                                liveNotice = "Live session finished · $rounds metadata exchanges"
                            } catch (e: CancellationException) { liveNotice = "Live session closed"; throw e }
                            catch (_: Exception) { liveNotice = "Live session ended. Previously merged progress is retained." }
                            finally {
                                created.getAndSet(null)?.close()
                                liveResource?.close(); liveResource = null; liveEndpoint = ""; liveRunning = false
                            }
                        }
                    }
                    if (liveEndpoint.isNotBlank()) {
                        Text(liveEndpoint)
                        ContinuityAction("Copy live connection address", true) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("HyperGet live address", liveEndpoint))
                        }
                    }
                    ContinuityInput(liveInput, { liveInput = it }, !busy && !liveRunning && !remoteListening)
                    ContinuityAction("Find paired live session", !busy && !liveRunning && !remoteListening) {
                        val peer = requireNotNull(trustedPeer)
                        runOperation {
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext, peer)
                            if (endpoint != null) liveInput = endpoint
                            else liveNotice = "No active paired offer found."
                        }
                    }
                    ContinuityAction("Join live sync session", !busy && !liveRunning && !remoteListening && liveInput.isNotBlank()) {
                        val s = requireNotNull(store)
                        val peer = requireNotNull(trustedPeer)
                        val endpoint = liveInput
                        val id = m.downloadId
                        val client = ContinuityLan.liveClient()
                        liveResource = client
                        liveRunning = true
                        liveNotice = "Connecting to paired device"
                        liveJob = scope.launch {
                            val refreshQueued = java.util.concurrent.atomic.AtomicBoolean(false)
                            try {
                                val rounds = withContext(Dispatchers.IO) {
                                    client.synchronize(s, id, endpoint, requireNotNull(peerVault).load(peer),
                                        intervalMillis = preferences.syncIntervalMillis,
                                        onChanged = {
                                            if (refreshQueued.compareAndSet(false, true)) scope.launch {
                                                try { refresh(); liveNotice = "New peer progress received" }
                                                finally { refreshQueued.set(false) }
                                            }
                                        })
                                }
                                refresh()
                                liveNotice = "Live session finished · $rounds metadata exchanges"
                            } catch (e: CancellationException) { liveNotice = "Live session closed"; throw e }
                            catch (_: Exception) { liveNotice = "Live connection ended. Previously merged progress is retained." }
                            finally {
                                client.close()
                                liveResource = null; liveRunning = false
                            }
                        }
                    }
                    if (liveRunning) ContinuityAction("Stop live sync", true) {
                        liveResource?.close(); liveJob?.cancel()
                    }
                    if (liveNotice.isNotBlank()) Text(liveNotice)
                    Text("Remote controls · trusted device only")
                    Text("Open a one-command session on this device. No background listener runs when it is closed.")
                    ContinuityAction(if (armRemoteStart) "Start on remote resume · armed" else "Start on remote resume · off",
                        !busy && !remoteListening && !liveRunning && url.isNotBlank() && !frozen) {
                        armRemoteStart = !armRemoteStart
                    }
                    ContinuityAction("Allow one remote command (2 minutes)", !remoteListening && !liveRunning && offer == null && address.isNotBlank()) {
                        val s = requireNotNull(store)
                        val id = m.downloadId
                        val peer = requireNotNull(trustedPeer)
                        val link = url
                        val start = armRemoteStart
                        remoteListening = true
                        remoteNotice = ""
                        remoteJob = scope.launch {
                            val created = java.util.concurrent.atomic.AtomicReference<ContinuityLan.Offer?>(null)
                            try {
                                val active = withContext(Dispatchers.IO) {
                                    ContinuityLan.offerRemote(address, requireNotNull(peerVault).load(peer), s, id)
                                        .also { created.set(it) }
                                }
                                remoteOffer = active
                                remoteEndpoint = active.endpoint
                                val registration = if (advertiseOffer) runCatching {
                                    ContinuityDiscovery.advertise(context.applicationContext, active.port, s.deviceId)
                                }.getOrNull() else null
                                val command = try {
                                    withContext(Dispatchers.IO) { active.serveRemote(s, id) }
                                } finally { registration?.close(); active.close() }
                                remoteNotice = "Authenticated command received: " + command.name
                                refresh()
                                if (command == ContinuityRemoteCommand.PAUSE) stop = true
                                remoteOffer = null; remoteEndpoint = ""; remoteListening = false
                                armRemoteStart = false
                                if (command == ContinuityRemoteCommand.RESUME && start && link.isNotBlank() && !busy) {
                                    runOperation { downloadAssigned(id, link, clearPause = false) }
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { remoteNotice = "Remote session closed or command rejected." }
                            finally {
                                created.getAndSet(null)?.close()
                                remoteOffer?.close(); remoteOffer = null; remoteEndpoint = ""; remoteListening = false
                                armRemoteStart = false
                            }
                        }
                    }
                    if (remoteEndpoint.isNotBlank()) {
                        Text(remoteEndpoint)
                        ContinuityAction("Copy remote connection address", true) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("HyperGet remote address", remoteEndpoint))
                        }
                    }
                    if (remoteListening) ContinuityAction("Close remote session", true) {
                        remoteOffer?.close(); remoteJob?.cancel()
                    }
                    Text("Control paired device · paste its remote connection address")
                    ContinuityInput(remoteInput, { remoteInput = it }, !busy && !remoteListening && !liveRunning)
                    ContinuityAction("Find remote device address", !busy && !remoteListening && !liveRunning) {
                        val peer = requireNotNull(trustedPeer)
                        runOperation {
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext, peer)
                            if (endpoint != null) remoteInput = endpoint
                            else remoteNotice = "No active paired offer found."
                        }
                    }
                    for (command in ContinuityRemoteCommand.entries) {
                        ContinuityAction(when (command) {
                            ContinuityRemoteCommand.STATUS -> "Read remote status"
                            ContinuityRemoteCommand.PAUSE -> "Pause remote worker"
                            ContinuityRemoteCommand.RESUME -> "Resume remote worker"
                        }, !busy && !remoteListening && !liveRunning && remoteInput.isNotBlank()) {
                            val code = remoteInput
                            val peer = requireNotNull(trustedPeer)
                            val id = m.downloadId
                            runOperation {
                                remoteStatus = withContext(Dispatchers.IO) {
                                    ContinuityLan.commandRemote(requireNotNull(store), id, code,
                                        requireNotNull(peerVault).load(peer), command)
                                }
                                remoteInput = ""
                                remoteNotice = if (command == ContinuityRemoteCommand.RESUME)
                                    "Remote resume permission granted; download starts only if armed on the other device."
                                    else "Authenticated remote response received."
                            }
                        }
                    }
                    remoteStatus?.let { status ->
                        Text("Last remote status · " + status.deviceId.take(8) +
                            " · ${status.downloadedBytes}/${status.fileSize} bytes")
                        Text(when {
                            status.frozen -> "Remote allocation frozen"
                            status.paused -> "Remote worker paused"
                            !status.hasRemainingAssignment -> "No remaining remote assignment"
                            else -> "Remote worker permitted to download (not proof of active transfer)"
                        })
                    }
                    if (remoteNotice.isNotBlank()) Text(remoteNotice)
                }
                if (assemblyView && showAdvanced) ContinuityAction(if (showLan) "Hide device transfer" else "Transfer parts between devices", !busy) { showLan = !showLan }
                if (showAdvanced) {
                if (trustedIds.isNotEmpty() && !showAdvanced) {
                    for (id in trustedIds) ContinuityAction(peerLabel(id) + if (trustedPeer == id) " · selected" else "", !busy) { trustedPeer = id }
                }
                Text(if (trustedPeer == null) "Choose a paired device" else "Paired device selected")
                ContinuityAction("Search for devices", !busy) {
                    runOperation {
                        discovered = ContinuityDiscovery.search(context.applicationContext)
                        searched = true
                        notice = if (discovered.isEmpty()) "No active offers found. Ask the other device to open an invitation; direct connection still works."
                            else "Nearby offers found. Ask the sender for its private invitation."
                    }
                }
                if (searched) {
                    Text(if (discovered.isEmpty()) "No offers discovered" else "Discovered offers (not verified identities)")
                    for (name in discovered) Text(name)
                }
                ContinuityAction(if (advertiseOffer) "Discoverable during offer · On" else "Discoverable during offer · Off", !busy) {
                    advertiseOffer = !advertiseOffer
                }
                Text(if (assemblyView) "Direct LAN transfer · invitation only" else "Sync progress · metadata only")
                if (showAdvanced || address.isBlank()) ContinuityAction("Find local addresses", !busy) {
                    runOperation {
                        address = withContext(Dispatchers.IO) {
                            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                                .flatMap { it.inetAddresses.toList() }
                                .filterIsInstance<java.net.Inet4Address>()
                                .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
                                ?.hostAddress.orEmpty()
                        }
                        if (address.isBlank()) notice = "No local IPv4 address found. Connect to Wi-Fi or hotspot."
                    }
                }
                if (showAdvanced) {
                    Text("Sender local IPv4 address")
                    ContinuityInput(address, { address = it }, !busy)
                }
                ContinuityAction(if (assemblyView) "Offer my verified parts" else "Create progress sync invitation", !busy && address.isNotBlank()) {
                    runOperation {
                        val s = requireNotNull(store)
                        val peer = trustedPeer
                        val active = withContext(Dispatchers.IO) {
                            if (peer == null) ContinuityLan.offer(address)
                            else ContinuityLan.offerTrusted(address, requireNotNull(peerVault).load(peer),
                                s, m.downloadId, !assemblyView)
                        }
                        offer = active
                        trustedOffer = peer != null
                        invitation = if (peer == null) active.code else active.endpoint
                        val registration = if (advertiseOffer) runCatching {
                            ContinuityDiscovery.advertise(context.applicationContext, active.port, s.deviceId)
                        }.getOrNull() else null
                        try {
                            withContext(Dispatchers.IO) {
                                if (assemblyView) active.serve(s, m.downloadId)
                                else active.serveProgress(s, m.downloadId)
                            }
                            refresh()
                            notice = if (assemblyView) "Local transfer sent. Keep original parts until the other device verifies."
                                else "Progress synchronized. File parts stayed on their original devices."
                        } finally { registration?.close(); active.close(); offer = null; invitation = ""; trustedOffer = false }
                    }
                }
                if (invitation.isNotEmpty()) {
                    Text(if (trustedOffer) "Ready. Select this paired device on the receiver." else "One-use secret invitation. Send privately to the receiving device.")
                    if (!trustedOffer || showAdvanced) {
                    Text(invitation)
                    ContinuityAction("Copy invitation", true) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText(if (trustedOffer) "HyperGet connection address" else "HyperGet LAN invitation", invitation)
                        if (!trustedOffer && android.os.Build.VERSION.SDK_INT >= 33)
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                        clipboard.setPrimaryClip(clip)
                    }
                    }
                    ContinuityAction("Cancel invitation", true) { offer?.close() }
                }
                val selectedPeer = trustedPeer
                if (selectedPeer != null && !showAdvanced) {
                    ContinuityAction(if (assemblyView) "Receive missing parts" else "Sync progress", !busy) {
                        runOperation {
                            val s = requireNotNull(store)
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext, selectedPeer)
                                ?: throw ContinuityFetchException("Paired device is not offering this task. Open the transfer on that device.")
                            val imported = withContext(Dispatchers.IO) {
                                ContinuityLan.connectTrusted(s,m.downloadId,endpoint,
                                    requireNotNull(peerVault).load(selectedPeer),!assemblyView,missingOnly=assemblyView)
                            }
                            refresh()
                            if (assemblyView) localVerified = withContext(Dispatchers.IO) { s.verifiedLocalBytes(imported.passport.manifest.downloadId) }
                            notice = if (assemblyView) "Missing parts received and verified." else "Progress synchronized."
                        }
                    }
                }
                if (selectedPeer != null && showAdvanced) {
                    ContinuityAction("Find paired device address", !busy) {
                        runOperation {
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext, selectedPeer)
                            if (endpoint != null) {
                                incomingCode = endpoint
                                notice = "Address found. Connect to authenticate the paired device."
                            } else {
                                notice = "No matching active offer found. Paste its connection address instead."
                            }
                        }
                    }
                }
                if (trustedPeer == null || showAdvanced) {
                    Text(if (trustedPeer == null) "Receiver: paste invitation" else "Receiver: paste trusted connection address")
                    ContinuityInput(incomingCode, { incomingCode = it }, !busy)
                }
                if (showAdvanced || trustedPeer == null) ContinuityAction(if (assemblyView) "Receive parts over LAN" else "Sync progress with device", !busy && incomingCode.isNotBlank()) {
                    val code = incomingCode
                    incomingCode = ""
                    runOperation {
                        val s = requireNotNull(store)
                        val imported = withContext(Dispatchers.IO) {
                            val peer = trustedPeer
                            val credential = peer?.let { requireNotNull(peerVault).load(it) }
                            if (!assemblyView) {
                                if (credential == null) ContinuityLan.synchronizeProgress(s, m.downloadId, code)
                                else ContinuityLan.connectTrusted(s, m.downloadId, code, credential, true)
                            } else {
                                if (credential == null) ContinuityLan.receiveMissing(s, m.downloadId, code)
                                else ContinuityLan.connectTrusted(s, m.downloadId, code, credential, false, missingOnly = true)
                            }
                        }
                        refresh()
                        if (assemblyView) {
                            localVerified = withContext(Dispatchers.IO) {
                                s.verifiedLocalBytes(imported.passport.manifest.downloadId)
                            }
                        }
                        notice = if (assemblyView) "Local sync complete. Only missing verified parts were requested."
                            else "Both devices exchanged progress without sending file parts."
                    }
                }
            }
            }
            if (showAdvanced && !assemblyView && busy && offer == null) ContinuityAction("Stop after current download chunk", true) { stop = true }
            if (!assemblyView && showAdvanced) {
            Text("Export an existing HTTP download")
            for ((id, name) in existing.take(50)) {
                ContinuityAction("Pause & export · $name", !busy && store != null) {
                    val device = requireNotNull(store).deviceId
                    runOperation {
                        val s = requireNotNull(store)
                        val continuityId = "$device:$id"
                        val saved = withContext(Dispatchers.IO) { s.load(continuityId) }
                        if (saved == null) {
                            GlobalContext.get().get<DownloadManager>().exportContinuityPassport(
                                id, continuityId, device, System.currentTimeMillis(),
                                onCaptured = { passport, file -> s.registerOriginal(passport, file) })
                        }
                        exportCode = ""
                        pendingExport = withContext(Dispatchers.IO) { s.exportPassport(continuityId) }
                        selected = continuityId
                        localVerified = null
                        refresh()
                        save.launch("continuity.hget")
                    }
                }
            }
            }
            }
            }
        }
    }
}

@Composable
private fun ContinuityInput(value: String, change: (String) -> Unit, enabled: Boolean) {
    BasicTextField(value, change, enabled = enabled, singleLine = true,
        textStyle = TextStyle(color = myColors.onBackground),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .hyperGetGlass(8.dp, surface = GlassSurface.Control).padding(10.dp))
}

@Composable
private fun ContinuityAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .hyperGetGlass(12.dp, surface = GlassSurface.Control).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        Text(label, fontSize = 16.sp, color = myColors.onBackground.copy(alpha = if (enabled) 1f else .45f))
    }
}

private fun deviceColor(id: String): Color {
    val palette = listOf(Color(0xFF0D9488), Color(0xFF3B82F6), Color(0xFF8B5CF6),
        Color(0xFFD97706), Color(0xFFDB2777), Color(0xFF65A30D))
    return palette[(id.hashCode() and Int.MAX_VALUE) % palette.size]
}

@Composable
private fun DeviceProgress(coverage: ContinuityCoverage, localId: String?, busy: Boolean, advanced: Boolean, assembly: Boolean) {
    val unique = remember(coverage) { coverage.receipts.distinctBy { it.range } }
    val groups = remember(unique) { unique.groupBy { it.deviceId }.toSortedMap() }
    val total = coverage.fileSize.toDouble()
    val track = myColors.surface
    LiquidProgressClock(busy) {
        Row(Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(8.dp))) {
            for ((id, parts) in groups) {
                val fraction = (parts.sumOf { it.range.length } / total).toFloat()
                if (fraction > 0f) {
                    val color = deviceColor(id)
                    LiquidProgressTrack(1f, listOf(color.copy(alpha = .8f), color),
                        listOf(color.copy(alpha = .5f), color.copy(alpha = .7f)),
                        vivid = busy && id == localId, active = busy && id == localId,
                        modifier = Modifier.weight(fraction).fillMaxHeight(), bubbleCount = 2,
                        compact = true, unfilledTrackColor = track)
                }
            }
            val remaining = ((coverage.fileSize - coverage.downloadedBytes) / total).toFloat()
            if (remaining > 0f) Box(Modifier.weight(remaining).fillMaxHeight().background(track))
        }
    }
    if (advanced) Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
        for (part in unique) {
            val x = (part.range.start / total * size.width).toFloat()
            val end = (part.range.endExclusive / total * size.width).toFloat()
            drawRect(deviceColor(part.deviceId), Offset(x, 0f), Size((end - x).coerceAtLeast(0f), size.height))
        }
    }
    if (advanced || assembly) for ((id, parts) in groups) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(deviceColor(id), RoundedCornerShape(3.dp)))
            Text((if (id == localId) "This device" else "Device " + id.take(8)) +
                " · ${continuitySize(parts.sumOf { it.range.length })}")
        }
    }
}

internal fun continuitySize(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    return when {
        value >= 1_000_000_000L -> String.format(java.util.Locale.ROOT,"%.2f GB",value/1_000_000_000.0)
        value >= 1_000_000L -> String.format(java.util.Locale.ROOT,"%.1f MB",value/1_000_000.0)
        value >= 1_000L -> String.format(java.util.Locale.ROOT,"%.1f KB",value/1_000.0)
        else -> "$value B"
    }
}

@Composable
private fun ContinuityTileRow(first: String, firstIcon: String, second: String, secondIcon: String,
                              enabled: Boolean, onFirst: () -> Unit, onSecond: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ContinuityTile(first, firstIcon, enabled, Modifier.weight(1f), onFirst)
        ContinuityTile(second, secondIcon, enabled, Modifier.weight(1f), onSecond)
    }
}

@Composable
private fun ContinuityTile(label: String, symbol: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = myColors.onBackground.copy(alpha = if (enabled) 1f else .45f)
    Column(modifier.heightIn(min = 116.dp).clip(RoundedCornerShape(18.dp))
        .hyperGetGlass(18.dp, surface = GlassSurface.Control).clickable(enabled = enabled, onClick = onClick)
        .padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.size(38.dp)) {
            val w = size.width; val h = size.height; val line = w * .075f
            fun stroke(x1: Float,y1: Float,x2: Float,y2: Float) =
                drawLine(ink, Offset(w*x1,h*y1), Offset(w*x2,h*y2), line, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            when (symbol) {
                "play" -> {
                    stroke(.28f,.15f,.28f,.85f); stroke(.28f,.15f,.82f,.5f); stroke(.82f,.5f,.28f,.85f)
                }
                "assemble" -> {
                    for (x in listOf(.1f,.53f)) for (y in listOf(.1f,.53f))
                        drawRoundRect(ink, Offset(w*x,h*y), Size(w*.34f,h*.34f),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w*.06f), style = androidx.compose.ui.graphics.drawscope.Stroke(line))
                }
                "send", "receive" -> {
                    stroke(.18f,.12f,.58f,.12f); stroke(.18f,.12f,.18f,.86f); stroke(.18f,.86f,.58f,.86f)
                    stroke(.58f,.12f,.78f,.32f); stroke(.78f,.32f,.78f,.4f)
                    val up = symbol == "send"; val y = if(up) .48f else .79f; val tail = if(up) .9f else .4f
                    stroke(.78f,tail,.78f,y); stroke(.78f,y,.62f,if(up) y+.16f else y-.16f); stroke(.78f,y,.94f,if(up) y+.16f else y-.16f)
                }
                else -> {
                    stroke(.12f,.68f,.12f,.88f); stroke(.12f,.88f,.88f,.88f); stroke(.88f,.88f,.88f,.68f)
                    val up = symbol == "upload"; val y = if(up) .12f else .68f; val tail = if(up) .7f else .1f
                    stroke(.5f,tail,.5f,y); stroke(.5f,y,.29f,if(up) y+.2f else y-.2f); stroke(.5f,y,.71f,if(up) y+.2f else y-.2f)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(label, fontSize = 17.sp, color = ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
