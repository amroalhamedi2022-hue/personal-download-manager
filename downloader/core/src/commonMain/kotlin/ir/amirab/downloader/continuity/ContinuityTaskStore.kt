package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class ContinuityLocalPart(val receipt: ContinuityReceipt, val fileId: String)

@Serializable
data class ContinuityOriginalSource(val absolutePath: String, val receipts: List<ContinuityReceipt>)

/** Historical record of a successful readback, not proof the output still exists. */
@Serializable
data class ContinuityAssemblyRecord(val sha256: String, val size: Long, val verifiedAt: Long, val readbackVerified: Boolean = true)

@Serializable
data class ContinuityTaskState(
    val passport: ContinuityPassport,
    val localParts: List<ContinuityLocalPart> = emptyList(),
    val originalSource: ContinuityOriginalSource? = null,
    val lastAssembly: ContinuityAssemblyRecord? = null,
    val jointPlan: ContinuityJointPlan? = null,
    val freezes: List<JointFreeze> = emptyList(),
    val measuredBytesPerSecond: Long = 0,
    val localPaused: Boolean = false,
)

/**
 * Single-process private storage. Instantiate once per application and use
 * on an I/O dispatcher. A passport is user-supplied metadata, not a trusted
 * assertion of peer availability. No network operation happens on import.
 */
