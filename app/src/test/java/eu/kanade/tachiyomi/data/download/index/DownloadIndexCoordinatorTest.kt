package eu.kanade.tachiyomi.data.download.index

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.Duration.Companion.hours

class DownloadIndexCoordinatorTest {
    @TempDir
    lateinit var temp: File

    private val root = "content://root"
    private val media = DownloadMedia.MANGA
    private val store get() = DownloadIndexStore(temp)
    private var walks = 0
    private var denied = false
    private var gate: CompletableDeferred<Unit>? = null
    private val old = IndexedLeaf("old", LeafKind.DIRECTORY, documentId = "leaf")
    private val added = IndexDelta.AddLeaf(sourceDir = "S", titleDir = "T", leaf = IndexedLeaf("new", LeafKind.DIRECTORY))

    private fun TestScope.coordinator() = DownloadIndexCoordinator(
        { root },
        store,
        DownloadIndexScanner(
            DirectoryLister { uri, parent ->
                if (parent == null) walks++
                if (denied) throw SecurityException()
                fun dir(name: String, id: String) = DirectoryEntry(name, id, true)
                DirectoryListing(
                    when (parent) {
                        null -> listOf(dir("downloads", "m"), dir("anime-downloads", "a"))
                        "m" -> listOf(dir("S", "source"))
                        "source" -> listOf(dir("T", "title"))
                        "title" -> {
                            if (uri == root) withContext(NonCancellable) { gate?.await() }
                            listOf(dir(if (uri == root) "old" else "different", "leaf"))
                        }
                        "a" -> emptyList()
                        else -> error("Unexpected walk")
                    },
                )
            },
        ),
        backgroundScope,
        StandardTestDispatcher(testScheduler),
    )

    @Test
    fun validRestartsAndFortyEightHoursHaveZeroWalksIncludingEmptyAnime() = runTest {
        val first = coordinator()
        first.snapshot(media) shouldBe DownloadIndex()
        first.state(media).value.readiness shouldBe IndexReadiness.RESTORING
        runCurrent()
        walks shouldBe 0
        repeat(10) { first.start() }
        runCurrent()
        walks shouldBe 2
        first.state(media).value.revision shouldBe 1L
        first.state(DownloadMedia.ANIME).value.readiness shouldBe IndexReadiness.READY
        val restarted = coordinator()
        restarted.start()
        runCurrent()
        advanceTimeBy(48.hours)
        repeat(30) {
            restarted.start()
            restarted.onStorageRootChanged(root)
            restarted.snapshot(media).getTotalCount() shouldBe 1
            restarted.snapshot(DownloadMedia.ANIME).getTotalCount() shouldBe 0
        }
        runCurrent()
        restarted.state(media).value.revision shouldBe 1L
        restarted.state(DownloadMedia.ANIME).value.readiness shouldBe IndexReadiness.READY
        walks shouldBe 2
    }

    @Test
    fun manualWalkKeepsReadableStateAndReplaysNewerAddsAndTombstonesEvenAfterCompaction() = runTest {
        val service = coordinator()
        service.start()
        runCurrent()
        gate = CompletableDeferred()
        service.reindexAll()
        service.reindexAll()
        runCurrent()
        walks shouldBe 4
        service.isIndexing.value shouldBe true
        service.state(media).value.readiness shouldBe IndexReadiness.SCANNING
        service.snapshot(media).getTotalCount() shouldBe 1
        val change = async { service.changes.first() }
        runCurrent()
        service.applyDelta(media, added) shouldBe true
        change.await().titles shouldBe setOf("S" to "T")
        service.applyDelta(media, IndexDelta.RemoveLeaves(sourceDir = "S", titleDir = "T", leafNames = setOf("old"))) shouldBe true
        advanceTimeBy(6000)
        store.journal(root, media).exists() shouldBe false
        gate?.complete(Unit)
        runCurrent()
        service.snapshot(media).getTitleLeaves("S", "T").keys shouldBe setOf("new")
        service.snapshot(media).sequence shouldBe 2L
        store.load(root, media) shouldBe service.snapshot(media)
        service.isIndexing.value shouldBe false
        service.state(media).value.readiness shouldBe IndexReadiness.READY
    }

    @Test
    fun rootSwitchFencesDelayedOldScanAndStaleWriter() = runTest {
        val service = coordinator()
        gate = CompletableDeferred()
        service.start()
        runCurrent()
        service.isIndexing.value shouldBe true
        val generation = service.rootGeneration
        repeat(8) { service.onStorageRootChanged("content://other") }
        service.snapshot(media).getTotalCount() shouldBe 0
        service.rootGeneration shouldBe generation + 1
        runCurrent()
        service.applyDelta(media, added, generation) shouldBe false
        gate?.complete(Unit)
        runCurrent()
        walks shouldBe 4
        service.isIndexing.value shouldBe false
        service.snapshot(media).getTitleLeaves("S", "T").keys shouldBe setOf("different")
        store.load("content://other", media) shouldBe service.snapshot(media)
    }

