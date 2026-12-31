package eu.kanade.tachiyomi.data.download

import eu.kanade.tachiyomi.data.download.index.DirectoryEntry
import eu.kanade.tachiyomi.data.download.index.DirectoryListing
import eu.kanade.tachiyomi.data.download.index.DownloadIndex
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DownloadManagerCleanupTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun staleZeroCountNeverDeletesNonemptyFolder() {
        DownloadIndex().getTitleCount("source", "title") shouldBe 0
        for (child in listOf("Chapter", "Chapter.cbz", "notes.txt")) {
            val folder = temp.resolve(child + "-title").also { it.mkdir() }
            val item = folder.resolve(child)
            if (child == "Chapter") item.mkdir() else item.writeText("Keep")
            val listing = DirectoryListing(folder.listFiles()!!.map { DirectoryEntry(it.name, it.path, it.isDirectory) })
            deleteEmptyParent(listing) { folder.deleteRecursively() } shouldBe false
            item.exists() shouldBe true
        }
    }

    @Test
    fun requiresCompleteListingAndSuccessfulDeletion() {
        deleteEmptyParent(null) { error("Unavailable") } shouldBe false
        deleteEmptyParent(DirectoryListing(emptyList(), false)) { error("Incomplete") } shouldBe false
        deleteEmptyParent(DirectoryListing(emptyList())) { false } shouldBe false
        deleteEmptyParent(DirectoryListing(emptyList())) { true } shouldBe true
    }
}
