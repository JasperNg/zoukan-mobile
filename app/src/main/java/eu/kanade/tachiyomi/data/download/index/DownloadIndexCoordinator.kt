package eu.kanade.tachiyomi.data.download.index

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DownloadIndexState(
    val rootUri: String,
    val rootGeneration: Long,
    val readiness: IndexReadiness = IndexReadiness.RESTORING,
    val revision: Long = 0,
    val index: DownloadIndex = DownloadIndex(),
    val failure: Exception? = null,
)

data class IndexChange(
    val media: DownloadMedia,
    val revision: Long,
    /** Null means a whole namespace was replaced. */
    val titles: Set<Pair<String, String>>?,
)

/**
 * One application-scoped instance. Call start() at launch, or restore(media) on adapter creation.
 * Reads are pure even before startup. The lifecycle monitor only guards job ownership and publication,
 * never provider calls or disk IO. Each namespace has its own writer across all root generations.
 */
class DownloadIndexCoordinator(
    rootUri: () -> String,
    private val store: DownloadIndexStore,
    private val scanner: DownloadIndexScanner,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context, rootUri: () -> String, scope: CoroutineScope) : this(
        rootUri,
        DownloadIndexStore(context),
        DownloadIndexScanner(AndroidDirectoryLister(context.contentResolver)),
        scope,
    )

    private val lifecycle = Any()
    private var root = rootUri()
    private var generation = 0L

    private inner class Namespace(val media: DownloadMedia) {
        val writer = Mutex()
        val state = MutableStateFlow(DownloadIndexState(root, generation))
        val readOnly = state.asStateFlow()
        var session = Session(this)
    }

    private inner class Session(val namespace: Namespace) {
        val uri = root
        val media = namespace.media
        var restoreJob: Job? = null
        var scanJob: Job? = null
        var compactJob: Job? = null
        var hasSnapshot = false
        var pending: MutableList<IndexDelta>? = null

        val state get() = namespace.state.value
        val current get() = namespace.session === this

        fun publish(index: DownloadIndex, readiness: IndexReadiness, failure: Exception? = null, delta: IndexDelta? = null) {
            if (!current) return
            val previous = state
            val next = previous.copy(index = index, readiness = readiness, revision = previous.revision + 1, failure = failure)
            namespace.state.value = next
            events.tryEmit(IndexChange(media, next.revision, delta?.affectedTitles(previous.index)))
        }

        fun fail(failure: Exception) = synchronized(lifecycle) {
            publish(state.index, IndexReadiness.FAILED, failure)
        }
    }

    private val namespaces = DownloadMedia.entries.associateWith { Namespace(it) }
    private val indexing = MutableStateFlow(false)
    val isIndexing = indexing.asStateFlow()
    private val events = MutableSharedFlow<IndexChange>(extraBufferCapacity = 64)
    val changes = events.asSharedFlow()

    fun state(media: DownloadMedia) = namespaces.getValue(media).readOnly

    fun snapshot(media: DownloadMedia) = namespaces.getValue(media).state.value.index

    val rootGeneration: Long get() = synchronized(lifecycle) { generation }

    fun start() {
        DownloadMedia.entries.forEach { restore(it) }
    }

    fun restore(media: DownloadMedia): Job = synchronized(lifecycle) {
        namespaces.getValue(media).session.restoreOnce()
    }

    private fun Session.restoreOnce(): Job {
        restoreJob?.let { return it }
        val job = scope.launch(io, start = CoroutineStart.LAZY) {
            namespace.writer.withLock {
                try {
                    val restored = store.load(uri, media)
                    if (restored == null) store.markInitialized(uri, media)
                    val needsCompaction = restored != null && store.journal(uri, media).exists()
                    synchronized(lifecycle) {
                        if (!current) return@withLock
                        if (restored == null) {
                            requestScan()
                        } else {
                            hasSnapshot = true
                            publish(restored, IndexReadiness.READY)
                            if (needsCompaction) scheduleCompaction()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    fail(failure)
                }
            }
        }
        restoreJob = job
        job.start()
        return job
    }

    fun onStorageRootChanged(newRootUri: String) = synchronized(lifecycle) {
        if (newRootUri == root) return@synchronized
        root = newRootUri
        generation++
        for (namespace in namespaces.values) {
            val old = namespace.session
            namespace.session = Session(namespace)
            val revision = namespace.state.value.revision + 1
            namespace.state.value = DownloadIndexState(root, generation, revision = revision)
            events.tryEmit(IndexChange(namespace.media, revision, null))
            old.restoreJob?.cancel()
            old.scanJob?.cancel()
            old.compactJob?.cancel()
        }
        indexing.value = false
        start()
    }

    fun reindex(media: DownloadMedia): Job = synchronized(lifecycle) {
        val session = namespaces.getValue(media).session
        session.restoreOnce()
        session.requestScan()
    }

    fun reindexAll() = DownloadMedia.entries.map { reindex(it) }

    private fun Session.requestScan(): Job {
        scanJob?.takeUnless { it.isCompleted }?.let { return it }
        val job = scope.launch(io, start = CoroutineStart.LAZY) {
            try {
                restoreJob?.join()
                val base = synchronized(lifecycle) {
                    if (!current) return@launch
                    pending = mutableListOf()
                    namespace.state.value = state.copy(readiness = IndexReadiness.SCANNING)
                    indexing.value = true
                    state.index
                }
                when (val result = scanner.scan(uri, media)) {
                    is ScanOutcome.Failed -> fail(result.cause)
                    is ScanOutcome.Success -> namespace.writer.withLock {
                        currentCoroutineContext().ensureActive()
                        if (!synchronized(lifecycle) { current }) return@withLock
                        var candidate = result.index.copy(
                            sequence = base.sequence,
                            sourceAliases = base.sourceAliases,
                            ownerAliases = base.ownerAliases,
                        )
                        for (delta in checkNotNull(pending)) {
                            if (delta.seq > base.sequence) candidate = candidate.apply(delta)
                        }
                        check(candidate.sequence == state.index.sequence)
                        store.save(uri, media, candidate)
                        synchronized(lifecycle) {
                            hasSnapshot = true
                            publish(candidate, IndexReadiness.READY)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail(failure)
            } finally {
                synchronized(lifecycle) {
                    pending = null
                    scanJob = null
                    if (current && state.readiness == IndexReadiness.SCANNING) {
                        publish(state.index, if (hasSnapshot) IndexReadiness.READY else IndexReadiness.FAILED)
                    }
                    indexing.value = namespaces.values.any { it.session.pending != null }
                }
            }
        }
        scanJob = job
        job.start()
        return job
    }

    /** Capture expectedGeneration before physical IO. False means the root changed before commit. */
    suspend fun applyDelta(media: DownloadMedia, delta: IndexDelta, expectedGeneration: Long = rootGeneration): Boolean {
        require(delta !is IndexDelta.EvictMissingLeaf) { "Use evictIfMissing with a verified lookup" }
        return commit(media, expectedGeneration, delta, null)
    }

    suspend fun evictIfMissing(media: DownloadMedia, result: OpenLookupResult<*>): Boolean {
        if (result !is OpenLookupResult.ConfirmedMissing) return false
        val delta = IndexDelta.EvictMissingLeaf(sourceDir = result.sourceDir, titleDir = result.titleDir, leafName = result.leaf.name)
        return commit(media, result.rootGeneration, delta, result)
    }

    private suspend fun commit(
        media: DownloadMedia,
        expectedGeneration: Long,
        delta: IndexDelta,
        missing: OpenLookupResult.ConfirmedMissing?,
    ): Boolean {
        val session = synchronized(lifecycle) {
            if (expectedGeneration != generation) return false
            namespaces.getValue(media).session.also { it.restoreOnce() }
        }
        session.restoreJob?.join()
        return withContext(io) {
            with(session) {
                namespace.writer.withLock {
                    val previous = synchronized(lifecycle) {
                        if (!current) return@withLock false
                        state
                    }
                    if (missing != null) {
                        val currentLeaf = previous.index.sources[missing.sourceDir]?.titles?.get(missing.titleDir)?.leaves?.get(missing.leaf.name)
                        if (previous.revision != missing.revision || currentLeaf != missing.leaf) return@withLock false
                    }
                    val record = delta.sequenced(previous.index.sequence + 1)
                    val updated = previous.index.apply(record)
                    try {
                        store.append(uri, media, record)
                    } catch (failure: Exception) {
                        fail(failure)
                        throw failure
                    }
                    synchronized(lifecycle) {
                        if (!current) return@withLock false
                        pending?.add(record)
                        publish(updated, state.readiness, state.failure, record)
                        if (hasSnapshot) scheduleCompaction()
                        true
                    }
                }
            }
        }
    }

    // Sample the dirty sequence until quiet, with a hard bound under sustained writes.
    // The writer mutex covers replacement and retirement, so no append can be retired early.
    private fun Session.scheduleCompaction() {
        if (compactJob != null) return
        compactJob = scope.launch(io) {
            var elapsed = 0
            while (elapsed < 5000) {
                val sequence = state.index.sequence
                val wait = minOf(750, 5000 - elapsed)
                delay(wait.toLong())
                elapsed += wait
                if (sequence == state.index.sequence) break
            }
            namespace.writer.withLock {
                if (!synchronized(lifecycle) { current }) return@withLock
                try {
                    if (store.journal(uri, media).exists()) store.save(uri, media, state.index)
                } catch (failure: Exception) {
                    fail(failure)
                } finally {
                    synchronized(lifecycle) { compactJob = null }
                }
            }
        }
    }
}

private fun IndexDelta.affectedTitles(before: DownloadIndex): Set<Pair<String, String>> {
    fun titles(source: String) = before.sources[source]?.titles?.keys.orEmpty().map { source to it }
    return when (this) {
        is IndexDelta.AddLeaf -> setOf(sourceDir to titleDir)
        is IndexDelta.RemoveLeaves -> setOf(sourceDir to titleDir)
        is IndexDelta.RemoveTitle -> setOf(sourceDir to titleDir)
        is IndexDelta.RemoveSource -> titles(sourceDir).toSet()
        is IndexDelta.RenameSource -> titles(oldSourceDir).flatMap { listOf(it, newSourceDir to it.second) }.toSet()
        is IndexDelta.RenameTitle -> setOf(sourceDir to oldTitleDir, sourceDir to newTitleDir)
        is IndexDelta.RenameLeaf -> setOf(sourceDir to titleDir)
        is IndexDelta.BindSourceAlias -> (titles(sourceDir) + before.sourceAliases[sourceId]?.let { titles(it) }.orEmpty()).toSet()
        is IndexDelta.BindOwnerAlias -> setOfNotNull(before.ownerAliases[ownerId], sourceDir to titleDir)
        is IndexDelta.EvictMissingLeaf -> setOf(sourceDir to titleDir)
    }
}
