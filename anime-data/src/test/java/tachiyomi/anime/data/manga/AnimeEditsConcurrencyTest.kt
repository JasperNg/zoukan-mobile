package tachiyomi.anime.data.manga

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AnimeEditsConcurrencyTest {
    @Test
    fun `unavailable storage does not crash a cold favorite lookup`() {
        val context = mockk<Context>()
        every { context.getExternalFilesDir(null) } throws SecurityException("Unavailable")
        val repo = CustomMangaRepositoryImpl(context)
        repo.get(1) shouldBe null
        repo.get(2) shouldBe null
        verify(exactly = 1) { context.getExternalFilesDir(null) }
    }

    @Test
    fun `warmup returns during a blocked read and concurrent reads and writes preserve edits`(
        @TempDir directory: File,
    ) = runTest {
        directory.resolve("anime-edits.json").writeText("""{"animes":[{"id":1,"title":"Existing"}]}""")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val context = mockk<Context>()
        every { context.getExternalFilesDir(null) } answers {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            directory
        }
        val repo = CustomMangaRepositoryImpl(context)
        verify(exactly = 0) { context.getExternalFilesDir(null) }
        repo.warmUp()
        started.await(5, TimeUnit.SECONDS) shouldBe true
        coroutineScope {
            for (id in 2L..17L) {
                launch(Dispatchers.IO) {
                    repo.warmUp()
                    repo.get(1)?.title shouldBe "Existing"
                    val edit = CustomMangaInfo(id, "Edit $id")
                    repo.set(edit)
                    repo.get(id) shouldBe edit
                }
            }
            release.countDown()
        }
        verify(exactly = 1) { context.getExternalFilesDir(null) }
        val reopened = CustomMangaRepositoryImpl(context)
        reopened.get(1)?.title shouldBe "Existing"
        for (id in 2L..17L) {
            reopened.get(id)?.title shouldBe "Edit $id"
        }
    }
}