    @Test
    fun returningToKnownRootRestoresBothIndexesWithoutWalkingAgain() = runTest {
        val service = coordinator()
        service.start()
        runCurrent()
        service.applyDelta(media, added) shouldBe true
        service.onStorageRootChanged("content://other")
        runCurrent()
        service.snapshot(media).getTitleLeaves("S", "T").keys shouldBe setOf("different")
        service.onStorageRootChanged(root)
        runCurrent()
        service.snapshot(media).getTitleLeaves("S", "T").keys shouldBe setOf("old", "new")
        service.rootGeneration shouldBe 2L
        walks shouldBe 4
    }

    @Test
    fun initialScanReplaysAliasBindingsAndRenames() = runTest {
        val service = coordinator()
        gate = CompletableDeferred()
        service.restore(media)
        runCurrent()
        service.applyDelta(media, IndexDelta.BindSourceAlias(sourceId = 8, sourceDir = "S"))
        service.applyDelta(media, IndexDelta.BindOwnerAlias(ownerId = 9, sourceDir = "S", titleDir = "T"))
        service.applyDelta(media, IndexDelta.RenameSource(oldSourceDir = "S", newSourceDir = "s"))
        service.applyDelta(media, IndexDelta.RenameTitle(sourceDir = "s", oldTitleDir = "T", newTitleDir = "title"))
        gate?.complete(Unit)
        runCurrent()
        val index = service.snapshot(media)
        index.sourceAliases[8L] shouldBe "s"
        index.ownerAliases[9L] shouldBe ("s" to "title")
        index.getTitleLeaves("s", "title").keys shouldBe setOf("old")
        store.load(root, media) shouldBe index
        walks shouldBe 1
    }

    @Test
    fun corruptionRequiresManualRepairWithoutAutomaticRetry() = runTest {
        store.save(root, media, DownloadIndex())
        File(store.directory(root), "snapshot_manga.pb").writeBytes(byteArrayOf(1, 2))
        val service = coordinator()
        repeat(2) {
            service.restore(media)
            runCurrent()
            service.state(media).value.readiness shouldBe IndexReadiness.FAILED
        }
        coordinator().restore(media)
        runCurrent()
        walks shouldBe 0
        service.reindex(media).join()
        walks shouldBe 1
        service.state(media).value.readiness shouldBe IndexReadiness.READY
        store.load(root, media) shouldBe service.snapshot(media)
    }

    @Test
    fun deniedScanRetainsLastGoodDiskAndMemoryAndResetsBanner() = runTest {
        val service = coordinator()
        service.restore(media)
        runCurrent()
        val previous = service.snapshot(media)
        denied = true
        service.reindex(media).join()
        service.state(media).value.readiness shouldBe IndexReadiness.FAILED
        service.isIndexing.value shouldBe false
        service.snapshot(media) shouldBe previous
        store.load(root, media) shouldBe previous
        val restarted = coordinator()
        restarted.restore(media).join()
        restarted.snapshot(media) shouldBe previous
        walks shouldBe 2
    }

    @Test
    fun failedInitializationDoesNotLoopAcrossRestarts() = runTest {
        denied = true
        repeat(3) {
            val service = coordinator()
            service.restore(media)
            runCurrent()
            service.state(media).value.readiness shouldBe IndexReadiness.FAILED
            service.isIndexing.value shouldBe false
        }
        walks shouldBe 1
    }

    @Test
    fun verifiedEvictionIsScopedDurableAndRevisionFenced() = runTest {
        val service = coordinator()
        service.restore(media)
        runCurrent()
        fun missing() = OpenLookupResult.ConfirmedMissing(service.rootGeneration, service.state(media).value.revision, "S", "T", old)
        val stale = missing()
        service.evictIfMissing(media, OpenLookupResult.Unavailable("permission")) shouldBe false
        service.evictIfMissing(media, OpenLookupResult.Found("handle")) shouldBe false
        service.evictIfMissing(media, stale.copy(rootGeneration = 10)) shouldBe false
        service.evictIfMissing(media, stale.copy(leaf = old.copy(documentId = "other"))) shouldBe false
        service.applyDelta(media, added) shouldBe true
        service.evictIfMissing(media, stale) shouldBe false
        service.evictIfMissing(media, missing()) shouldBe true
        service.evictIfMissing(media, missing()) shouldBe false
        val restarted = coordinator()
        restarted.restore(media).join()
        restarted.snapshot(media).getTitleLeaves("S", "T").keys shouldBe setOf("new")
        walks shouldBe 1
    }

    @Test
    fun concurrentWritersPublishEverySequenceAndCompact() = runTest {
        val service = coordinator()
        service.restore(media)
        runCurrent()
        List(20) { async { service.applyDelta(media, added.copy(leaf = added.leaf.copy(name = "chapter$it"))) } }.awaitAll()
        service.snapshot(media).sequence shouldBe 20L
        service.snapshot(media).getTotalCount() shouldBe 21
        store.load(root, media) shouldBe service.snapshot(media)
        advanceTimeBy(5001)
        store.journal(root, media).exists() shouldBe false
        store.load(root, media) shouldBe service.snapshot(media)
    }
}
