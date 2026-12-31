package eu.kanade.tachiyomi.data.download.index

import android.content.ContentResolver
import android.provider.DocumentsContract.Document
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.Called
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DownloadIndexScannerTest {
    private val root = "content://provider/tree/key"
    private val calls = mutableListOf<String?>()
    private val tree = mutableMapOf<String?, List<DirectoryEntry>>(
        null to listOf(dir("downloads", "m"), dir("anime-downloads", "a")),
        "m" to listOf(dir("unknown", "42"), file(".nomedia")),
        "a" to listOf(dir("unknown", "42")),
        "42" to listOf(dir("Title", "opaque")),
        "opaque" to listOf(dir("Chapter", "17"), file("Chapter.CBZ", 50), dir("bad_tmp"), dir("bad.tmp"), file("note")),
        "17" to listOf(file("empty.mp4", 0), file("video.MKV", 101), file("extra.mp4", 5)),
    )
    private val lister = DirectoryLister { _, id ->
        calls.add(id)
        DirectoryListing(tree.getValue(id))
    }

    private fun dir(name: String, id: String = name) = DirectoryEntry(name, id, true)
    private fun file(name: String, size: Long = 1) = DirectoryEntry(name, name, false, size)

    @Test
    fun mangaUsesOneProjectedListingPerDirectoryAndNeverVisitsPages() = runTest {
        AndroidDirectoryLister.PROJECTION.toList() shouldBe listOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
        )
        val result = DownloadIndexScanner(lister).scan(root, DownloadMedia.MANGA).shouldBeInstanceOf<ScanOutcome.Success>()
        calls shouldBe listOf(null, "m", "42", "opaque")
        result.index.getTitleLeaves("unknown", "Title").keys shouldBe setOf("Chapter", "Chapter.CBZ")
        result.index.getTotalCount() shouldBe 1
        result.index.getTotalSize() shouldBe 50L
        result.index.findLeaf("unknown", "Title", listOf("Chapter"))?.documentId shouldBe "17"
    }

    @Test
    fun animeUsesOneAdditionalQueryPerNonTemporaryEpisode() = runTest {
        tree["opaque"] = tree.getValue("opaque") + dir("empty") + dir("invalid")
        tree["empty"] = listOf(file("zero.avi", 0))
        tree["invalid"] = listOf(file("part.mp4.tmp"), dir("video.mp4"), file("image.jpg"))
        val result = DownloadIndexScanner(lister).scan(root, DownloadMedia.ANIME).shouldBeInstanceOf<ScanOutcome.Success>()
        calls shouldBe listOf(null, "a", "42", "opaque", "17", "empty", "invalid")
        result.index.getTitleLeaves("unknown", "Title").values.toList() shouldBe listOf(IndexedLeaf("Chapter", LeafKind.VIDEO, 101, "17"))
    }

    @Test
    fun missingMetadataRequiresTargetedValidation() = runTest {
        tree["17"] = listOf(file("unrelated.txt", -1), file("video.mp4", -1))
        val validated = mutableListOf<String>()
        val backend = object : DirectoryLister by lister {
            override suspend fun videoSize(rootUri: String, file: DirectoryEntry): Long? {
                validated += file.name
                return null
            }
        }
        val result = DownloadIndexScanner(backend).scan(root, DownloadMedia.ANIME).shouldBeInstanceOf<ScanOutcome.Success>()
        result.index.getTotalCount() shouldBe 1
        result.index.getTotalSize() shouldBe 0L
        validated shouldBe listOf("video.mp4")
        DownloadIndexScanner(lister).scan(root, DownloadMedia.ANIME).shouldBeInstanceOf<ScanOutcome.Failed>()
    }

    @Test
    fun incompleteOrUnavailableListingsFailTheEntireScan() = runTest {
        val bad = listOf<DirectoryLister>(
            DirectoryLister { _, _ -> null },
            DirectoryLister { _, _ -> DirectoryListing(emptyList(), complete = false) },
            DirectoryLister { _, _ -> throw SecurityException() },
            DirectoryLister { _, _ -> throw IllegalStateException() },
            DirectoryLister { _, _ -> DirectoryListing(listOf(dir("duplicate"), dir("duplicate"))) },
        )
        for (backend in bad) {
            val scanner = DownloadIndexScanner(
                DirectoryLister { uri, id ->
                    if (id == "opaque") backend.list(uri, id) else lister.list(uri, id)
                },
            )
            scanner.scan(root, DownloadMedia.MANGA).shouldBeInstanceOf<ScanOutcome.Failed>()
        }
        tree[null] = listOf(file("downloads"))
        DownloadIndexScanner(lister).scan(root, DownloadMedia.MANGA).shouldBeInstanceOf<ScanOutcome.Failed>()
    }

    @Test
    fun freshAccessibleRootWithoutMediaFolderSucceedsAsEmpty() = runTest {
        tree[null] = emptyList()
        DownloadIndexScanner(lister).scan(root, DownloadMedia.MANGA)
            .shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalCount() shouldBe 0
        DownloadIndexScanner(lister).scan(root, DownloadMedia.ANIME)
            .shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalCount() shouldBe 0
    }

    @Test
    fun tenThousandLeavesRequireOnlyDirectoryListings() = runTest {
        var queries = 0
        val scanner = DownloadIndexScanner(
            DirectoryLister { _, id ->
                queries++
                DirectoryListing(
                    when (id) {
                        null -> listOf(dir("downloads", "root"), dir("anime-downloads", "root"))
                        "root" -> List(10) { dir("S$it", "source-$it") }
                        else -> when {
                            id.startsWith("source-") -> List(50) { dir("T$it", "title-$id-$it") }
                            id.startsWith("title-") -> List(20) { dir("E$it", "episode-$id-$it") }
                            id.startsWith("episode-") -> listOf(file("movie.mp4", 8))
                            else -> error("Unexpected query")
                        }
                    },
                )
            },
        )
        scanner.scan(root, DownloadMedia.MANGA).shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalCount() shouldBe 10000
        queries shouldBe 1 + 511 // Includes configured base lookup.
        queries = 0
        scanner.scan(root, DownloadMedia.ANIME).shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalCount() shouldBe 10000
        queries shouldBe 1 + 10511
    }

    @Test
    fun boundedAcrossConcurrentWalks() = runTest {
        var peak = 0
        var active = 0
        val scanner = DownloadIndexScanner(
            DirectoryLister { uri, id ->
                active++
                peak = maxOf(active, peak)
                delay(10)
                active--
                lister.list(uri, id)
            },
        )
        List(8) { async { scanner.scan(root, DownloadMedia.entries[it % 2]) } }.awaitAll().forEach {
            it.shouldBeInstanceOf<ScanOutcome.Success>()
        }
        peak shouldBe 2
    }

    @Test
    fun cancellationPropagates() = runTest {
        val scanner = DownloadIndexScanner(DirectoryLister { _, _ -> throw CancellationException() })
        val walk = async { scanner.scan(root, DownloadMedia.MANGA) }
        walk.join()
        walk.isCancelled shouldBe true
    }

    @Test
    fun fileTreesUseNoResolverCalls(@TempDir temp: File) = runTest {
        val manga = File(temp, "downloads/S/T")
        File(manga, "Chapter").mkdirs()
        File(manga, "Other.cbz").writeText("archive")
        val anime = File(temp, "anime-downloads/S/T/Episode")
        anime.mkdirs()
        File(anime, "movie.mp4").writeText("video")
        val resolver = mockk<ContentResolver>()
        val scanner = DownloadIndexScanner(AndroidDirectoryLister(resolver))
        val uri = temp.toURI().toString()
        scanner.scan(uri, DownloadMedia.MANGA).shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalCount() shouldBe 2
        scanner.scan(uri, DownloadMedia.ANIME).shouldBeInstanceOf<ScanOutcome.Success>().index.getTotalSize() shouldBe 5L
        verify { resolver wasNot Called }
    }
}
