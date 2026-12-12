package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.abdownloadmanager.android.pages.home.homeAccent
import com.abdownloadmanager.android.pages.home.transferSurface
import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.resources.myStringResource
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
                             protectedResume: Pair<Long, String>? = null,
                             hiddenFromHome: Set<String> = emptySet(),
                             onShowOnHome: (String) -> Unit = {},
                             initialSource: Triple<Long,String,String>? = null,
                             externalUri: android.net.Uri? = null,
                             onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourceVault = remember(context) { ContinuitySourceVault(context.applicationContext) }
    val homeActive by HomeTransferRunner.active.collectAsState()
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
    var screen by remember { mutableStateOf(when {
        initialSource != null -> TransferScreen.CONTEXT
        externalUri != null -> TransferScreen.INCOMING
        assemblyOnly -> TransferScreen.ASSEMBLE
        initialTaskId != null -> TransferScreen.RESUME
        else -> TransferScreen.MENU
    }) }
    val showAdvanced = screen == TransferScreen.ADVANCED
    val uiAssembly = screen in setOf(TransferScreen.SEND_PARTS, TransferScreen.ASSEMBLE) ||
        (showAdvanced && assemblyOnly)
    var confirmLocalRecovery by remember { mutableStateOf(false) }
    var taskFilter by remember { mutableStateOf("All") }
    var taskSearch by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var sourceLoading by remember { mutableStateOf(false) }
    var reselect by remember { mutableIntStateOf(0) }
    val homeMessages by HomeTransferRunner.messages.collectAsState()
    val panelScroll = rememberScrollState()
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
    var preparedAssembly by remember { mutableStateOf<ContinuityTaskStore.PreparedAssembly?>(null) }
    var assemblyProgress by remember { mutableStateOf<Long?>(null) }
    var assemblyPreparing by remember { mutableStateOf(false) }
    val cancelAssembly = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var confirmDiscardCheckpoint by remember { mutableStateOf(false) }
    var deleteIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var deleteLabel by remember { mutableStateOf("") }
    var offer by remember { mutableStateOf<ContinuityLan.Offer?>(null) }
    var invitation by remember { mutableStateOf("") }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    var useFiveGhz by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    var fileFolder by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingCameraTransfer by remember { mutableStateOf<TransferQrPayload.Transfer?>(null) }
    val supportsFiveGhz = remember(context) { supportsDirectTransfer(context) }
    var incomingCode by remember { mutableStateOf("") }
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
        if (selected == null) selected = (if (screen == TransferScreen.ASSEMBLE) tasks.firstOrNull { it.passport.validate().allBytesClaimed }
            else tasks.firstOrNull())?.passport?.manifest?.downloadId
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
        val item = GlobalContext.get().get<com.abdownloadmanager.shared.util.DownloadSystem>().getDownloadItemById(originalId) as? HttpDownloadItem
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

    suspend fun persistUpdatedSource(id: String, link: String, skipComparison: Boolean = false) {
        val s = requireNotNull(store)
        val cleanLink = link.trim()
        withContext(Dispatchers.IO) {
            val state = requireNotNull(s.load(id))
            val previous = try {
                sourceVault.load(id)
            } catch (_: java.security.GeneralSecurityException) {
                null
            }
            val source = previous?.withReplacementUrl(cleanLink) ?: ContinuitySourceContext(cleanLink)
            val accepted = ContinuitySourceProbe.prepareReplacement(
                OkHttpClient.Builder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build(),
                state.passport, source, skipComparison)
            sourceVault.save(id, accepted)
        }
        HomeTransferRunner.clearError(id)
        AndroidContinuity.notifyChanged()
    }

    suspend fun downloadAssigned(id: String, link: String, clearPause: Boolean, manualResume: Boolean = false) {
        if (!HomeTransferRunner.acquirePanel(id)) throw ContinuityFetchException("This download is already running")
        try {
        val s = requireNotNull(store)
        val cleanLink = link.trim()
        val state = withContext(Dispatchers.IO) { requireNotNull(s.load(id)) }
        val savedSource = try {
            sourceFor(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
        if (savedSource?.url != cleanLink) persistUpdatedSource(id, cleanLink)
        val source = requireNotNull(sourceFor(id))
        source.validate(state.passport)
        HomeTransferRunner.clearError(id)
        if (clearPause) withContext(Dispatchers.IO) { s.setLocalPaused(id, false, manualResume = manualResume) }
        val fetcher = ContinuityRangeFetcher(OkHttpClient.Builder()
            .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build(),source)
        activeDownload = true
        notice = "Connecting to source…"
        try {
        while (!stop) {
            val block = if (manualResume) null else withContext(Dispatchers.IO) { preferences.downloadBlockReason(context) }
            if (block != null) {
                withContext(Dispatchers.IO) { s.setLocalPaused(id,true) }
                refresh()
                notice = block + " You can continue on another device using the handoff option."
                return
            }
            val (next, coverage) = withContext(Dispatchers.IO) {
                val committed = s.fetchNext(id, cleanLink, fetcher, manualResume = manualResume)
                committed to committed.passport.validate()
            }
            // The store just committed this snapshot. Avoid rescanning every other
            // task after each block. Reconcile the inventory on exit.
            tasks = tasks.map { if (it.passport.manifest.downloadId == id) next else it }
            notice = "Downloading · ${continuitySize(coverage.downloadedBytes)} / ${continuitySize(coverage.fileSize)}"
            if (next.localPaused || coverage.allBytesClaimed ||
                (next.jointPlan?.let { it.nextRange(s.deviceId, coverage, allMissing = manualResume) == null } == true)) break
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
        } finally {
            activeDownload = false
            AndroidContinuity.notifyChanged()
        }
        } finally { HomeTransferRunner.releasePanel(id) }
    }

    LaunchedEffect(selected, store, reselect, showTaskList, showAdvanced) {
        if (showTaskList && !showAdvanced && !pendingAutoResume) return@LaunchedEffect
        val id = selected ?: return@LaunchedEffect
        if (store == null) return@LaunchedEffect
        sourceLoading = true
        try {
            val source = sourceFor(id)
            if (selected == id) url = source?.url.orEmpty()
            if (pendingAutoResume && selected == id) {
                pendingAutoResume = false
                if (source != null) runOperation { downloadAssigned(id, source.url, clearPause = true, manualResume = true) }
                else { showLinkEditor = true; notice = "This older transfer needs its original link once." }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (selected == id) {
                pendingAutoResume = false
                showLinkEditor = true
                url = ""
                notice = "Saved source unavailable. Update the link to resume."
            }
        } finally { sourceLoading = false }
    }

    LaunchedEffect(screen, showTaskList, selected, qrPayload != null, showPairing, deleteIds.isNotEmpty()) {
        panelScroll.scrollTo(0)
    }
    LaunchedEffect(notice) {
        if (notice.isNotBlank() && !activeDownload && !assemblyPreparing) panelScroll.scrollTo(0)
    }
    // A job started from Home can finish while its detail page is open.
    LaunchedEffect(store, selected, homeActive) {
        val id = selected ?: return@LaunchedEffect
        val s = store ?: return@LaunchedEffect
        if (!busy && id !in homeActive && !showTaskList) {
            val latest = withContext(Dispatchers.IO) { runCatching { s.load(id) }.getOrNull() }
            if (latest != null && !busy && selected == id) {
                tasks = tasks.map { if (it.passport.manifest.downloadId == id) latest else it }
            }
        }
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
                showTaskList = false; showLinkEditor = false; screen = TransferScreen.RESUME
                refresh()
                notice = "Download imported. Tap Resume to continue."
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
            showTaskList = false; showLinkEditor = url.isBlank(); screen = TransferScreen.RESUME
            refresh()
            notice = if (imported.jointPlan != null) "Shared plan and progress imported. Only your assigned ranges will download."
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
            screen = if (imported.passport.validate().allBytesClaimed) TransferScreen.ASSEMBLE else TransferScreen.RESUME
            url = sourceFor(requireNotNull(selected))?.url.orEmpty()
            showTaskList = false
            refresh()
            localVerified = withContext(Dispatchers.IO) { s.availableLocalBytes(imported.passport.manifest.downloadId) }
            notice = "Verified archive parts imported."
        }
    }
    val assemblySave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = pendingAssembly
        pendingAssembly = null
        val cached = preparedAssembly
        preparedAssembly = null
        if (uri != null && id != null) runOperation {
            val s = requireNotNull(store)
            val verified = withContext(Dispatchers.IO) {
                val prepared = cached ?: s.prepareAssembly(id)
                val copied = requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { output ->
                    prepared.file.inputStream().use { input ->
                        val digest = java.security.MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var count = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n == 0) continue
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            count += n
                        }
                        check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == prepared.result.sha256) { "Assembly changed during save" }
                        count
                    }
                }
                s.recordCopiedAssembly(id, prepared.result, copied)
                // A cleanup error must not hide an already verified save.
                runCatching { s.discardAssemblyCheckpoint(id) }
                prepared.result
            }
            assemblyProgress = null
            refresh()
            notice = "File saved. You can recheck SHA-256 manually."
        }
    }
    val checkFinalFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val task = tasks.firstOrNull { it.passport.manifest.downloadId == selected }
        if (uri != null && task != null) runOperation {
            val hash = withContext(Dispatchers.IO) {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n > 0) digest.update(buffer, 0, n)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            }
            val expected = task.passport.manifest.expectedSha256 ?: task.lastAssembly?.sha256
            notice = when {
                expected == null -> "SHA-256: $hash"
                expected.equals(hash, ignoreCase = true) -> "SHA-256 matches: $hash"
                else -> "SHA-256 does not match: $hash"
            }
        }
    }
    val navigationEnabled = !busy && !remoteListening && !liveRunning && !pairBusy
    val receiveScreen = screen == TransferScreen.RECEIVE
    val cameraPermission = android.Manifest.permission.CAMERA
    fun hasPermission(permission: String) =
        context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val cameraRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraOpen = granted && screen == TransferScreen.RECEIVE
        if (!granted) notice = "Allow camera access to scan the other device."
    }
    val wifiPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        useFiveGhz = granted
        if (!granted) notice = "Allow nearby devices to start 5 GHz Wi-Fi Direct."
    }
    fun openCamera() {
        if (hasPermission(cameraPermission)) cameraOpen = true else cameraRequest.launch(cameraPermission)
    }
    fun navigate(next: TransferScreen) {
        if (!navigationEnabled) return
        screen = next
        deleteIds = emptyList()
        notice = ""
        cameraOpen = false
        pendingCameraTransfer = null
        showTaskList = true
        showLan = false
        showJointSetup = false
        confirmHandoff = false
        confirmLocalRecovery = false
        showLinkEditor = false
        taskFilter = "All"
        taskSearch = ""
        if (next == TransferScreen.SEND_PARTS || next == TransferScreen.SEND_MAP || next == TransferScreen.RECEIVE) {
            trustedPeer = null
            incomingCode = ""
        }
        if (next == TransferScreen.RECEIVE) openCamera()
    }

    suspend fun captureOriginal(id: Long, transferId: String) {
        val s = requireNotNull(store)
        if (withContext(Dispatchers.IO) { s.load(transferId) } != null) return
        val manager = GlobalContext.get().get<DownloadManager>()
        val downloads = GlobalContext.get().get<com.abdownloadmanager.shared.util.DownloadSystem>()
        val item = downloads.getDownloadItemById(id) as? HttpDownloadItem
            ?: throw ContinuityFetchException("Choose an unfinished HTTP download")
        val source = ContinuitySourceContext.from(item)
        manager.exportContinuityPassport(id, transferId, s.deviceId, System.currentTimeMillis(),
            onCaptured = { passport, file ->
                source.validate(passport)
                sourceVault.save(transferId, source)
                s.registerOriginal(passport, file)
            })
    }

    suspend fun showTransferQr(
        id: String,
        kind: TransferQrPayload.Kind,
        serve: (ContinuityLan.Offer) -> Unit,
    ) {
        suspend fun serveOn(host: String, direct: DirectTransferNetwork?) {
            val active = withContext(Dispatchers.IO) { ContinuityLan.offer(host) }
            offer = active
            qrPayload = TransferQrPayload.encode(id, active.code, kind, direct)
            try {
                withContext(Dispatchers.IO) { serve(active) }
                notice = "Transfer sent."
            } catch (e: java.net.SocketTimeoutException) {
                throw ContinuityFetchException("The connection timed out. Show a new code and scan it again")
            } catch (e: java.net.SocketException) {
                if (qrPayload == null) notice = "Transfer canceled." else throw e
            } finally {
                active.close()
                offer = null
                qrPayload = null
            }
        }
        if (useFiveGhz) {
            try {
                hostDirectTransfer(context, ::serveOn)
            } catch (e: ContinuityFetchException) {
                useFiveGhz = false
                throw e
            }
        } else {
            val host = withContext(Dispatchers.IO) { localTransferAddress(context) }
                ?: throw ContinuityFetchException("Connect both devices to the same Wi-Fi or hotspot")
            serveOn(host, null)
        }
        refresh()
    }

    suspend fun sendMapQr(id: String, mode: TransferScreen, originalId: Long? = null) {
        val s = requireNotNull(store)
        if (mode == TransferScreen.COPY || mode == TransferScreen.HANDOFF) {
            val copyId = UUID.randomUUID().toString()
            val wasCaptured = withContext(Dispatchers.IO) { s.load(id) != null }
            var sent = false
            val downloads = GlobalContext.get().get<com.abdownloadmanager.shared.util.DownloadSystem>()
            val wasRunning = originalId?.let { downloads.getDownloadItemById(it)?.status == ir.amirab.downloader.downloaditem.DownloadStatus.Downloading } == true
            try {
                showTransferQr(copyId, TransferQrPayload.Kind.MOVE) { active ->
                    active.serveMap(s, copyId, includeParts = true) {
                        kotlinx.coroutines.runBlocking {
                            if (originalId != null) captureOriginal(originalId, id)
                            val source = sourceFor(id) ?: throw ContinuityFetchException("Update the download link first")
                            withContext(Dispatchers.IO) { s.forkForTransfer(id, copyId) }
                            source
                        }
                    }
                    sent = true
                }
                if (sent && mode == TransferScreen.HANDOFF && originalId == null) {
                    withContext(Dispatchers.IO) { s.setLocalPaused(id, true) }
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    try {
                        s.deleteLocalTask(copyId)
                        if (originalId != null && !wasCaptured && s.load(id) != null) {
                            s.deleteLocalTask(id)
                            sourceVault.delete(id)
                        }
                    } finally {
                        if (originalId != null)
                            GlobalContext.get().get<DownloadManager>().releaseContinuityProtection(originalId, id)
                    }
                }
                if (originalId != null && wasRunning && (mode == TransferScreen.COPY || !sent))
                    downloads.userManualResume(originalId)
                refresh()
            }
            return
        }
        val kind = if (mode == TransferScreen.HANDOFF) TransferQrPayload.Kind.MOVE else TransferQrPayload.Kind.MAP
        showTransferQr(id, kind) { active ->
            active.serveMap(s, id, includeParts = kind == TransferQrPayload.Kind.MOVE) { recipient ->
                kotlinx.coroutines.runBlocking {
                    if (originalId != null) captureOriginal(originalId, id)
                    val source = sourceFor(id)
                    if ((mode == TransferScreen.HANDOFF || mode == TransferScreen.JOINT) && source == null)
                        throw ContinuityFetchException("Update the download link first")
                    source?.validate(requireNotNull(s.load(id)).passport)
                    val state = requireNotNull(s.load(id))
                    val plan = state.jointPlan
                    when (mode) {
                        TransferScreen.HANDOFF -> {
                            if (plan == null || plan.handoffFrom != s.deviceId || plan.devices.first().id != recipient)
                                s.handoffTo(id, recipient)
                        }
                        TransferScreen.JOINT -> {
                            if (plan == null) {
                                s.activateJointPlan(ContinuityJointPlan.create(state.passport,
                                    listOf(JointDevice(s.deviceId), JointDevice(recipient)), JointMode.EQUAL))
                            } else require(plan.handoffFrom == null &&
                                plan.devices.first().id == s.deviceId &&
                                plan.devices.any { it.id == recipient }) { "This file already has a different download plan" }
                        }
                        else -> Unit
                    }
                    val allocation = s.load(id)?.jointPlan
                    require(allocation == null || allocation.devices.any { it.id == recipient }) {
                        "This device is not assigned to the download"
                    }
                    source
                }
            }
        }
    }

    fun receiveQr(transfer: TransferQrPayload.Transfer) {
        if (!navigationEnabled) return
        cameraOpen = false
        if (transfer.kind == TransferQrPayload.Kind.FILES) {
            if (android.os.Build.VERSION.SDK_INT < 29 && fileFolder == null) {
                notice = "Choose a save folder, then scan again."
                return
            }
            val folder = fileFolder
            runOperation {
                notice = "Receiving files…"
                suspend fun receiveFiles(socket: () -> java.net.Socket): Int = withContext(Dispatchers.IO) {
                    ContinuityLan.receiveFiles(transfer.id, transfer.invitation, socket) { input ->
                        OrdinaryFileTransfer.read(context, input, folder)
                    }
                }
                val count = if (transfer.direct == null) receiveFiles { java.net.Socket() }
                    else joinDirectTransfer(context, requireNotNull(transfer.direct), ::receiveFiles)
                screen = TransferScreen.MENU
                notice = "$count file(s) saved" + if (folder == null) " in Downloads/HyperGet." else " in your chosen folder."
            }
            return
        }
        if (store == null) {
            pendingCameraTransfer = transfer
            return
        }
        runOperation {
            val s = requireNotNull(store)
            val (id, invitation, kind, direct) = transfer
            suspend fun receive(socket: () -> java.net.Socket): ContinuityTaskState = withContext(Dispatchers.IO) {
                when (kind) {
                    TransferQrPayload.Kind.FILES -> error("File transfer is handled separately")
                    TransferQrPayload.Kind.PARTS -> {
                        if (s.load(id) == null) ContinuityLan.receive(s, id, invitation, socketFactory = socket)
                        else ContinuityLan.receiveMissing(s, id, invitation, socketFactory = socket)
                    }
                    TransferQrPayload.Kind.MAP, TransferQrPayload.Kind.MOVE -> {
                        ContinuityLan.receiveMap(s, id, invitation,
                            includeParts = kind == TransferQrPayload.Kind.MOVE, socketFactory = socket) { map ->
                            map.source?.let { sourceVault.save(id, it) }
                            s.importPassport(ContinuityDocumentCodec.encode(map.document))
                        }
                        requireNotNull(s.load(id))
                    }
                }
            }
            notice = if (direct == null) "Connecting to the sender…" else "Confirm Android’s Wi-Fi prompt to connect…"
            val imported = try {
                if (direct == null) receive { java.net.Socket() } else joinDirectTransfer(context, direct, ::receive)
            } catch (e: java.io.IOException) {
                throw ContinuityFetchException("Could not complete the connection. Keep the sender open and scan a fresh code")
            }
            selected = id
            url = sourceFor(id)?.url.orEmpty()
            showLinkEditor = url.isBlank()
            localVerified = null
            refresh()
            showTaskList = false
            screen = if (imported.passport.validate().allBytesClaimed) TransferScreen.ASSEMBLE else TransferScreen.RESUME
            notice = when (kind) {
                TransferQrPayload.Kind.MOVE -> "Download received with its saved parts."
                TransferQrPayload.Kind.MAP -> "Download details received."
                TransferQrPayload.Kind.PARTS -> "File parts received and verified."
                TransferQrPayload.Kind.FILES -> error("File transfer is handled separately")
            }
        }
    }
    val chooseFileFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { fileFolder = uri; notice = "Save folder selected." }
    }
    val chooseSendFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) runOperation {
            val files = withContext(Dispatchers.IO) { OrdinaryFileTransfer.sources(context, uris) }
            val id = UUID.randomUUID().toString()
            showTransferQr(id, TransferQrPayload.Kind.FILES) { active ->
                active.serveFiles(id) { output -> OrdinaryFileTransfer.write(context, files, output) }
            }
        }
    }
    val chooseImportFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) runOperation {
            val folder = fileFolder
            val count = withContext(Dispatchers.IO) {
                OrdinaryFileTransfer.importLocal(context, OrdinaryFileTransfer.sources(context, uris), folder)
            }
            notice = "$count file(s) imported" + if (folder == null) " to Downloads/HyperGet." else " to your chosen folder."
        }
    }
    LaunchedEffect(store, pendingCameraTransfer) {
        if (store != null && screen == TransferScreen.RECEIVE) {
            pendingCameraTransfer?.let {
                pendingCameraTransfer = null
                receiveQr(it)
            }
        }
    }

    suspend fun recoverOriginal(id: Long, transferId: String) {
        val s = requireNotNull(store)
        // The owner explicitly accepts the risk. Retire an unshared capture when possible;
        // preserve shared metadata instead of requiring another device's authorization.
        withContext(Dispatchers.IO) {
            val state = s.load(transferId)
            if (state != null && state.jointPlan == null && state.freezes.isEmpty() &&
                state.originalSource != null && state.localParts.isEmpty() && state.lastAssembly == null &&
                state.passport.manifest.receipts.toSet() == state.originalSource?.receipts?.toSet()) {
                s.retireUnsharedOriginal(transferId)
            }
        }
        val manager = GlobalContext.get().get<DownloadManager>()
        manager.releaseContinuityProtection(id, transferId)
        GlobalContext.get().get<com.abdownloadmanager.shared.util.DownloadSystem>().userManualResume(id)
        confirmLocalRecovery = false
        refresh()
        onDismiss()
    }
    suspend fun deleteTransfers(ids: List<String>) {
        val s = requireNotNull(store)
        var removed = 0
        var cleanupWarnings = 0
        var failed = 0
        for (id in ids.distinct()) {
            try {
                HomeTransferRunner.pauseAndJoin(id)
                val state = withContext(Dispatchers.IO) { s.load(id) } ?: continue
                val originalId = id.takeIf { state.originalSource != null && it.startsWith(s.deviceId + ":") }
                    ?.substringAfterLast(':')?.toLongOrNull()
                // Explicit deletion abandons this transfer, not the original download.
                // Release only the matching protection; never reset or delete the original.
                if (originalId != null) GlobalContext.get().get<DownloadManager>()
                    .releaseContinuityProtection(originalId, id)
                val cleaned = withContext(Dispatchers.IO) { s.deleteLocalTask(id) }
                HomeTransferRunner.clearError(id)
                removed++
                if (!cleaned) cleanupWarnings++
                if (withContext(Dispatchers.IO) { runCatching { sourceVault.delete(id); true }.getOrDefault(false) } == false)
                    cleanupWarnings++
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed++ }
        }
        if (selected in ids) { selected = null; showTaskList = true; url = ""; localVerified = null }
        refresh()
        notice = "$removed transfer(s) deleted. Original and exported files kept." +
            (if (failed > 0) " $failed could not be deleted." else "") +
            (if (cleanupWarnings > 0) " Some private storage could not be reclaimed." else "")
    }
    val current = tasks.firstOrNull { it.passport.manifest.downloadId == selected }
    Dialog(onDismissRequest = { if (!busy && !remoteListening && !liveRunning && !pairBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !busy && !remoteListening && !liveRunning && !pairBusy, dismissOnClickOutside = !busy && !remoteListening && !liveRunning && !pairBusy)) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(.94f).heightIn(max = 740.dp)
            .hyperGetGlass(28.dp, surface = GlassSurface.Row)
            .padding(16.dp).verticalScroll(panelScroll),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    showPairing || pairBusy -> "Connect devices"
                    screen == TransferScreen.MENU -> myStringResource(Res.string.hyperget_device_transfer)
                    else -> screen.title
                }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (screen != TransferScreen.MENU && screen != TransferScreen.CONTEXT && !showPairing && !pairBusy)
                    Text("Back", fontSize = 17.sp, modifier = Modifier.clickable(enabled = navigationEnabled) {
                        if (sourceRequest != null) {
                            sourceRequest = sourceRequest?.copy(third = "choose")
                            navigate(TransferScreen.CONTEXT)
                        } else navigate(if (screen in setOf(TransferScreen.COPY, TransferScreen.HANDOFF, TransferScreen.JOINT,
                            TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS)) TransferScreen.SEND else TransferScreen.MENU)
                    }.padding(10.dp))
                Text("Close", fontSize = 17.sp, modifier = Modifier.clickable(enabled = !busy && !remoteListening && !liveRunning && !pairBusy,onClick = onDismiss).padding(8.dp))
            }
            if (notice.isNotBlank()) Text(notice, color = myColors.onBackground, fontSize = 16.sp)
            if (deleteIds.isNotEmpty()) {
                Text(deleteLabel, fontSize = 19.sp)
                Text("Delete local transfer records and saved parts? Original downloads and exported files stay. Other devices may still need these parts.", fontSize = 16.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { ContinuityAction("Cancel", navigationEnabled) { deleteIds = emptyList() } }
                    Box(Modifier.weight(1f)) { ContinuityAction("Delete", navigationEnabled) {
                        val ids = deleteIds; deleteIds = emptyList()
                        runOperation { deleteTransfers(ids) }
                    } }
                }
            }
            if (activeDownload) ContinuityAction("Pause download", true) { stop = true }
            if (protectedResume != null && initialTaskId != null && current == null &&
                store != null && !showTaskList && screen == TransferScreen.RESUME) {
                Text(protectedResume.second, fontSize = 20.sp)
                Text("The transfer record is unavailable. Both devices may download the same bytes.")
                ContinuityAction("Resume on this device", navigationEnabled) { confirmLocalRecovery = true }
                if (confirmLocalRecovery) {
                    ContinuityAction("Confirm resume", navigationEnabled) {
                        runOperation { recoverOriginal(protectedResume.first, initialTaskId) }
                    }
                    ContinuityAction("Cancel", navigationEnabled) { confirmLocalRecovery = false
                    }
                }
            }
            if (showPairing || pairBusy) {
                Text("Use the same Wi-Fi or hotspot.", fontSize = 17.sp)
                if (pairComparison != null) {
                    val comparison = requireNotNull(pairComparison)
                    Text(comparison.first)
                    Text(comparison.second, fontSize = 28.sp)
                    Text("Confirm the same number on both devices.", fontSize = 17.sp)
                    ContinuityAction("Numbers match", pairDecision != null) { pairDecision?.complete(true) }
                    ContinuityAction("Cancel", true) { cancelPairing() }
                } else if (pairBusy) {
                    ContinuityAction("Cancel", true) { cancelPairing() }
                } else {
                    ContinuityAction("Receive connection", store != null) { beginPairing() }
                    ContinuityAction("Find nearby devices", !busy) {
                        runOperation {
                            nearbyPairDevices = ContinuityPairingDiscovery.search(context.applicationContext)
                            if (nearbyPairDevices.isEmpty()) notice = "No devices found. On the other device, tap Receive connection."
                        }
                    }
                    for (nearby in nearbyPairDevices) ContinuityAction(nearby.label + "  ›", !busy) { beginPairing(nearby) }
                    ContinuityAction("Back", !busy) { showPairing = false }
                }
            } else {
            if (screen == TransferScreen.MENU) TransferMenu(navigationEnabled, ::navigate)
            if (screen == TransferScreen.SEND && qrPayload == null) {
                TransferTile(TransferScreen.FILES, navigationEnabled, Modifier.fillMaxWidth()) { chooseSendFiles.launch(arrayOf("*/*")) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TransferTile(TransferScreen.COPY, navigationEnabled, Modifier.weight(1f)) { navigate(TransferScreen.COPY) }
                    TransferTile(TransferScreen.HANDOFF, navigationEnabled, Modifier.weight(1f)) { navigate(TransferScreen.HANDOFF) }
                }
                TransferTile(TransferScreen.JOINT, navigationEnabled, Modifier.fillMaxWidth()) { navigate(TransferScreen.JOINT) }
                ContinuityAction("More options", navigationEnabled) { navigate(TransferScreen.ADVANCED) }
            }
            if (showAdvanced) {
                ContinuityAction("Assemble file", navigationEnabled) { navigate(TransferScreen.ASSEMBLE) }
                ContinuityAction("Send saved parts", navigationEnabled) { navigate(TransferScreen.SEND_PARTS) }
                ContinuityAction("Send download details", navigationEnabled) { navigate(TransferScreen.SEND_MAP) }
            }
            if (supportsFiveGhz && qrPayload == null &&
                screen in setOf(TransferScreen.SEND, TransferScreen.CONTEXT, TransferScreen.COPY, TransferScreen.HANDOFF,
                    TransferScreen.JOINT, TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        ContinuityAction(if (useFiveGhz) "Shared Wi-Fi" else "Shared Wi-Fi ✓", navigationEnabled) {
                            useFiveGhz = false
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        ContinuityAction(if (useFiveGhz) "5 GHz Wi-Fi Direct ✓" else "5 GHz Wi-Fi Direct", navigationEnabled) {
                            if (hasPermission(NEARBY_WIFI_PERMISSION)) useFiveGhz = true
                            else wifiPermission.launch(NEARBY_WIFI_PERMISSION)
                        }
                    }
                }
            }
            qrPayload?.let { payload ->
                Text("On the other device, tap Receive and point its camera here.", fontSize = 17.sp)
                TransferQr(payload)
                ContinuityAction("Copy connection code", true) {
                    val clip = ClipData.newPlainText("HyperGet QR", payload)
                    if (android.os.Build.VERSION.SDK_INT >= 33)
                        clip.description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                }
                ContinuityAction("Cancel transfer", true) {
                    qrPayload = null
                    offer?.close()
                }
            }
            if (showAdvanced) ContinuityAction("Connect devices", navigationEnabled && peerVault != null) { showPairing = true }
            if (receiveScreen) {
                if (cameraOpen && !busy) {
                    Text("Point the camera at the QR on the sending device.", fontSize = 17.sp)
                    TransferCamera(Modifier.fillMaxWidth().height(290.dp).clip(RoundedCornerShape(16.dp)),
                        onCode = ::receiveQr,
                        onError = {
                            cameraOpen = false
                            notice = "Camera unavailable. Try again or paste the connection code."
                        })
                } else if (!busy) ContinuityAction("Open camera", navigationEnabled) { openCamera() }
                ContinuityAction("Paste connection code", navigationEnabled && store != null) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val code = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    val transfer = runCatching { TransferQrPayload.parse(code) }.getOrNull()
                    if (transfer == null) notice = "Invalid HyperGet connection code." else receiveQr(transfer)
                }
            }

            if (screen == TransferScreen.MENU || receiveScreen) {
                ContinuityAction(if (fileFolder == null) "Choose save folder" else "Change save folder", navigationEnabled) { chooseFileFolder.launch(null) }
                ContinuityAction("Import regular files", navigationEnabled && (android.os.Build.VERSION.SDK_INT >= 29 || fileFolder != null)) {
                    chooseImportFiles.launch(arrayOf("*/*"))
                }
            }
            if (screen in setOf(TransferScreen.CONTEXT, TransferScreen.COPY, TransferScreen.HANDOFF, TransferScreen.JOINT)) sourceRequest?.let { request ->
                Text(request.second, fontSize = 19.sp)
                if (request.third == "choose") {
                    TransferTile(TransferScreen.COPY, navigationEnabled, Modifier.fillMaxWidth()) {
                        sourceRequest = request.copy(third = "copy"); screen = TransferScreen.COPY
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TransferTile(TransferScreen.HANDOFF, navigationEnabled, Modifier.weight(1f)) {
                            sourceRequest = request.copy(third = "handoff"); screen = TransferScreen.HANDOFF
                        }
                        TransferTile(TransferScreen.JOINT, navigationEnabled, Modifier.weight(1f)) {
                            sourceRequest = request.copy(third = "joint"); screen = TransferScreen.JOINT
                        }
                    }
                } else {
                    Text(when (request.third) {
                        "copy" -> "Copy saved bytes and continue on either device."
                        "handoff" -> "Pause here and continue on the other device."
                        else -> "Split the remaining bytes between both devices."
                    }, fontSize = 17.sp)
                    ContinuityAction("Show QR", navigationEnabled && store != null) {
                        runOperation {
                            val s = requireNotNull(store)
                            val id = "${s.deviceId}:${request.first}"
                            val mode = when (request.third) { "copy" -> TransferScreen.COPY; "handoff" -> TransferScreen.HANDOFF; else -> TransferScreen.JOINT }
                            sendMapQr(id, mode, originalId = request.first)
                            if (mode == TransferScreen.COPY || mode == TransferScreen.HANDOFF) {
                                sourceRequest = null; screen = TransferScreen.MENU; showTaskList = true
                            } else if (withContext(Dispatchers.IO) { s.load(id) } != null) {
                                selected = id
                                url = sourceFor(id)?.url.orEmpty()
                                sourceRequest = null
                                screen = TransferScreen.RESUME
                                showTaskList = false
                            }
                        }
                    }
                }
            }
            if (screen == TransferScreen.INCOMING) pendingExternal?.let { uri ->
                Text("Received file")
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
                            pendingExternal = null; showTaskList = false; showLinkEditor = false; screen = TransferScreen.RESUME
                            refresh()
                            notice = "Download imported. Tap Resume to continue."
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
                            localVerified = withContext(Dispatchers.IO) { s.availableLocalBytes(imported.passport.manifest.downloadId) }
                            pendingExternal = null; externalArchiveReady = false
                            screen = if (imported.passport.validate().allBytesClaimed) TransferScreen.ASSEMBLE else TransferScreen.RESUME
                            url = sourceFor(requireNotNull(selected))?.url.orEmpty()
                            showTaskList = false
                            refresh()
                            notice = if (imported.passport.validate().allBytesClaimed) "Parts imported. Ready to assemble." else "Parts imported. Resume or receive the remaining parts."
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
                            showTaskList = false; showLinkEditor = url.isBlank(); screen = TransferScreen.RESUME
                            pendingExternal = null; previewPassport = null
                            refresh()
                            notice = "Passport imported. No download has started."
                        }
                    }
                }
                ContinuityAction("Dismiss shared file", !busy) {
                    pendingExternal = null; previewPassport = null; externalArchiveReady = false; screen = TransferScreen.MENU
                }
            }
            if (unreadableTasks > 0 && screen != TransferScreen.MENU) Text("Some downloads could not be read. Their files were retained.")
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
            if (showAdvanced || screen == TransferScreen.RECEIVE)
                ContinuityAction("Import download details (.hget)", navigationEnabled && store != null) { open.launch(arrayOf("*/*")) }
            if (protectedImport != null) {
                Text("Enter private code")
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
                        showTaskList = false; showLinkEditor = false; screen = TransferScreen.RESUME
                        protectedImport = null; unlockCode = ""
                        refresh()
                        notice = "Download imported. Source saved securely. Tap Resume."
                    }
                }
                ContinuityAction("Discard protected document", !busy) { protectedImport = null; unlockCode = "" }
            }
            if (exportCode.isNotEmpty()) {
                Text("Private code · send separately")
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
            if (!uiAssembly && showAdvanced) {
                Text("Download Together")
                ContinuityAction("Copy my device ID", !busy && store != null) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("HyperGet device ID", requireNotNull(store).deviceId))
                    notice = "Device ID copied. This identifies an assignment; it is not an authentication secret."
                }
                Text("Import .hget to join a shared plan or update progress.")
                ContinuityAction(if (newJoint) "Cancel new download" else "New shared download", !busy && !remoteListening && !liveRunning && store != null) {
                    newJoint = !newJoint
                    newLink = ""; newName = ""; newPeers = ""
                }
                if (newJoint) {
                    Text("Direct HTTP(S) link")
                    ContinuityInput(newLink, { newLink = it }, !busy)
                    Text("File name")
                    ContinuityInput(newName, { newName = it }, !busy)
                    Text("Other device IDs, separated by commas · equal initial split")
                    ContinuityInput(newPeers, { newPeers = it }, !busy)
                    ContinuityAction("Create shared download and passport",
                        !busy && newLink.isNotBlank() && newName.isNotBlank() && newPeers.isNotBlank()) {
                        val link = newLink.trim()
                        val name = newName.trim()
                        val peers = newPeers
                        runOperation {
                            val s = requireNotNull(store)
                            val result = withContext(Dispatchers.IO) {
                                val client = OkHttpClient.Builder()
                                    .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
                                val passport = ContinuitySourceProbe.create(client, link, name)
                                val id = passport.manifest.downloadId
                                val devices = listOf(JointDevice(s.deviceId)) + peers.split(',').map { JointDevice(it.trim()) }
                                require(devices.size in 2..32 && devices.map { it.id }.distinct().size == devices.size)
                                val created = ContinuityJointPlan.create(passport, devices, JointMode.EQUAL)
                                s.activateJointPlan(created)
                                Triple(id, s.exportPassport(id), "")
                            }
                            selected = result.first
                            url = link
                            localVerified = null; showJointSetup = false
                            newJoint = false; newLink = ""; newName = ""; newPeers = ""
                            exportCode = result.third; pendingExport = result.second
                            refresh()
                            save.launch("continuity.hget")
                        }
                    }
                }
            }
            if (screen == TransferScreen.RECEIVE || showAdvanced || screen == TransferScreen.ASSEMBLE) ContinuityAction("Import saved parts (.hgparts)", !busy && store != null) {
                bundleOpen.launch(arrayOf("*/*"))
            }
            if (peerVault != null && showAdvanced) {
                Text("Saved devices")
                Text("Pair once using a private code. Verify the full device ID in person or through a trusted channel.")
                if (!uiAssembly) {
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
                    if (!uiAssembly) {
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
            if (sourceRequest == null && (showAdvanced || screen in setOf(TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS, TransferScreen.ASSEMBLE, TransferScreen.RESUME, TransferScreen.COPY, TransferScreen.HANDOFF, TransferScreen.JOINT))) {
            if (!showTaskList && tasks.size > 1 && screen !in setOf(TransferScreen.RESUME, TransferScreen.ASSEMBLE, TransferScreen.ADVANCED))
                ContinuityAction("Choose another file", navigationEnabled) { showTaskList = true }
            if (showTaskList && tasks.isNotEmpty() && screen != TransferScreen.ASSEMBLE) Text("Transferred downloads", fontSize = 19.sp)
            if (tasks.isEmpty() && store != null && screen !in setOf(TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS)) Text(if (uiAssembly)
                "Receive its map or parts first." else "No transferred downloads yet.", fontSize = 16.sp)
            val queue = remember(tasks, store?.deviceId, unreadableTasks, showTaskList, selected) {
                val entries = if (showTaskList) tasks else listOfNotNull(current)
                ContinuityQueueSummary.from(entries, store?.deviceId.orEmpty(), unreadableTasks)
            }
            if (showTaskList && tasks.size > 1 && (showAdvanced || screen == TransferScreen.RESUME)) {
                Text("${queue.unfinished} unfinished · ${queue.pendingAssembly} awaiting assembly")
                Text(myStringResource(Res.string.search), fontSize = 14.sp)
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
            val summaries = remember(queue) { queue.entries.associateBy { it.id } }
            val visibleTasks = (if (screen == TransferScreen.ASSEMBLE) matching.filter {
                it.downloadedBytes == it.totalBytes
            } else matching).mapNotNull { taskMap[it.id] }.filter { task ->
                screen !in setOf(TransferScreen.COPY, TransferScreen.HANDOFF, TransferScreen.JOINT, TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS) ||
                    existing.none { (id, _) -> task.passport.manifest.downloadId == (store?.deviceId + ":" + id) }
            }
            if (showTaskList && taskSearch.isBlank() && taskFilter == "All" &&
                screen in setOf(TransferScreen.ASSEMBLE, TransferScreen.RESUME, TransferScreen.ADVANCED)) {
                val clearIds = visibleTasks.map { it.passport.manifest.downloadId }
                if (clearIds.isNotEmpty()) ContinuityAction(if (screen == TransferScreen.ASSEMBLE) "Clear Assembly (${clearIds.size})" else "Clear Continuity (${clearIds.size})", navigationEnabled && deleteIds.isEmpty()) {
                    deleteIds = clearIds; deleteLabel = if (screen == TransferScreen.ASSEMBLE) "Clear Assembly?" else "Clear all Continuity transfers?"
                }
            }
            if (screen == TransferScreen.ASSEMBLE && showTaskList) {
                Text(if (visibleTasks.isEmpty()) "No downloads ready to assemble." else "Choose a completed download", fontSize = 19.sp)
                ContinuityAction("Resume incomplete downloads", navigationEnabled) { navigate(TransferScreen.RESUME) }
                ContinuityAction("Receive more parts", navigationEnabled) { navigate(TransferScreen.RECEIVE) }
            }
            val names = remember(tasks, showTaskList) {
                if (showTaskList) tasks.groupingBy { it.passport.manifest.fileName }.eachCount() else emptyMap()
            }
            if (showTaskList && tasks.isNotEmpty() && visibleTasks.isEmpty() && screen == TransferScreen.RESUME)
                Text("No matching downloads")
            if (showTaskList) for (task in visibleTasks) {
                val m = task.passport.manifest
                val summary = summaries.getValue(m.downloadId)
                val state = when {
                    m.downloadId in homeActive -> " · downloading"
                    summary.status == ContinuityQueueStatus.SAVED_PREVIOUSLY -> " · saved previously"
                    summary.status == ContinuityQueueStatus.AWAITING_ASSEMBLY -> " · awaiting assembly"
                    summary.status == ContinuityQueueStatus.WAITING_FOR_PEER -> " · waiting for peer"
                    task.localPaused -> " · paused"
                    else -> " · incomplete"
                }
                val progress = continuitySize(summary.downloadedBytes) + " / " + continuitySize(m.fileSize)
                val duplicate = names.getValue(m.fileName) > 1
                val suffix = if (duplicate) " · " + m.downloadId.takeLast(8) else ""
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        ContinuityAction(m.fileName + "\n" + progress + state + suffix, navigationEnabled) {
                            selected = m.downloadId
                            reselect++
                            sourceLoading = true
                            notice = ""
                            url = ""
                            showTaskList = false; showLinkEditor = false; localVerified = null; assemblyProgress = null; confirmDiscardCheckpoint = false; confirmRelease = false; showJointSetup = false; rebalanceDevices = ""; remoteStatus = null; remoteNotice = ""; armRemoteStart = false; confirmHandoff = false; handoffTarget = ""; liveInput = ""; liveNotice = ""
                        }
                    }
                    if (screen in setOf(TransferScreen.ASSEMBLE, TransferScreen.RESUME, TransferScreen.ADVANCED)) {
                        Box(Modifier.size(48.dp).hyperGetGlass(12.dp, surface = GlassSurface.Control)
                            .clickable(enabled = navigationEnabled && deleteIds.isEmpty()) {
                                deleteIds = listOf(m.downloadId); deleteLabel = "Delete " + m.fileName + "?"
                            }, contentAlignment = Alignment.Center) {
                            Text("×", fontSize = 26.sp)
                        }
                    }
                }
            }
            if (current != null && (!showTaskList || showAdvanced)) {
                val m = current.passport.manifest
                val coverage = remember(current.passport) { current.passport.validate() }
                val percent = (coverage.downloadedBytes.toDouble() / m.fileSize * 100).toInt()
                Text(m.fileName, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                homeMessages[m.downloadId]?.let { Text(it, color = myColors.error, fontSize = 15.sp) }
                Text("$percent% · ${continuitySize(coverage.downloadedBytes)} / ${continuitySize(m.fileSize)}", fontSize = 18.sp)
                DeviceProgress(coverage, store?.deviceId, activeDownload || assemblyPreparing, showAdvanced, showAdvanced && uiAssembly)
                Text(when {
                    current.lastAssembly != null -> "Saved previously"
                    coverage.allBytesClaimed -> "All bytes recorded"
                    m.downloadId in homeActive -> "Downloading"
                    summaries[m.downloadId]?.status == ContinuityQueueStatus.WAITING_FOR_PEER -> "Waiting for peer"
                    else -> continuitySize(m.fileSize - coverage.downloadedBytes) + " remaining"
                })
                if (screen == TransferScreen.ASSEMBLE && !coverage.allBytesClaimed) {
                    ContinuityAction("Resume download", navigationEnabled) { screen = TransferScreen.RESUME; showTaskList = false }
                    ContinuityAction("Receive more parts", navigationEnabled) { navigate(TransferScreen.RECEIVE) }
                }
                if (m.downloadId in hiddenFromHome) {
                    ContinuityAction("Show on Home", navigationEnabled) { onShowOnHome(m.downloadId) }
                }
                val plan = current.jointPlan
                val frozen = current.freezes.any { it.deviceId == store?.deviceId }
                val myNext = if (plan != null && store != null && !frozen && plan.devices.any { it.id == store?.deviceId })
                    plan.nextRange(requireNotNull(store).deviceId, coverage) else null
                val canHandoff = plan == null || (plan.devices.first().id == store?.deviceId &&
                    plan.devices.filter { it.id != store?.deviceId }.all { worker ->
                        current.freezes.any { it.deviceId == worker.id }
                    })
                if ((screen == TransferScreen.RESUME || (showAdvanced && !uiAssembly)) && !coverage.allBytesClaimed) {
                    if (sourceLoading) Text("Loading source…") else if (url.isBlank() || showLinkEditor) {
                        Text("Source link")
                        ContinuityInput(url, { url = it }, !busy && m.downloadId !in homeActive)
                        var confirmUnchecked by remember(m.downloadId, url) { mutableStateOf(false) }
                        ContinuityAction("Save link", navigationEnabled && url.isNotBlank() && m.downloadId !in homeActive) {
                            val newLink = url
                            runOperation {
                                if (!HomeTransferRunner.acquirePanel(m.downloadId))
                                    throw ContinuityFetchException("Pause this download before changing its link.")
                                try {
                                    persistUpdatedSource(m.downloadId, newLink)
                                    url = newLink.trim()
                                    showLinkEditor = false
                                    notice = "Link saved. Resume from Home."
                                } finally { HomeTransferRunner.releasePanel(m.downloadId) }
                            }
                        }
                        ContinuityAction("Change anyway", navigationEnabled && url.isNotBlank() && m.downloadId !in homeActive) { confirmUnchecked = true }
                        if (confirmUnchecked) {
                            Text("File identity is not confirmed. A different source may corrupt the final file.")
                            ContinuityAction("Change anyway", navigationEnabled) {
                                val newLink = url
                                confirmUnchecked = false
                                runOperation {
                                    if (!HomeTransferRunner.acquirePanel(m.downloadId)) throw ContinuityFetchException("Pause this download first.")
                                    try {
                                        persistUpdatedSource(m.downloadId, newLink, skipComparison = true)
                                        url = newLink.trim(); showLinkEditor = false
                                        notice = "Link saved. Resume from Home."
                                    } finally { HomeTransferRunner.releasePanel(m.downloadId) }
                                }
                            }
                            ContinuityAction("Cancel", navigationEnabled) { confirmUnchecked = false }
                        }
                    }
                    val runningHere = m.downloadId in homeActive
                    if (!activeDownload) ContinuityAction(if (runningHere) "Pause" else "Resume download",
                        navigationEnabled && (runningHere || (!sourceLoading && url.isNotBlank()))) {
                        if (runningHere) HomeTransferRunner.pause(m.downloadId)
                        else {
                            val link = url
                            runOperation(allowLive = true) { downloadAssigned(m.downloadId, link, clearPause = true, manualResume = true) }
                        }
                    }
                    if (plan != null && myNext != null && !runningHere && !sourceLoading) {
                        ContinuityAction("Download my assigned parts", navigationEnabled && url.isNotBlank()) {
                            val link = url
                            runOperation(allowLive = true) { downloadAssigned(m.downloadId, link, clearPause = true) }
                        }
                    }
                    if (!sourceLoading && !activeDownload && (url.isNotBlank() || showLinkEditor)) ContinuityAction(if (showLinkEditor) "Cancel edit" else "Update link", !busy && !runningHere) {
                        if (showLinkEditor) {
                            runOperation {
                                url = sourceFor(m.downloadId)?.url.orEmpty()
                                showLinkEditor = false
                            }
                        } else showLinkEditor = true
                    }
                    if (plan != null) {
                        Text("Unsynced devices may download the same parts.", fontSize = 15.sp)
                        ContinuityAction("Receive saved parts", navigationEnabled) { navigate(TransferScreen.RECEIVE) }
                    }
                }
                if (screen == TransferScreen.RESUME && coverage.allBytesClaimed) {
                    ContinuityAction("Assemble", navigationEnabled) { screen = TransferScreen.ASSEMBLE }
                }
                if (screen == TransferScreen.RESUME && !coverage.allBytesClaimed && !busy && m.downloadId !in homeActive) {
                    ContinuityAction("Copy download", navigationEnabled) { screen = TransferScreen.COPY; showTaskList = false }
                    ContinuityAction("Move download", navigationEnabled) {
                        screen = TransferScreen.HANDOFF; showTaskList = false
                    }
                    if (plan == null) ContinuityAction("Download together", navigationEnabled) {
                        screen = TransferScreen.JOINT; showTaskList = false
                    }
                }
                if ((screen == TransferScreen.COPY || (screen in setOf(TransferScreen.HANDOFF, TransferScreen.JOINT) && !coverage.allBytesClaimed)) && qrPayload == null) {
                    ContinuityAction("Show QR", navigationEnabled) {
                        val mode = screen
                        runOperation { sendMapQr(m.downloadId, mode) }
                    }
                }
                if (showAdvanced && !uiAssembly && !coverage.allBytesClaimed && canHandoff) {
                    if (showAdvanced) ContinuityAction(if (confirmHandoff) "Cancel handoff" else "Continue on another device",
                        !busy && !remoteListening && !liveRunning) { confirmHandoff = !confirmHandoff }
                    if (confirmHandoff || screen == TransferScreen.HANDOFF) {
                        for (id in trustedIds) ContinuityAction(peerLabel(id) + if (handoffTarget == id) " · selected" else "", navigationEnabled) {
                            handoffTarget = id; trustedPeer = id
                        }
                        ContinuityAction("Find nearby device", navigationEnabled) { showPairing = true }
                        Text(if (handoffTarget.isBlank()) "Select the other device."
                            else "Destination · " + peerLabel(handoffTarget))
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
                if (showAdvanced && !uiAssembly && !coverage.allBytesClaimed && plan == null) {
                    if (showAdvanced) ContinuityAction(if (showJointSetup) "Cancel shared setup" else "Download Together", !busy) {
                        showJointSetup = !showJointSetup
                    }
                    if (showJointSetup || screen == TransferScreen.JOINT) {
                        for (id in trustedIds) ContinuityAction(peerLabel(id) + if (peerIds == id) " · selected" else "", navigationEnabled) {
                            peerIds = id; trustedPeer = id
                        }
                        ContinuityAction("Find nearby device", navigationEnabled) { showPairing = true }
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
                        } else if (peerIds.isNotBlank()) Text("Selected: " + peerIds.split(',').joinToString(", ") { peerLabel(it.trim()) })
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
                    if (!uiAssembly && !coverage.allBytesClaimed && showAdvanced) {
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
                if (screen == TransferScreen.SEND_MAP && qrPayload == null)
                    ContinuityAction("Send over Wi-Fi", navigationEnabled) {
                        runOperation { sendMapQr(m.downloadId, TransferScreen.SEND_MAP) }
                    }
                if ((screen == TransferScreen.SEND_MAP || (showAdvanced && !uiAssembly)) && !activeDownload) ContinuityAction("Send map as file", !busy) {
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
                if (!uiAssembly && url.isNotBlank()) {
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
                if (uiAssembly && (showAdvanced || screen == TransferScreen.ASSEMBLE || screen == TransferScreen.SEND_PARTS)) {
                if (showAdvanced) Text("Collect and verify parts")
                assemblyProgress?.let { Text("Verified assembly: ${continuitySize(it)} / ${continuitySize(m.fileSize)}") }
                localVerified?.let { Text("On this device: ${continuitySize(it)} / ${continuitySize(m.fileSize)}") }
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
                    if (!sourceLoading && (url.isBlank() || showLinkEditor)) ContinuityInput(url, { url = it }, !busy)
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
                if (showAdvanced || screen == TransferScreen.SEND_PARTS) ContinuityAction("Send parts as file", !busy) {
                    pendingBundle = m.downloadId
                    bundleSave.launch("continuity.hgparts")
                }
                if (showAdvanced && trustedIds.size > 1) {
                    for (id in trustedIds) ContinuityAction(peerLabel(id) + if (trustedPeer == id) " · selected" else "", !busy) {
                        trustedPeer = id
                    }
                }
                if (screen == TransferScreen.ASSEMBLE) ContinuityAction("Receive more parts", navigationEnabled) {
                    navigate(TransferScreen.RECEIVE)
                }
                if (showAdvanced || screen == TransferScreen.ASSEMBLE) ContinuityAction("Assemble file", !busy && coverage.allBytesClaimed) {
                    runOperation {
                        val s = requireNotNull(store)
                        val id = m.downloadId
                        notice = "Checking available parts…"
                        localVerified = withContext(Dispatchers.IO) { s.availableLocalBytes(id) }
                        if ((localVerified ?: 0L) < m.fileSize) {
                            throw ContinuityFetchException("Receive the remaining parts from your other device, then assemble. They will not be downloaded again.")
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
                            notice = "Choose where to save the file."
                            preparedAssembly = prepared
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
                if (!uiAssembly && trustedPeer != null && showAdvanced) {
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
                }

                if (screen == TransferScreen.SEND_PARTS) ContinuityAction("Show QR", navigationEnabled) {
                    runOperation {
                        showTransferQr(m.downloadId, TransferQrPayload.Kind.PARTS) { active ->
                            active.serve(requireNotNull(store), m.downloadId)
                        }
                    }
                }
                if (showAdvanced) {
                if (trustedIds.isNotEmpty()) {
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
                Text(if (uiAssembly) "Direct LAN transfer · invitation only" else "Sync progress · metadata only")
                ContinuityAction("Find Wi-Fi connection", !busy) {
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
                Text("Sender local IPv4 address")
                ContinuityInput(address, { address = it }, !busy)
                ContinuityAction(if (uiAssembly) "Send over Wi-Fi" else "Create progress sync invitation", !busy && address.isNotBlank()) {
                    runOperation {
                        val s = requireNotNull(store)
                        val peer = trustedPeer
                        val active = withContext(Dispatchers.IO) {
                            if (peer == null) ContinuityLan.offer(address)
                            else ContinuityLan.offerTrusted(address, requireNotNull(peerVault).load(peer),
                                s, m.downloadId, !uiAssembly)
                        }
                        offer = active
                        trustedOffer = peer != null
                        invitation = if (peer == null) active.code else active.endpoint
                        val registration = if (advertiseOffer) runCatching {
                            ContinuityDiscovery.advertise(context.applicationContext, active.port, s.deviceId)
                        }.getOrNull() else null
                        try {
                            withContext(Dispatchers.IO) {
                                if (uiAssembly) active.serve(s, m.downloadId)
                                else active.serveProgress(s, m.downloadId)
                            }
                            refresh()
                            notice = if (uiAssembly) "Local transfer sent. Keep original parts until the other device verifies."
                                else "Progress synchronized. File parts stayed on their original devices."
                        } finally { registration?.close(); active.close(); offer = null; invitation = ""; trustedOffer = false }
                    }
                }
                if (invitation.isNotEmpty()) {
                    Text(invitation)
                    ContinuityAction("Copy connection code", true) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("HyperGet connection code", invitation)
                        if (!trustedOffer && android.os.Build.VERSION.SDK_INT >= 33) {
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                        }
                        clipboard.setPrimaryClip(clip)
                    }
                    ContinuityAction("Cancel transfer", true) { offer?.close() }
                }
                val selectedPeer = trustedPeer
                if (selectedPeer != null) {
                    ContinuityAction(if (uiAssembly) "Receive missing parts" else "Sync progress", !busy) {
                        runOperation {
                            val s = requireNotNull(store)
                            val endpoint = ContinuityDiscovery.resolveTrusted(context.applicationContext, selectedPeer)
                                ?: throw ContinuityFetchException("Paired device is not offering this task. Open the transfer on that device.")
                            val imported = withContext(Dispatchers.IO) {
                                ContinuityLan.connectTrusted(s,m.downloadId,endpoint,
                                    requireNotNull(peerVault).load(selectedPeer),!uiAssembly,missingOnly=uiAssembly)
                            }
                            refresh()
                            if (uiAssembly) localVerified = withContext(Dispatchers.IO) { s.availableLocalBytes(imported.passport.manifest.downloadId) }
                            notice = if (uiAssembly) "Missing parts received and verified." else "Progress synchronized."
                        }
                    }
                }
                if (selectedPeer != null) {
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
                Text(if (trustedPeer == null) "Receiver: paste invitation" else "Receiver: paste trusted connection address")
                ContinuityInput(incomingCode, { incomingCode = it }, !busy)
                ContinuityAction(if (uiAssembly) "Receive parts over LAN" else "Sync progress with device", !busy && incomingCode.isNotBlank()) {
                    val code = incomingCode
                    incomingCode = ""
                    runOperation {
                        val s = requireNotNull(store)
                        val imported = withContext(Dispatchers.IO) {
                            val peer = trustedPeer
                            val credential = peer?.let { requireNotNull(peerVault).load(it) }
                            if (!uiAssembly) {
                                if (credential == null) ContinuityLan.synchronizeProgress(s, m.downloadId, code)
                                else ContinuityLan.connectTrusted(s, m.downloadId, code, credential, true)
                            } else {
                                if (credential == null) ContinuityLan.receiveMissing(s, m.downloadId, code)
                                else ContinuityLan.connectTrusted(s, m.downloadId, code, credential, false, missingOnly = true)
                            }
                        }
                        refresh()
                        if (uiAssembly) {
                            localVerified = withContext(Dispatchers.IO) {
                                s.availableLocalBytes(imported.passport.manifest.downloadId)
                            }
                        }
                        notice = if (uiAssembly) "Local sync complete. Only missing verified parts were requested."
                            else "Both devices exchanged progress without sending file parts."
                    }
                }
                }
                if (screen in setOf(TransferScreen.RESUME, TransferScreen.ASSEMBLE, TransferScreen.ADVANCED)) {
                    ContinuityAction("Recheck parts", navigationEnabled && m.downloadId !in homeActive) {
                        runOperation {
                            notice = "Checking saved parts offline…"
                            val result = withContext(Dispatchers.IO) { requireNotNull(store).checkLocalParts(m.downloadId) }
                            localVerified = result.verified
                            notice = when {
                                result.damaged > 0L -> continuitySize(result.damaged) + " missing or damaged on this device."
                                result.onPeers > 0L -> continuitySize(result.verified) + " verified here · " +
                                    continuitySize(result.onPeers) + " recorded elsewhere."
                                result.verified == 0L -> "No saved parts yet."
                                else -> continuitySize(result.verified) + " verified offline."
                            }
                        }
                    }
                    ContinuityAction("Check file SHA-256", navigationEnabled) { checkFinalFile.launch(arrayOf("*/*")) }
                }
                if (screen in setOf(TransferScreen.ASSEMBLE, TransferScreen.RESUME, TransferScreen.ADVANCED)) {
                    ContinuityAction("Delete transfer", navigationEnabled && deleteIds.isEmpty()) {
                        deleteIds = listOf(m.downloadId); deleteLabel = "Delete " + m.fileName + "?"
                    }
                    ContinuityAction("All transfers", navigationEnabled) { showTaskList = true }
                }
            }

            if ((!uiAssembly && showAdvanced) ||
                (showTaskList && screen in setOf(TransferScreen.COPY, TransferScreen.HANDOFF, TransferScreen.JOINT,
                    TransferScreen.SEND_MAP, TransferScreen.SEND_PARTS))) {
                if (existing.isNotEmpty()) Text("Downloads on this device", fontSize = 19.sp)
                for ((id, name) in existing) {
                    ContinuityAction(name, navigationEnabled && store != null) {
                        val mode = screen
                        runOperation {
                            val s = requireNotNull(store)
                            val transferId = "${s.deviceId}:$id"
                            when (mode) {
                                TransferScreen.ADVANCED -> {
                                    captureOriginal(id, transferId)
                                    pendingExport = withContext(Dispatchers.IO) { s.exportPassport(transferId) }
                                    save.launch("continuity.hget")
                                }
                                TransferScreen.SEND_PARTS -> showTransferQr(transferId, TransferQrPayload.Kind.PARTS) { offer ->
                                    offer.serve(s, transferId) {
                                        kotlinx.coroutines.runBlocking { captureOriginal(id, transferId) }
                                    }
                                }
                                else -> sendMapQr(transferId, mode, originalId = id)
                            }
                            if (withContext(Dispatchers.IO) { s.load(transferId) } != null) {
                                selected = transferId
                                localVerified = null
                                showTaskList = false
                                if (mode == TransferScreen.JOINT || mode == TransferScreen.HANDOFF || mode == TransferScreen.COPY) screen = TransferScreen.RESUME
                                refresh()
                            }
                        }
                    }
                }
            }
            }
            }
        }
    }
}


private enum class TransferScreen(val title: String, val label: String) {
    MENU("Device transfer", ""), SEND("Send", "Send"), RECEIVE("Receive", "Receive"),
    FILES("Send files", "Send files"),
    CONTEXT("Transfer download", ""), SEND_MAP("Send download details", "Send download details"),
    SEND_PARTS("Send saved parts", "Send saved parts"),
    ASSEMBLE("Assemble file", "Assemble"), RESUME("Transferred downloads", "Transferred downloads"),
    COPY("Copy download", "Copy download"),
    HANDOFF("Move a download", "Move a download"), JOINT("Download together", "Download together"),
    ADVANCED("Advanced options", "Advanced options"), INCOMING("Received file", "")
}

@Composable
private fun TransferMenu(enabled: Boolean, navigate: (TransferScreen) -> Unit) {
    for ((left, right) in listOf(
        TransferScreen.SEND to TransferScreen.RECEIVE,
        TransferScreen.RESUME to TransferScreen.ASSEMBLE,
        TransferScreen.SEND_PARTS to TransferScreen.ADVANCED,
    )) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TransferTile(left, enabled, Modifier.weight(1f).fillMaxHeight()) { navigate(left) }
            TransferTile(right, enabled, Modifier.weight(1f).fillMaxHeight()) { navigate(right) }
        }
    }

}

@Composable
private fun TransferTile(screen: TransferScreen, enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    val primary = screen == TransferScreen.SEND || screen == TransferScreen.RECEIVE
    val tint = (if (primary) homeAccent() else myColors.onSurface).copy(alpha = if (enabled) 1f else .45f)
    val card = when (screen) {
        TransferScreen.SEND -> modifier.transferSurface()
        TransferScreen.RECEIVE -> modifier.clip(RoundedCornerShape(26.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(
                myColors.primary.copy(alpha = .32f), myColors.secondary.copy(alpha = .12f))))
        else -> modifier.hyperGetGlass(20.dp, surface = GlassSurface.Control)
    }
    Column(card.heightIn(min = if (primary) 118.dp else 96.dp).clickable(enabled = enabled, onClick = action)
        .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
        Canvas(Modifier.size(if (primary) 42.dp else 30.dp)) {
            val u = size.minDimension / 48f
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(tint, Offset(x1*u,y1*u), Offset(x2*u,y2*u), strokeWidth = 2.8f*u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            fun rect(x: Float,y: Float,w: Float,h: Float) =
                drawRoundRect(tint, Offset(x*u,y*u), Size(w*u,h*u), androidx.compose.ui.geometry.CornerRadius(3*u),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.4f*u))
            fun arrow(up: Boolean, x: Float) {
                val end = if (up) 5f else 28f
                line(x, if (up) 29f else 5f, x, end)
                val tail = if (up) end+7 else end-7
                line(x,end,x-7,tail); line(x,end,x+7,tail)
            }
            when (screen) {
                TransferScreen.RECEIVE -> {
                    rect(5f,5f,13f,13f); rect(30f,5f,13f,13f); rect(5f,30f,13f,13f)
                    line(29f,29f,35f,29f); line(35f,29f,35f,36f); line(42f,35f,42f,43f)
                    line(29f,37f,29f,43f); line(3f,24f,45f,24f)
                }
                TransferScreen.SEND, TransferScreen.SEND_MAP, TransferScreen.FILES -> {
                    rect(4f,5f,24f,37f); line(10f,14f,22f,14f); line(10f,21f,20f,21f); line(10f,28f,18f,28f)
                    arrow(screen != TransferScreen.RECEIVE,38f)
                }
                TransferScreen.SEND_PARTS -> {
                    rect(4f,7f,11f,11f); rect(18f,7f,11f,11f); rect(4f,21f,11f,11f); rect(18f,21f,11f,11f)
                    arrow(screen == TransferScreen.SEND_PARTS,39f)
                }
                TransferScreen.ASSEMBLE -> {
                    rect(3f,5f,11f,11f); rect(19f,5f,11f,11f); rect(35f,5f,10f,11f)
                    line(8f,19f,24f,27f); line(24f,19f,24f,27f); line(40f,19f,24f,27f); rect(13f,29f,22f,15f)
                }
                TransferScreen.RESUME -> { line(16f,7f,38f,24f); line(38f,24f,16f,41f); line(16f,41f,16f,7f) }
                else -> {
                    rect(3f,8f,16f,32f); rect(29f,8f,16f,32f)
                    line(19f,24f,29f,24f); line(24f,19f,29f,24f); line(24f,29f,29f,24f)
                    if (screen == TransferScreen.JOINT) { line(19f,31f,29f,31f); line(19f,31f,24f,36f) }
                }
            }
        }
        Text(screen.label, color = myColors.onSurface.copy(alpha = if (enabled) 1f else .5f),
            fontSize = if (primary) 18.sp else 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

internal object TransferQrPayload {
    enum class Kind(val wire: String) { MAP("map"), MOVE("move"), PARTS("parts"), FILES("files") }

    data class Transfer(val id: String, val invitation: String, val kind: Kind, val direct: DirectTransferNetwork?)

    fun encode(id: String, invitation: String, kind: Kind, direct: DirectTransferNetwork? = null): String {
        val version = if (direct == null && kind !in setOf(Kind.MOVE, Kind.FILES)) "HGQR1" else "HGQR2"
        val fields = listOf(version, kind.wire, id, invitation)
        return if (direct == null) fields.joinToString("\n") else
            (fields + listOf(direct.ssid, direct.passphrase)).joinToString("\n")
    }

    fun parse(payload: String): Transfer {
        require(payload.length <= 1024)
        val fields = payload.trim().lines()
        require(fields.size == 4 || fields.size == 6)
        val version = fields[0]
        require(version == "HGQR1" || version == "HGQR2")
        val kind = Kind.entries.firstOrNull { it.wire == fields[1] } ?: error("Unknown transfer type")
        require(version == "HGQR2" || (fields.size == 4 && kind !in setOf(Kind.MOVE, Kind.FILES)))
        val id = fields[2]
        require(id.isNotBlank() && id.length <= 128 && id.encodeToByteArray().size <= 512 && id.none { it.isISOControl() })
        val invitation = fields[3]
        val endpoint = invitation.split(':')
        require(endpoint.size == 4 && endpoint[0] == "HG1")
        val ipv4 = endpoint[1].split('.')
        require(ipv4.size == 4 && ipv4.all { part -> part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255 })
        val first = ipv4[0].toInt()
        val second = ipv4[1].toInt()
        require(first == 10 || first == 127 || (first == 192 && second == 168) ||
            (first == 172 && second in 16..31) || (first == 169 && second == 254))
        require(endpoint[2].toIntOrNull() in 1024..65535 && endpoint[3].matches(Regex("[A-Za-z0-9_-]{43}")))
        val direct = if (fields.size == 6) DirectTransferNetwork(fields[4], fields[5]) else null
        return Transfer(id, invitation, kind, direct)
    }
}

/** Prefer the actual Wi-Fi link (including 5 GHz), not a cellular/VPN address.
 * Hotspot hosts may expose the AP interface outside ConnectivityManager. */
private fun localTransferAddress(context: Context): String? {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val wifi = cm.allNetworks.firstNotNullOfOrNull { network ->
        val capabilities = cm.getNetworkCapabilities(network)
        if (capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true)
            cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<java.net.Inet4Address>()?.firstOrNull { it.isSiteLocalAddress }
        else null
    }
    if (wifi != null) return wifi.hostAddress
    return java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        ?: ContinuityPairingDiscovery.localAddress()?.hostAddress
}

@Composable
private fun TransferQr(payload: String) {
    val matrix = remember(payload) {
        com.google.zxing.qrcode.QRCodeWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 1, 1)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(240.dp).background(Color.White)) {
            val unit = (size.minDimension.toInt() / matrix.width).coerceAtLeast(1).toFloat()
            val left = ((size.width - matrix.width * unit) / 2f).toInt()
            val top = ((size.height - matrix.height * unit) / 2f).toInt()
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(left + x * unit, top + y * unit), Size(unit, unit))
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
    val important = label == "Resume download" || label == "Show QR" || label == "Assemble file" || label == "Save link"
    val destructive = label.startsWith("Delete") || label.startsWith("Clear ")
    val accent = if (destructive) myColors.error else homeAccent()
    val ink = if (important || destructive) accent else myColors.onSurface
    Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(15.dp))
        .background(if (important) accent.copy(alpha = .15f) else myColors.onSurface.copy(alpha = .065f))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 15.dp, vertical = 12.dp),
        contentAlignment = if (important) Alignment.Center else Alignment.CenterStart) {
        Text(label, fontSize = 16.sp, fontWeight = if (important) FontWeight.SemiBold else FontWeight.Normal,
            color = ink.copy(alpha = if (enabled) 1f else .45f))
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
                    val color = if (advanced) deviceColor(id) else if (id == localId) Color(0xFF38C697) else Color(0xFF659AFF)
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
    if (advanced || assembly || groups.keys.any { it != localId }) for ((id, parts) in groups) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(if (advanced) deviceColor(id) else if (id == localId) Color(0xFF38C697) else Color(0xFF659AFF), RoundedCornerShape(3.dp)))
            Text((if (id == localId) "This device" else if (!advanced && groups.size <= 2) "Other device" else "Device " + id.take(8)) +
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