class ContinuityTaskStore(private val root: File, val deviceId: String) {
    init { require(deviceId.isNotBlank() && deviceId.length <= 128) }
    private val json = Json { ignoreUnknownKeys = false }
    private fun folder(id: String): File {
        require(id.isNotBlank() && id.length <= 128)
        return root.resolve(MessageDigest.getInstance("SHA-256")
            .digest(id.encodeToByteArray()).continuityHex())
    }
    private fun stateFile(id: String) = folder(id).resolve("state.json")
    private fun fileFor(id: String, fileId: String): File {
        require(fileId.matches(Regex("[a-f0-9-]{36}")))
        return folder(id).resolve("$fileId.chunk")
    }
    private fun validate(state: ContinuityTaskState): ContinuityTaskState {
        val claims = state.passport.validate().receipts.toHashSet()
        require(state.localParts.size <= ContinuityCoverage.MAX_RECEIPTS)
        require(state.localParts.map { it.receipt.range }.distinct().size == state.localParts.size)
        require(state.localParts.map { it.fileId }.distinct().size == state.localParts.size)
        state.localParts.forEach {
            require(it.receipt in claims)
            fileFor(state.passport.manifest.downloadId, it.fileId)
        }
        state.originalSource?.let { source ->
            require(File(source.absolutePath).isAbsolute)
            require(source.receipts.all { it in claims && it.deviceId == deviceId })
            require(source.receipts.distinctBy { it.range }.size == source.receipts.size)
        }
        require(state.measuredBytesPerSecond >= 0)
        require(state.jointPlan != null || state.freezes.isEmpty())
        state.jointPlan?.let { plan ->
            plan.validate()
            require(sameIdentity(plan.base, state.passport))
            require(claims.containsAll(plan.base.manifest.receipts))
            require(plan.acceptsAll(state.passport.manifest.receipts))
            require(plan.devices.any { it.id == deviceId })
            validateFreezes(plan, state.passport, state.freezes)
        }
        state.lastAssembly?.let {
            require(it.size == state.passport.manifest.fileSize && it.verifiedAt >= 0)
            require(it.sha256.length == 64 && it.sha256.all { c -> c in '0'..'9' || c in 'a'..'f' })
            require(state.passport.manifest.expectedSha256 == null ||
                state.passport.manifest.expectedSha256 == it.sha256)
            require(state.passport.validate().allBytesClaimed)
        }
        return state
    }
    private fun persist(state: ContinuityTaskState) {
        validate(state)
        val target = stateFile(state.passport.manifest.downloadId)
        require(target.parentFile.isDirectory || target.parentFile.mkdirs())
        val bytes = json.encodeToString(ContinuityTaskState.serializer(), state).encodeToByteArray()
        require(bytes.size <= 24 * 1024 * 1024)
        val staged = Files.createTempFile(target.parentFile.toPath(), ".state-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(bytes); it.fd.sync() }
            // Fail closed if atomic replacement is unsupported on this filesystem.
            Files.move(staged, target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(staged) }
    }
    @Synchronized
    fun load(id: String): ContinuityTaskState? {
        val f = stateFile(id)
        if (!f.exists()) return null
        require(f.isFile && f.length() in 1..24L * 1024 * 1024)
        val state = validate(json.decodeFromString(ContinuityTaskState.serializer(), f.readText()))
        require(state.passport.manifest.downloadId == id)
        return state
    }
    data class Inventory(val tasks: List<ContinuityTaskState>, val unreadableTasks: Int)

    /** A damaged task never hides its healthy neighbours. Keep invalid files
     * untouched and count them explicitly; direct load still fails closed. */
    @Synchronized
    fun inventory(): Inventory {
        if (!root.exists()) return Inventory(emptyList(), 0)
        val dirs = root.listFiles() ?: throw IOException("Unable to list Continuity storage")
        val tasks = mutableListOf<ContinuityTaskState>()
        var unreadable = 0
        for (dir in dirs.filter { it.isDirectory && it.name.matches(Regex("[a-f0-9]{64}")) }) {
            val f = dir.resolve("state.json")
            if (!f.exists()) continue
            try {
                require(f.isFile && f.length() in 1..24L * 1024 * 1024)
                val state = validate(json.decodeFromString(ContinuityTaskState.serializer(), f.readText()))
                require(folder(state.passport.manifest.downloadId).name == dir.name)
                tasks += state
            } catch (_: Exception) { unreadable++ }
        }
        return Inventory(tasks.sortedBy { it.passport.manifest.fileName.lowercase() }, unreadable)
    }

    @Synchronized
    fun list(): List<ContinuityTaskState> = inventory().tasks

    /** Metadata-only queue summary. No network, part hashing or file copying. */
    @Synchronized
    fun queueSummary(): ContinuityQueueSummary {
        val inventory = inventory()
        return ContinuityQueueSummary.from(inventory.tasks, deviceId, inventory.unreadableTasks)
    }
    private fun sameIdentity(a: ContinuityPassport, b: ContinuityPassport): Boolean =
        a.resourceFingerprint == b.resourceFingerprint && a.strongETag == b.strongETag &&
            a.manifest.downloadId == b.manifest.downloadId && a.manifest.fileSize == b.manifest.fileSize &&
            a.manifest.fileName == b.manifest.fileName && a.manifest.expectedSha256 == b.manifest.expectedSha256

    @Synchronized
    fun activateJointPlan(plan: ContinuityJointPlan): ContinuityTaskState {
        plan.validate()
        require(plan.devices.any { it.id == deviceId }) { "Device is not assigned to this plan" }
        val id = plan.base.manifest.downloadId
        val old = load(id)
        if (old?.jointPlan != null) {
            require(old.jointPlan == plan) { "Conflicting joint plan" }
            return old
        }
        if (old != null) require(old.passport == plan.base) { "Task changed since plan creation" }
        else require(plan.base.manifest.receipts.none { it.deviceId == deviceId }) { "Unknown local claims" }
        return (old ?: ContinuityTaskState(plan.base)).copy(jointPlan = plan).also { persist(it) }
    }

    @Synchronized
    fun createRemoteDownload(passport: ContinuityPassport, target: String): ContinuityTaskState {
        val id = passport.manifest.downloadId
        require(load(id) == null) { "Task already exists" }
        require(passport.manifest.receipts.isEmpty()) { "New remote download must have no existing parts" }
        val plan = ContinuityJointPlan.handoff(passport, deviceId, target)
        val freeze = JointFreeze(deviceId, JointFreeze.digest(deviceId, passport))
        val state = ContinuityTaskState(passport, jointPlan = plan, freezes = listOf(freeze), localPaused = true)
        ContinuityDocumentCodec.encode(ContinuityPassportDocument(passport, plan, freezes = state.freezes))
        persist(state)
        return state
    }

    /** Atomically stop the sending device and assign every missing range to
     * one named target. A previous allocation must be fully frozen; a passive
     * former sender already has a durable freeze in the handoff document.
     * The metadata is cooperative, not a digitally signed ownership token. */
    @Synchronized
    fun handoffTo(id: String, target: String): ContinuityTaskState {
        val state = requireNotNull(load(id))
        require(target != deviceId)
        val previous = state.jointPlan
        val priorFreezes = if (previous == null) emptyList() else {
            require(previous.devices.first().id == deviceId) { "Only the current coordinator may hand off" }
            val own = JointFreeze(deviceId, JointFreeze.digest(deviceId, state.passport), state.measuredBytesPerSecond)
            val freezes = if (state.freezes.any { it.deviceId == deviceId }) state.freezes
                else mergeFreezes(state.freezes, listOf(own))
            require(freezes.map { it.deviceId }.toSet() == previous.devices.map { it.id }.toSet()) {
                "Freeze all other workers first"
            }
            freezes
        }
        val plan = ContinuityJointPlan.handoff(state.passport, deviceId, target, previous, priorFreezes)
        val passive = JointFreeze(deviceId, JointFreeze.digest(deviceId, state.passport), state.measuredBytesPerSecond)
        val next = state.copy(jointPlan = plan, freezes = listOf(passive), localPaused = true)
        ContinuityDocumentCodec.encode(ContinuityPassportDocument(next.passport, plan, freezes = next.freezes))
        persist(next)
        return next
    }

    /** Stop fetching under this allocation permanently, until a valid
     * successor arrives. Store lock serializes this with the current chunk. */
    @Synchronized
    fun freezeJointPlan(id: String): ContinuityTaskState {
        val state = requireNotNull(load(id))
        val plan = requireNotNull(state.jointPlan)
        if (state.freezes.any { it.deviceId == deviceId }) return state
        val ack = JointFreeze(deviceId, JointFreeze.digest(deviceId, state.passport), state.measuredBytesPerSecond)
        return state.copy(freezes = mergeFreezes(state.freezes, listOf(ack))).also { persist(it) }
    }

    /** All previous workers must have explicitly frozen. The first device is
     * the coordinator, and may issue exactly one successor from this state.
     * Unknown speeds use the mean of positive samples, or equal weights.
     * No silent reassignment of offline devices. */
    @Synchronized
    fun rebalanceJointPlan(id: String, deviceIds: List<String>): ContinuityTaskState {
        val state = requireNotNull(load(id))
        val plan = requireNotNull(state.jointPlan)
        require(plan.devices.first().id == deviceId) { "Only the plan coordinator can rebalance" }
        require(deviceIds.firstOrNull() == deviceId)
        require(state.freezes.map { it.deviceId }.toSet() == plan.devices.map { it.id }.toSet()) {
            "Every previous worker must confirm a durable stop"
        }
        val samples = state.freezes.associate { it.deviceId to it.bytesPerSecond }
        val known = samples.values.filter { it > 0 }
        val fallback = if (known.isEmpty()) 1.0 else known.map { it.toDouble() }.average()
        val speeds = deviceIds.map { (samples[it] ?: 0).takeIf { n -> n > 0 }?.toDouble() ?: fallback }
        val maximum = speeds.maxOrNull() ?: error("No workers")
        val devices = deviceIds.mapIndexed { i, id -> JointDevice(id, (speeds[i] / maximum * 1_000_000).toInt().coerceIn(1, 1_000_000)) }
        val next = ContinuityJointPlan.create(state.passport, devices, JointMode.WEIGHTED,
            previous = plan, previousFreezes = state.freezes)
        val updated = state.copy(jointPlan = next, freezes = emptyList())
        ContinuityDocumentCodec.encode(ContinuityPassportDocument(updated.passport, next))
        persist(updated)
        return updated
    }

    /** Accept a new task or strictly compatible, non-regressing snapshot.
     * A stale compatible import is idempotent; divergent claims are rejected.
     * Explicit transfer/merge protocols will resolve such conflicts later.
     */
    @Synchronized
    fun importPassport(bytes: ByteArray): ContinuityTaskState {
        val document = ContinuityDocumentCodec.decode(bytes)
        val incoming = document.passport
        val m = incoming.manifest
        val incomingPlan = document.jointPlan
        val old = load(m.downloadId)
        // A retired worker's archived snapshot can still contribute
        // known parts, but must never reactivate that old allocation.
        val active = old?.jointPlan
        if (old != null && active != null && incomingPlan != null &&
            (active.previousPlanId == incomingPlan.planId || incomingPlan.planId in active.retiredPlanIds)) {
            require(sameIdentity(old.passport, incoming))
            require(active.base.manifest.receipts.toSet().containsAll(m.receipts)) { "Late claims from retired plan" }
            return old
        }
        if (incomingPlan != null) require(incomingPlan.devices.any { it.id == deviceId }) {
            "Device is not assigned to this plan"
        }
        if (old == null) {
            require(m.receipts.none { it.deviceId == deviceId }) { "Unknown local claims" }
            require(document.freezes.none { it.deviceId == deviceId }) { "Unknown local freeze" }
            return ContinuityTaskState(incoming, jointPlan = incomingPlan, freezes = document.freezes).also { persist(it) }
        }
        if (incomingPlan != null && active != null && incomingPlan != active) {
            require(incomingPlan.previousPlanId == active.planId &&
                (incomingPlan.handoffFrom ?: incomingPlan.devices.first().id) == active.devices.first().id) {
                "Conflicting joint plan"
            }
            require(sameIdentity(old.passport, incoming))
            val own = old.freezes.singleOrNull { it.deviceId == deviceId } ?: error("Freeze the current allocation first")
            require(own in incomingPlan.previousFreezes)
            require(incomingPlan.previousFreezes.map { it.deviceId }.toSet() == active.devices.map { it.id }.toSet())
            require(incomingPlan.previousFreezes.containsAll(old.freezes))
            require(incomingPlan.retiredPlanIds == active.retiredPlanIds + listOfNotNull(active.previousPlanId))
            require(active.acceptsAll(incomingPlan.base.manifest.receipts))
            require(incomingPlan.base.manifest.receipts.toSet().containsAll(old.passport.manifest.receipts))
            require(m.receipts.filter { it.deviceId == deviceId }.all { it in old.passport.manifest.receipts })
            require(document.freezes.none { it.deviceId == deviceId })
            return old.copy(passport = incoming, jointPlan = incomingPlan, freezes = document.freezes,
                localPaused = if (incomingPlan.handoffFrom != null && incomingPlan.devices.first().id == deviceId)
                    false else old.localPaused).also { persist(it) }
        }
        // Adopt the plan and merged receipts in one durable write, never a
        // half-imported plan followed by a potentially failing progress import.
        if (incomingPlan != null && old.jointPlan == null)
            require(old.passport == incomingPlan.base) { "Task changed since plan creation" }
        val previous = old.passport.manifest
        require(incoming.resourceFingerprint == old.passport.resourceFingerprint &&
            incoming.strongETag == old.passport.strongETag &&
            m.fileSize == previous.fileSize && m.fileName == previous.fileName &&
            m.expectedSha256 == previous.expectedSha256) { "Conflicting task identity" }
        val priorClaims = previous.receipts.toSet()
        val newClaims = m.receipts.toSet()
        (old.jointPlan ?: incomingPlan)?.let { plan ->
            require(plan.acceptsAll(newClaims)) { "Receipt is outside the joint plan" }
            require((newClaims - priorClaims).none { it.deviceId == deviceId }) { "Unknown local claims" }
            val merged = (priorClaims + newClaims).toList().sortedWith(
                compareBy<ContinuityReceipt> { it.range.start }.thenBy { it.deviceId })
            require(document.freezes.filter { it.deviceId == deviceId }.all { it in old.freezes || merged.any { receipt -> receipt.deviceId == deviceId && receipt.manualResume } }) {
                "Only this device may freeze its local allocation"
            }
            // A manually resumed worker may invalidate its former stop acknowledgement.
            // Keep legacy strict freeze behavior for ordinary shared downloads.
            val resumed = merged.filter { it.manualResume }.map { it.deviceId }.toSet()
            val freezes = mergeFreezes(old.freezes.filterNot { it.deviceId in resumed }, document.freezes.filterNot { it.deviceId in resumed })
            if (merged.toSet() == priorClaims) {
                if (old.jointPlan != null && freezes == old.freezes) return old
                return old.copy(jointPlan = plan, freezes = freezes).also { persist(it) }
            }
            val latest = maxOf(previous.generation, m.generation)
            require(latest < Long.MAX_VALUE)
            val updated = old.copy(passport = old.passport.copy(manifest =
                previous.copy(generation = latest + 1, receipts = merged)), jointPlan = plan, freezes = freezes)
            persist(updated)
            return updated
        }
        if (priorClaims.containsAll(newClaims) && m.generation <= previous.generation) return old
        require(m.generation > previous.generation && newClaims.containsAll(priorClaims)) {
            "Divergent or stale task snapshot"
        }
        require((newClaims - priorClaims).none { it.deviceId == deviceId }) { "Unknown local claims" }
        return old.copy(passport = incoming).also { persist(it) }
    }
    /**
     * Register locally captured bytes without copying the partial file.
     * Only the download manager calls this after a durable pause; paths are
     * never accepted from portable passports. Recheck each range before use.
     */
    @Synchronized
    fun registerOriginal(passport: ContinuityPassport, file: File): ContinuityTaskState {
        passport.validate()
        val m = passport.manifest
        require(file.isFile && file.length() == m.fileSize)
        require(m.receipts.all { it.deviceId == deviceId })
        val previous = load(m.downloadId)
        if (previous != null) {
            require(previous.passport.resourceFingerprint == passport.resourceFingerprint &&
                previous.passport.strongETag == passport.strongETag &&
                previous.passport.manifest.fileSize == m.fileSize &&
                previous.passport.manifest.fileName == m.fileName &&
                previous.originalSource?.receipts?.toSet() == m.receipts.toSet()) {
                "Existing continuity task differs; use its saved passport"
            }
            return previous
        }
        val state = ContinuityTaskState(passport, originalSource =
            ContinuityOriginalSource(file.absolutePath, m.receipts))
        persist(state)
        return state
    }

    /** Retire only an unshared local capture, after explicit owner confirmation.
     * Preserve metadata and all file bytes. Distributed allocations fail closed. */
    @Synchronized
    fun retireUnsharedOriginal(id: String) {
        require(id.startsWith("$deviceId:"))
        val state = load(id) ?: return
        val original = requireNotNull(state.originalSource)
        require(state.jointPlan == null && state.freezes.isEmpty() &&
            state.localParts.isEmpty() && state.lastAssembly == null &&
            state.passport.manifest.receipts.toSet() == original.receipts.toSet()) {
            "Shared or independently downloaded parts require coordinated recovery"
        }
        val source = stateFile(id)
        Files.move(source.toPath(), source.parentFile.resolve("retired-" + UUID.randomUUID() + ".json").toPath(),
            StandardCopyOption.ATOMIC_MOVE)
    }

    /** Owner-requested local deletion. Never follow symlinks or delete the original
     * download path or an exported document. A rename removes the record atomically;
     * only app-private transfer files are then reclaimed. */
    @Synchronized
    fun deleteLocalTask(id: String): Boolean {
        val state = load(id) ?: return true
        val dir = folder(id)
        val original = state.originalSource?.let { File(it.absolutePath).canonicalFile.toPath() }
        require(original == null || !original.startsWith(dir.canonicalFile.toPath())) {
            "Original source must remain outside transfer storage"
        }
        val tombstone = root.resolve(".deleted-" + UUID.randomUUID())
        Files.move(dir.toPath(), tombstone.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return runCatching {
            Files.walk(tombstone.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
            true
        }.getOrDefault(false)
    }

    /** Explicit independent recovery. Copy only locally verified bytes into a fresh
     * identity, without changing the shared allocation or claiming remote bytes. */
    @Synchronized
    fun forkIndependent(id: String, newId: String = UUID.randomUUID().toString()): ContinuityTaskState {
        val state = requireNotNull(load(id))
        require(newId != id && load(newId) == null)
        val receipts = availableLocalReceipts(id, state)
        val copiedReceipts = receipts.map { it.copy(deviceId = deviceId) }
        val passport = state.passport.copy(manifest = state.passport.manifest.copy(
            downloadId = newId, generation = 1, receipts = copiedReceipts))
        persist(ContinuityTaskState(passport))
        try {
            for ((index, receipt) in receipts.withIndex()) {
                receivePart(newId, copiedReceipts[index]) { openLocalPartForCopy(id, receipt) }
            }
            return requireNotNull(load(newId))
        } catch (e: Exception) {
            runCatching { deleteLocalTask(newId) }
            throw e
        }
    }

    /** Temporary transfer snapshot. Original ranges are referenced directly and
     * immutable private chunks are hard-linked when supported, not recopied.
     * The stream checks the digest as it sends; the receiver owns its own bytes. */
    @Synchronized
    fun forkForTransfer(id: String, newId: String): ContinuityTaskState {
        val state = requireNotNull(load(id))
        require(newId != id && load(newId) == null)
        val available = availableLocalReceipts(id, state)
        val remapped = available.associateWith { it.copy(deviceId = deviceId) }
        val local = state.localParts.filter { part ->
            part.receipt in remapped && fileFor(id, part.fileId).let { it.isFile && it.length() == part.receipt.range.length }
        }
        val linked = local.map { it.copy(receipt = remapped.getValue(it.receipt)) }
        val original = state.originalSource?.let { source ->
            val receipts = source.receipts.filter { it in remapped && local.none { p -> p.receipt.range == it.range } }
                .map { remapped.getValue(it) }
            if (receipts.isEmpty()) null else source.copy(receipts = receipts)
        }
        val passport = state.passport.copy(manifest = state.passport.manifest.copy(
            downloadId = newId, generation = 1, receipts = remapped.values.toList()))
        val snapshot = ContinuityTaskState(passport, localParts = linked, originalSource = original)
        persist(snapshot)
        try {
            for (part in local) {
                val target = fileFor(newId, part.fileId).toPath()
                val from = fileFor(id, part.fileId).toPath()
                try { Files.createLink(target, from) }
                catch (_: IOException) { Files.copy(from, target) }
                catch (_: UnsupportedOperationException) { Files.copy(from, target) }
            }
            return snapshot
        } catch (e: Exception) {
            runCatching { deleteLocalTask(newId) }
            throw e
        }
    }

    @Synchronized
    fun exportPassport(id: String): ByteArray =
        requireNotNull(load(id)).let { state ->
            ContinuityDocumentCodec.encode(ContinuityPassportDocument(state.passport, state.jointPlan, freezes = state.freezes))
        }

    /** Local-only gate. Neither a portable passport nor progress sync may
     * clear it. Remote commands are authorized by the separate trusted
     * control session; a resume never bypasses a frozen allocation. */
    @Synchronized
    fun setLocalPaused(id: String, paused: Boolean, manualResume: Boolean = false): ContinuityTaskState {
        val state = requireNotNull(load(id))
        if (!paused && !manualResume) check(state.freezes.none { it.deviceId == deviceId }) { "Allocation is frozen" }
        val freezes = if (!paused && manualResume) state.freezes.filterNot { it.deviceId == deviceId } else state.freezes
        if (state.localPaused == paused && freezes == state.freezes) return state
        return state.copy(localPaused = paused, freezes = freezes).also { persist(it) }
    }

    @Synchronized
    fun remoteControl(id: String, command: ContinuityRemoteCommand): ContinuityRemoteStatus =
        remoteControlBound(id, command, null)

    @Synchronized
    internal fun remoteControlBound(id: String, command: ContinuityRemoteCommand,
                                    identity: ByteArray?): ContinuityRemoteStatus {
        val before = requireNotNull(load(id))
        if (identity != null) require(MessageDigest.isEqual(identity,before.passport.remoteIdentity())) {
            "Remote task representation does not match"
        }
        val state = when (command) {
            ContinuityRemoteCommand.STATUS -> requireNotNull(load(id))
            ContinuityRemoteCommand.PAUSE -> setLocalPaused(id, true)
            ContinuityRemoteCommand.RESUME -> setLocalPaused(id, false)
        }
        val coverage = state.passport.validate()
        val frozen = state.freezes.any { it.deviceId == deviceId }
        val more = if (state.jointPlan == null) !coverage.allBytesClaimed
            else state.jointPlan.nextRange(deviceId, coverage) != null
        return ContinuityRemoteStatus(deviceId, coverage.downloadedBytes, coverage.fileSize,
            state.localPaused, frozen, more)
    }

    /** One bounded, durable chunk per call; callers may stop between chunks.
     * A crash before metadata publication can leave an unclaimed orphan, never
     * a false completed receipt. Do not reuse or delete orphan data implicitly.
     */
    @Synchronized
    fun fetchNext(id: String, currentUrl: String, fetcher: ContinuityRangeFetcher, manualResume: Boolean = false): ContinuityTaskState {
        val state = requireNotNull(load(id))
        val passport = state.passport
        val coverage = passport.validate()
        if (state.localPaused) return state
        check(state.freezes.none { it.deviceId == deviceId }) { "Allocation is frozen; import a successor plan" }
        val range = if (state.jointPlan != null) (state.jointPlan.nextRange(deviceId, coverage)
            ?: if (manualResume) state.jointPlan.nextRange(deviceId, coverage, allMissing = true) else null) ?: return state
        else {
            val missing = coverage.missing().firstOrNull() ?: return state
            ContinuityRange(missing.start, missing.start + minOf(missing.length, ContinuityJointPlan.CHUNK))
        }
        require(passport.manifest.generation < Long.MAX_VALUE)
        require(passport.manifest.receipts.size < ContinuityCoverage.MAX_RECEIPTS)
        val fileId = UUID.randomUUID().toString()
        val started = System.nanoTime()
        val fetched = fetcher.fetch(passport, currentUrl, range, deviceId, fileFor(id, fileId))
        val receipt = if (manualResume && state.jointPlan != null) fetched.copy(manualResume = true) else fetched
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L)
        val sample = (range.length.toDouble() * 1_000_000_000.0 / elapsed).toLong().coerceAtLeast(1L)
        val measured = if (state.measuredBytesPerSecond == 0L) sample
            else (state.measuredBytesPerSecond * 0.7 + sample * 0.3).toLong().coerceAtLeast(1L)
        val m = passport.manifest
        val next = state.copy(
            passport = passport.copy(manifest = m.copy(generation = m.generation + 1,
                receipts = m.receipts + receipt)),
            localParts = state.localParts + ContinuityLocalPart(receipt, fileId),
            measuredBytesPerSecond = measured,
        )
        persist(next)
        return next
    }

    /** Import a previously claimed range from USB, a peer stream, or other
     * explicitly selected source. The original contributor is unchanged.
     * No data is published locally until length and digest match.
     */
    @Synchronized
    fun receivePart(id: String, receipt: ContinuityReceipt, open: () -> InputStream): ContinuityTaskState {
        val state = requireNotNull(load(id))
        require(receipt in state.passport.manifest.receipts)
        val existing = state.localParts.firstOrNull { it.receipt.range == receipt.range }
        if (existing != null && verifyPart(id, existing)) return state
        val original = state.originalSource?.receipts?.firstOrNull {
            it.range == receipt.range && it.sha256 == receipt.sha256
        }
        if (original != null && digestMatches(original) { openOriginal(state, original) }) return state
        val fileId = UUID.randomUUID().toString()
        val dest = fileFor(id, fileId)
        val staged = Files.createTempFile(dest.parentFile.toPath(), ".receive-", ".tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            FileOutputStream(staged.toFile()).use { output ->
                open().use { input ->
                    var remaining = receipt.range.length
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (read <= 0) throw IOException("Incomplete part")
                        output.write(buffer, 0, read); digest.update(buffer, 0, read); remaining -= read
                    }
                    if (input.read() != -1) throw IOException("Unexpected part length")
                }
                output.fd.sync()
            }
            if (digest.digest().continuityHex() != receipt.sha256) throw IOException("Part checksum mismatch")
            Files.move(staged, dest.toPath())
            return state.copy(localParts = state.localParts.filterNot { it.receipt.range == receipt.range } +
                ContinuityLocalPart(receipt, fileId)).also { persist(it) }
        } finally { Files.deleteIfExists(staged) }
    }
    /** Explicit repair of one claimed-but-unavailable local interval using HTTP.
     * Never changes the global downloaded byte count or original device color.
     * May use internet data, so the UI must obtain explicit user action. */
    @Synchronized
    fun repairFirstLocalPart(id: String, currentUrl: String, fetcher: ContinuityRangeFetcher): ContinuityTaskState {
        val state = requireNotNull(load(id))
        val available = verifiedLocalReceipts(id).map { it.range }.toHashSet()
        val receipt = state.passport.validate().receipts.distinctBy { it.range }
            .firstOrNull { it.range !in available } ?: return state
        val fileId = UUID.randomUUID().toString()
        val repaired = fetcher.repair(state.passport, currentUrl, receipt, fileFor(id, fileId))
        require(repaired == receipt)
        val next = state.copy(localParts = state.localParts.filterNot { it.receipt.range == receipt.range } +
            ContinuityLocalPart(receipt, fileId))
        persist(next)
        return next
    }

