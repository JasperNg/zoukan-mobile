package tachiyomi.anime.data.manga

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import java.io.File

class CustomMangaRepositoryTest {
    @Test
    fun `clearing the last anime edit persists without touching manga edits`(@TempDir directory: File) {
        val context = mockk<Context> { every { getExternalFilesDir(null) } returns directory }
        val mangaEdits = directory.resolve("edits.json")
        val original = """{"mangas":[{"id":1,"title":"Manga title"}]}"""
        mangaEdits.writeText(original)

        val edit = CustomMangaInfo(1, "Anime title")
        CustomMangaRepositoryImpl(context).set(edit)
        val reopened = CustomMangaRepositoryImpl(context)
        reopened.get(1) shouldBe edit
        reopened.set(edit.copy(title = null))
        CustomMangaRepositoryImpl(context).get(1) shouldBe null
        mangaEdits.readText() shouldBe original
    }
}
