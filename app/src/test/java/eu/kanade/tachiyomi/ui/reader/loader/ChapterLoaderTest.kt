package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.data.download.index.DirectoryEntry
import eu.kanade.tachiyomi.data.download.index.DirectoryLister
import eu.kanade.tachiyomi.data.download.index.DirectoryListing
import eu.kanade.tachiyomi.data.download.index.DownloadIndex
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexScanner
import eu.kanade.tachiyomi.data.download.index.DownloadIndexStore
import eu.kanade.tachiyomi.data.download.index.DownloadMedia.MANGA
import eu.kanade.tachiyomi.data.download.index.IndexDelta
import eu.kanade.tachiyomi.data.download.index.IndexedLeaf
import eu.kanade.tachiyomi.data.download.index.LeafKind
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.data.download.lookupChapter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class ChapterLoaderTest {
    @TempDir
    lateinit var temp: File

    private val names = listOf("One", "One.cbz", "Legacy", "Legacy.cbz")
    private val root = "content://root"

    private suspend fun TestScope.coordinator(): DownloadIndexCoordinator {
        val store = DownloadIndexStore(temp)
        val index = DownloadIndex()
            .apply(IndexDelta.AddLeaf(1, "S", "T", IndexedLeaf("One.cbz", LeafKind.ARCHIVE)))
            .apply(IndexDelta.AddLeaf(2, "S", "T", IndexedLeaf("Two", LeafKind.DIRECTORY)))
        store.save(root, MANGA, index)
        return DownloadIndexCoordinator(
            { root },
            store,
            DownloadIndexScanner(DirectoryLister { _, _ -> error("Unexpected rescan") }),
            backgroundScope,
            StandardTestDispatcher(testScheduler),
        ).also { it.restore(MANGA).join() }
    }

    @Test
    fun confirmedMissingEvictsOnlyRequestedLeafAndAllowsFallback() = runTest {
        val service = coordinator()
        val result = lookupChapter(service.state(MANGA).value, "S", "T", names, DirectoryListing(emptyList()))
        resolveDownload(result, service, false) { error("Online") } shouldBe null
        service.snapshot(MANGA).getTitleLeaves("S", "T").keys shouldBe setOf("Two")
        DownloadIndexStore(temp).load(root, MANGA)?.getTotalCount() shouldBe 1
    }

    @Test
    fun unavailablePermissionOrIncompleteListingNeverEvicts() = runTest {
        val service = coordinator()
        val before = service.state(MANGA).value
        for (result in listOf(
            OpenLookupResult.Unavailable("Permission denied"),
            lookupChapter(before, "S", "T", names, null),
            lookupChapter(before, "S", "T", names, DirectoryListing(emptyList(), false)),
        )) {
            resolveDownload(result, service, false) { error("Online") } shouldBe null
            shouldThrow<IOException> { resolveDownload(result, service, true) { "Offline" } }
        }
        service.state(MANGA).value shouldBe before
    }

    @Test
    fun strictOfflineEvictsConfirmedMissingWithoutHttpFallback() = runTest {
        val service = coordinator()
        val result = lookupChapter(service.state(MANGA).value, "S", "T", names, DirectoryListing(emptyList()))
        shouldThrow<IOException> { resolveDownload(result, service, true) { "Offline" } }
        service.snapshot(MANGA).getTotalCount() shouldBe 1
    }

    @Test
    fun legacyAlternativeAndUnreadableArchiveRemainPresent() = runTest {
        val service = coordinator()
        val before = service.state(MANGA).value
        for (entry in listOf(DirectoryEntry("Legacy", "dir", true), DirectoryEntry("One.cbz", "zip", false, 0))) {
            val result = lookupChapter(before, "S", "T", names, DirectoryListing(listOf(entry)))
            resolveDownload(result, service, true) { error("Present") } shouldBe entry
        }
        service.state(MANGA).value shouldBe before
    }
}