    private fun openOriginal(state: ContinuityTaskState, receipt: ContinuityReceipt): InputStream {
        val source = state.originalSource ?: throw IOException("Original source missing")
        require(receipt in source.receipts)
        val file = File(source.absolutePath)
        if (!file.isFile || file.length() != state.passport.manifest.fileSize)
            throw IOException("Original partial moved or removed")
        val handle = RandomAccessFile(file, "r")
        try { handle.seek(receipt.range.start) } catch (e: Exception) { handle.close(); throw e }
        return object : InputStream() {
            private var remaining = receipt.range.length
            override fun read(): Int {
                if (remaining == 0L) return -1
                val value = handle.read()
                if (value >= 0) remaining--
                return value
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (remaining == 0L) return -1
                val count = handle.read(b, off, minOf(len.toLong(), remaining).toInt())
                if (count > 0) remaining -= count
                return count
            }
            override fun close() = handle.close()
        }
    }

    private fun digestMatches(receipt: ContinuityReceipt, open: () -> InputStream): Boolean {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            open().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || n.toLong() > receipt.range.length - total) return false
                    total += n
                    digest.update(buffer, 0, n)
                }
            }
            total == receipt.range.length && digest.digest().continuityHex() == receipt.sha256
        } catch (_: IOException) { false }
    }

    private fun verifyPart(id: String, local: ContinuityLocalPart): Boolean {
        val file = fileFor(id, local.fileId)
        if (!file.isFile || file.length() != local.receipt.range.length) return false
        return digestMatches(local.receipt) { file.inputStream() }
    }
    /** Receipt provenance is preserved even when copied onto another device. */
    @Synchronized
    fun verifiedLocalReceipts(id: String): List<ContinuityReceipt> =
        verifiedLocalReceipts(id, requireNotNull(load(id)))

    /** Capture matching metadata and local inventory under one lock.
     * Payload streaming is outside the lock; bytes are verified again. */
    internal data class TransferSnapshot(val document: ByteArray, val receipts: List<ContinuityReceipt>)

    @Synchronized
    internal fun transferSnapshot(id: String): TransferSnapshot {
        val state = requireNotNull(load(id))
        val doc = ContinuityDocumentCodec.encode(ContinuityPassportDocument(state.passport,state.jointPlan,
            freezes = state.freezes))
        return TransferSnapshot(doc,availableLocalReceipts(id,state))
    }

    /** Cheap inventory; length is not a checksum. The receiving writer or assembler
     * verifies the digest in its normal streaming pass. */
    private fun availableLocalReceipts(id: String, state: ContinuityTaskState): List<ContinuityReceipt> {
        val copied = state.localParts.filter {
            val f = fileFor(id, it.fileId)
            f.isFile && f.length() == it.receipt.range.length
        }.map { it.receipt }
        val originals = state.originalSource?.let {
            val f = File(it.absolutePath)
            if (f.isFile && f.length() == state.passport.manifest.fileSize) it.receipts else emptyList()
        }.orEmpty()
        return (copied + originals).distinctBy { it.range }
    }

    /** Read only sample bytes from recorded local intervals, never hash full chunks. */
    @Synchronized
    fun replacementSamples(id: String): List<Pair<LongRange, ByteArray>> {
        val state = requireNotNull(load(id))
        val receipts = availableLocalReceipts(id, state)
        val ranges = ir.amirab.downloader.downloaditem.http.httpReplacementSamples(
            receipts.map { it.range.start until it.range.endExclusive })
        return ranges.map { range ->
            val receipt = receipts.first { range.first >= it.range.start && range.last < it.range.endExclusive }
            val part = state.localParts.firstOrNull { it.receipt.range == receipt.range &&
                it.receipt.sha256 == receipt.sha256 && fileFor(id,it.fileId).let { f -> f.isFile && f.length() == receipt.range.length } }
            val file = if (part != null) fileFor(id,part.fileId)
                else File(requireNotNull(state.originalSource).absolutePath)
            val offset = if (part != null) range.first - receipt.range.start else range.first
            val bytes = ByteArray((range.last - range.first + 1).toInt())
            RandomAccessFile(file,"r").use { handle -> handle.seek(offset); handle.readFully(bytes) }
            range to bytes
        }
    }

    @Synchronized
    fun availableLocalBytes(id: String): Long =
        availableLocalReceipts(id, requireNotNull(load(id))).sumOf { it.range.length }

    @Synchronized
    internal fun openLocalPartForCopy(id: String, receipt: ContinuityReceipt): InputStream {
        val state = requireNotNull(load(id))
        require(receipt in state.passport.manifest.receipts)
        val local = state.localParts.firstOrNull { it.receipt.range == receipt.range && it.receipt.sha256 == receipt.sha256 }
        if (local != null) {
            val f = fileFor(id, local.fileId)
            if (f.isFile && f.length() == receipt.range.length) return f.inputStream()
        }
        val original = state.originalSource?.receipts?.firstOrNull { it.range == receipt.range && it.sha256 == receipt.sha256 }
            ?: throw IOException("Part not present locally")
        return openOriginal(state, original)
    }

    private fun verifiedLocalReceipts(id: String, state: ContinuityTaskState): List<ContinuityReceipt> {
        val copied = state.localParts.filter { verifyPart(id, it) }.map { it.receipt }
        val originals = state.originalSource?.receipts.orEmpty().filter { r ->
            digestMatches(r) { openOriginal(state, r) }
        }
        return (copied + originals).distinctBy { it.range }
    }

    @Synchronized
    fun verifiedLocalBytes(id: String): Long =
        verifiedLocalReceipts(id).sumOf { it.range.length }

    @Synchronized
    fun openLocalPart(id: String, receipt: ContinuityReceipt): InputStream {
        val state = requireNotNull(load(id))
        require(receipt in state.passport.manifest.receipts)
        val local = state.localParts.firstOrNull {
            it.receipt.range == receipt.range && it.receipt.sha256 == receipt.sha256
        }
        if (local != null && verifyPart(id, local)) return fileFor(id, local.fileId).inputStream()
        val original = state.originalSource?.receipts?.firstOrNull {
            it.range == receipt.range && it.sha256 == receipt.sha256
        } ?: throw IOException("Part not present locally")
        if (!digestMatches(original) { openOriginal(state, original) }) throw IOException("Original part changed")
        return openOriginal(state, original)
    }

    /** Re-open a published destination and verify every byte before recording a
     * successful save. The expected digest is the result of verified assembly,
     * and must not be supplied by a remote device as a success assertion.
     */
    @Synchronized
    fun verifySavedAssembly(id: String, assembled: ContinuityAssembler.Result,
                            openSaved: () -> InputStream): ContinuityAssemblyRecord {
        val state = requireNotNull(load(id))
        val m = state.passport.manifest
        require(state.passport.validate().allBytesClaimed)
        require(assembled.sha256.length == 64 && assembled.sha256.all { it in '0'..'9' || it in 'a'..'f' })
        require(m.expectedSha256 == null || m.expectedSha256 == assembled.sha256)
        val digest = MessageDigest.getInstance("SHA-256")
        var remaining = m.fileSize
        val buffer = ByteArray(64 * 1024)
        openSaved().use { input ->
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (n <= 0) throw IOException("Incomplete saved file")
                remaining -= n
                digest.update(buffer, 0, n)
            }
            if (input.read() != -1) throw IOException("Unexpected extra saved data")
        }
        if (digest.digest().continuityHex() != assembled.sha256) throw IOException("Saved file checksum mismatch")
        val record = ContinuityAssemblyRecord(assembled.sha256, m.fileSize, System.currentTimeMillis())
        persist(state.copy(lastAssembly = record))
        return record
    }

    /** Normal save checks the copied byte count; optional readback verification
     * is separate. The digest is the assembly digest, not a verified destination hash. */
    @Synchronized
    fun recordCopiedAssembly(id: String, assembled: ContinuityAssembler.Result, copiedBytes: Long): ContinuityAssemblyRecord {
        val state = requireNotNull(load(id))
        val m = state.passport.manifest
        require(state.passport.validate().allBytesClaimed && copiedBytes == m.fileSize)
        require(m.expectedSha256 == null || assembled.sha256 == m.expectedSha256)
        val record = ContinuityAssemblyRecord(assembled.sha256, copiedBytes, System.currentTimeMillis(), readbackVerified = false)
        persist(state.copy(lastAssembly = record))
        return record
    }

    data class PreparedAssembly(val file: File, val result: ContinuityAssembler.Result)

    /** Only private staging is reused. A saved document is still re-opened
     * and verified separately by verifySavedAssembly. A failed save retains
     * this checkpoint, so retry does not copy the source parts a second time. */
    @Synchronized
    fun prepareAssembly(id: String, checkpoint: (Long) -> Unit = {},
                        shouldStop: () -> Boolean = { false }): PreparedAssembly {
        val state = requireNotNull(load(id))
        val stage = folder(id).resolve("assembly.work")
        val copied = state.localParts.associateBy { it.receipt.range }
        val originals = state.originalSource?.receipts.orEmpty().associateBy { it.range }
        val result = ContinuityResumableAssembly.prepare(state.passport.manifest, stage, { receipt ->
            val local = copied[receipt.range]
            val original = originals[receipt.range]
            if (local != null && local.receipt.sha256 == receipt.sha256 && fileFor(id, local.fileId).let { it.isFile && it.length() == receipt.range.length }) {
                fileFor(id, local.fileId).inputStream()
            } else if (original != null && original.sha256 == receipt.sha256) {
                // The assembly primitive checks the digest as it copies.
                openOriginal(state, original)
            } else throw IOException("Assembly part is not available locally")
        }, checkpoint, shouldStop)
        return PreparedAssembly(stage, result)
    }

    /** Explicit cleanup of private staging only; never deletes any receipts
     * or original source bytes. The UI calls this after verified publication. */
    @Synchronized
    fun discardAssemblyCheckpoint(id: String) {
        requireNotNull(load(id))
        Files.deleteIfExists(folder(id).resolve("assembly.work").toPath())
    }

    @Synchronized
    fun assemblyCheckpointBytes(id: String): Long {
        val state = requireNotNull(load(id))
        // Approximate staged bytes only, not a verified progress assertion.
        return folder(id).resolve("assembly.work").length().coerceIn(0L, state.passport.manifest.fileSize)
    }

    @Synchronized
    fun assemble(id: String, destination: File): ContinuityAssembler.Result {
        val state = requireNotNull(load(id))
        return ContinuityAssembler.assemble(state.passport.manifest, destination) { receipt ->
            openLocalPart(id, receipt)
        }
    }
}
