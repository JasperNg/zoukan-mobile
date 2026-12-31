package eu.kanade.tachiyomi.data.download.index

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.RandomAccessFile

class DownloadIndexStoreTest {
    @TempDir
    lateinit var temp: File

    private val store get() = DownloadIndexStore(temp)
    private val media = DownloadMedia.MANGA
    private val root = "content://tree/opaque%3Aroot"
    private val add = IndexDelta.AddLeaf(1, "source", "title", IndexedLeaf("chapter.cbz", LeafKind.ARCHIVE, 4, "id"), 1, 2)

    @Test
    fun neverInitializedIsDifferentFromEmptyOrMissing() {
        store.load(root, media) shouldBe null
        store.markInitialized(root, media)
        shouldThrow<IllegalStateException> { store.load(root, media) }
        store.save(root, media, DownloadIndex())
        store.load(root, media) shouldBe DownloadIndex()
        store.load(root, DownloadMedia.ANIME) shouldBe null
    }

    @Test
    fun snapshotAndJournalRoundTripBothMediaAndSeparateRoots() {
        val index = DownloadIndex().apply(add).apply(IndexDelta.BindSourceAlias(2, 10, "source"))
        store.save(root, media, index)
        store.save(root, DownloadMedia.ANIME, DownloadIndex())
        store.save("$root/", media, DownloadIndex())
        store.append(root, media, IndexDelta.RenameTitle(3, "source", "title", "new", 3))
        val result = requireNotNull(store.load(root, media))
        result.sourceAliases shouldBe index.sourceAliases
        result.ownerAliases shouldBe mapOf(2L to ("source" to "new"), 3L to ("source" to "new"))
        result.findLeaf("source", "new", listOf("chapter")) shouldBe add.leaf.copy(documentId = null)
        store.load(root, DownloadMedia.ANIME) shouldBe DownloadIndex()
        store.load("$root/", media) shouldBe DownloadIndex()
        store.save(root, media, result)
        store.journal(root, media).exists() shouldBe false
        store.load(root, media) shouldBe result
    }

    @Test
    fun replayOfEveryDeltaTypeIsIdempotent() {
        val records = listOf(
            add,
            IndexDelta.BindOwnerAlias(2, 9, "source", "title"),
            IndexDelta.BindSourceAlias(3, 8, "source"),
            IndexDelta.RenameSource(4, "source", "s"),
            IndexDelta.RenameTitle(5, "s", "title", "t"),
            IndexDelta.RenameLeaf(6, "s", "t", add.leaf.name, IndexedLeaf("A", LeafKind.DIRECTORY)),
            IndexDelta.RemoveLeaves(7, "s", "t", setOf("B")),
            IndexDelta.EvictMissingLeaf(8, "s", "t", "A"),
            IndexDelta.RemoveTitle(9, "s", "t"),
            IndexDelta.RemoveSource(10, "s"),
        )
        store.save(root, media, DownloadIndex().apply(add))
        records.forEach { store.append(root, media, it) }
        store.load(root, media) shouldBe DownloadIndex(sequence = 10)
    }

    @Test
    fun truncatedTailIsDiscardedBeforeAppendingAgain() {
        store.save(root, media, DownloadIndex())
        store.append(root, media, add)
        val file = store.journal(root, media)
        val intact = file.length()
        val second = IndexDelta.RemoveSource(2, "source")
        for (partial in listOf(2, 8, 10)) {
            store.append(root, media, second)
            RandomAccessFile(file, "rw").use { it.setLength(intact + partial) }
            store.load(root, media) shouldBe DownloadIndex().apply(add)
            file.length() shouldBe intact
        }
        store.append(root, media, second)
        store.load(root, media) shouldBe DownloadIndex(sequence = 2)
    }

    @Test
    fun badChecksumAndWrongRootAreRejected() {
        store.save(root, media, DownloadIndex().apply(add))
        val snapshot = File(store.directory(root), "snapshot_manga.pb")
        store.markInitialized("other", media)
        snapshot.copyTo(File(store.directory("other"), snapshot.name))
        shouldThrow<IllegalStateException> { store.load("other", media) }
        val bytes = snapshot.readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
        snapshot.writeBytes(bytes)
        shouldThrow<IllegalStateException> { store.load(root, media) }
    }

    @Test
    fun completeButDamagedFrameFailsInsteadOfPublishingStaleData() {
        store.save(root, media, DownloadIndex())
        store.append(root, media, add)
        val file = store.journal(root, media)
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        shouldThrow<IllegalStateException> { store.load(root, media) }
    }

    @Test
    fun interruptedReplacementRetainsPreviousSnapshotAndJournal() {
        store.save(root, media, DownloadIndex())
        store.append(root, media, add)
        File(store.directory(root), "snapshot_manga.pb.new").mkdir() shouldBe true
        shouldThrow<java.io.IOException> { store.save(root, media, DownloadIndex(sequence = 2)) }
        store.load(root, media) shouldBe DownloadIndex().apply(add)
    }
}
