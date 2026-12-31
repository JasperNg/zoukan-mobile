package eu.kanade.tachiyomi.data.download.index

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DownloadIndexTest {
    @Test
    fun physicalNamesAndLogicalCounts() {
        val index = DownloadIndex()
            .apply(IndexDelta.AddLeaf(1, "S", "T", IndexedLeaf("One", LeafKind.DIRECTORY)))
            .apply(IndexDelta.AddLeaf(2, "S", "T", IndexedLeaf("One.cbz", LeafKind.ARCHIVE, 24)))
            .apply(IndexDelta.AddLeaf(3, "S", "T", IndexedLeaf("legacy.CBZ", LeafKind.ARCHIVE, 6)))
        index.getTitleLeaves("S", "T").keys shouldBe setOf("One", "One.cbz", "legacy.CBZ")
        index.findLeaf("s", "t", listOf("One"))?.kind shouldBe LeafKind.DIRECTORY
        index.findLeaf("S", "T", listOf("One.cbz", "One"))?.kind shouldBe LeafKind.ARCHIVE
        index.isLeafPresent("S", "T", listOf("missing", "Legacy")) shouldBe true
        index.getTitleCount("S", "T") shouldBe 2
        val normalize = logicalLeafNormalizer(mapOf("legacy" to "One"))
        index.getTotalCount(normalize) shouldBe 1
        index.getTitleCount("S", "T", normalize) shouldBe 1
        index.getTotalSize() shouldBe 30L
        index.getTitleSize("S", "T") shouldBe 30L
        index.getTitleLeaves("unknown", "T") shouldBe emptyMap()
    }

    @Test
    fun ambiguousCaseRequiresExactMatch() {
        val index = DownloadIndex()
            .apply(IndexDelta.AddLeaf(1, "S", "T", IndexedLeaf("A", LeafKind.DIRECTORY)))
            .apply(IndexDelta.AddLeaf(2, "S", "T", IndexedLeaf("a", LeafKind.DIRECTORY)))
        index.findLeaf("S", "T", listOf("A"))?.name shouldBe "A"
        index.findLeaf("S", "T", listOf("a"))?.name shouldBe "a"
        index.getTotalCount() shouldBe 2
    }

    @Test
    fun aliasesAreManyToOneAndFollowRenamesAndRemovals() {
        val first = DownloadIndex()
            .apply(IndexDelta.AddLeaf(1, "S", "Title", IndexedLeaf("A", LeafKind.DIRECTORY), 10, 20))
            .apply(IndexDelta.BindSourceAlias(2, 11, "S"))
            .apply(IndexDelta.BindOwnerAlias(3, 21, "S", "Title"))
        val renamed = first.apply(IndexDelta.RenameSource(4, "S", "s"))
            .apply(IndexDelta.RenameTitle(5, "s", "Title", "T", 22))
            .apply(IndexDelta.RenameLeaf(6, "s", "T", "A", IndexedLeaf("B", LeafKind.VIDEO, 100)))
        renamed.sourceAliases shouldBe mapOf(10L to "s", 11L to "s")
        renamed.ownerAliases shouldBe listOf(20L, 21L, 22L).associateWith { "s" to "T" }
        renamed.getTotalCount() shouldBe 1
        renamed.getTitleLeaves("s", "T").keys shouldBe setOf("B")
        first.getTitleLeaves("S", "Title").keys shouldBe setOf("A")
        val removed = renamed.apply(IndexDelta.RemoveTitle(7, "s", "T"))
        removed.ownerAliases.isEmpty() shouldBe true
        removed.sources.isEmpty() shouldBe true
        removed.apply(IndexDelta.RemoveSource(8, "s")).sourceAliases.isEmpty() shouldBe true
    }

    @Test
    fun exactRemovalPruningAndIdempotentReplay() {
        val first = IndexDelta.AddLeaf(1, "S", "T", IndexedLeaf("1", LeafKind.DIRECTORY))
        val index = DownloadIndex().apply(first)
            .apply(IndexDelta.AddLeaf(2, "S", "T", IndexedLeaf("1.cbz", LeafKind.ARCHIVE)))
            .apply(IndexDelta.RemoveLeaves(3, "S", "T", setOf("1", "missing")))
        index.apply(first) shouldBe index
        index.getTitleLeaves("S", "T").keys shouldBe setOf("1.cbz")
        index.apply(IndexDelta.EvictMissingLeaf(4, "S", "T", "1.cbz")).sources.isEmpty() shouldBe true
        shouldThrow<IllegalArgumentException> { index.apply(IndexDelta.RemoveSource(5, "S")) }
    }

    @Test
    fun inputsAreCopiedBeforePublication() {
        val names = mutableSetOf("A")
        val removal = IndexDelta.RemoveLeaves(sourceDir = "S", titleDir = "T", leafNames = names)
        names.clear()
        removal.leafNames shouldBe setOf("A")
        val leaves = mutableMapOf("A" to IndexedLeaf("A", LeafKind.DIRECTORY))
        val title = IndexedTitleDir("T", leaves = leaves)
        leaves.clear()
        title.leaves.keys shouldBe setOf("A")
    }

    @Test
    fun invalidPathComponentsAndTemporaryLeavesAreRejected() {
        listOf("..", "", ".", "foo/bar", "foo\\bar", "chapter_tmp", "a.tmp").forEach {
            shouldThrow<IllegalArgumentException> { IndexedLeaf(it, LeafKind.DIRECTORY) }
        }
        shouldThrow<IllegalArgumentException> { DownloadIndex().apply(IndexDelta.BindOwnerAlias(1, 1, "s", "../t")) }
    }
}
