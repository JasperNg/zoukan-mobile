package eu.kanade.tachiyomi.e2e.features

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import tachiyomi.anime.domain.chapter.repository.ChapterRepository as EpisodeRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository as AnimeRepository

internal abstract class LocalMediaE2ETest : FeatureE2ETest() {
    protected data class Book(val manga: Manga, val chapters: List<Chapter>)

    protected data class Series(val parent: Anime, val season: Anime, val episodes: List<Episode>, val clip: Uri)

    // ActivityScenario.launch adds CLEAR_TASK, destroying the main screen needed for the history checks.
    protected inline fun <reified T : ComponentActivity> withMediaActivity(intent: Intent, block: (T) -> Unit) {
        val main = compose.activity
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as T
        try {
            block(activity)
        } finally {
            compose.runOnUiThread { activity.finish() }
            await("${T::class.simpleName} destruction and return to MainActivity") {
                compose.runOnUiThread {
                    activity.lifecycle.currentState == Lifecycle.State.DESTROYED &&
                        main.lifecycle.currentState == Lifecycle.State.RESUMED
                }
            }
        }
    }

    protected suspend fun seedBook(title: String = "Book $unique", favorite: Boolean = true): Book {
        val directory = checkNotNull(Injekt.get<StorageManager>().getLocalSourceDirectory()?.createDirectory(title))
        for (chapter in 1..2) {
            val file = checkNotNull(directory.createFile("Chapter $chapter.cbz"))
            ZipOutputStream(file.openOutputStream()).use { archive ->
                for (index in 1..3) {
                    archive.putNextEntry(ZipEntry("00$index.png"))
                    // Distinct widths let the reader test distinguish the selected image from a preloaded page.
                    val page = Bitmap.createBitmap(300 + 20 * index, 520, Bitmap.Config.ARGB_8888)
                    try {
                        page.eraseColor(Color.rgb(60 * index, 70, 80 * chapter))
                        check(page.compress(Bitmap.CompressFormat.PNG, 100, archive))
                    } finally {
                        page.recycle()
                    }
                    archive.closeEntry()
                }
            }
        }

        val sources = Injekt.get<SourceManager>()
        withTimeout(15_000) { sources.isInitialized.first { it } }
        val local = sources.getOrStub(LocalSource.ID) as LocalSource
        val entry = local.getSearchManga(1, title, FilterList()).mangas.single { it.url == title }
        val update = local.getMangaUpdate(entry, emptyList(), fetchDetails = false, fetchChapters = true)
        val now = System.currentTimeMillis()
        val books = Injekt.get<MangaRepository>()
        val row = Manga.create().copy(
            source = local.id,
            url = entry.url,
            ogTitle = entry.title,
            ogThumbnailUrl = entry.thumbnail_url,
            favorite = favorite,
            initialized = true,
            dateAdded = if (favorite) now - 60_000 else 0,
        )
        val manga = books.insertNetworkManga(listOf(row)).single()
        onCleanup { books.deleteManga(manga.id) } // Foreign keys also remove the chapters, tracks and history.
        val chapters = Injekt.get<ChapterRepository>().addAll(
            update.chapters.mapIndexed { order, item ->
                Chapter.create().copy(
                    mangaId = manga.id,
                    url = item.url,
                    name = item.name,
                    chapterNumber = item.chapter_number.toDouble(),
                    sourceOrder = order.toLong(),
                    dateUpload = item.date_upload,
                    dateFetch = now - order,
                )
            },
        ).sortedBy { it.chapterNumber }
        assertEquals(listOf(1.0, 2.0), chapters.map { it.chapterNumber })
        return Book(manga, chapters)
    }

    protected suspend fun seedSeries(): Series {
        val title = "Series $unique"
        val directory = checkNotNull(Injekt.get<AnimeStorageManager>().getLocalSourceDirectory()?.createDirectory(title))
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (season in 1..2) {
            val folder = checkNotNull(directory.createDirectory("Season $season $unique"))
            for (number in 1..2) {
                val video = checkNotNull(folder.createFile("Episode $number.mp4"))
                assets.open("e2e/bars.mp4").use { input ->
                    video.openOutputStream().use { output -> input.copyTo(output) }
                }
            }
        }

        val local = Injekt.get<LocalAnimeSource>()
        val shows = Injekt.get<AnimeRepository>()
        val now = System.currentTimeMillis()
        suspend fun insert(item: SAnime, parentId: Long? = null, number: Int = 0): Anime {
            val show = Anime.create().copy(
                source = local.id,
                url = item.url,
                ogTitle = item.title,
                initialized = true,
                favorite = true,
                dateAdded = now - 60_000,
                fetchType = item.fetch_type,
                parentId = parentId,
                seasonNumber = number.toDouble(),
                seasonSourceOrder = number.toLong(),
            )
            val stored = shows.insertNetworkManga(listOf(show)).single()
            onCleanup { shows.deleteManga(stored.id) }
            return stored
        }

        val root = local.getPopularAnime(1).animes.single { it.url == title }
        val parent = insert(root)
        assertEquals(FetchType.Seasons, parent.fetchType)
        val seasons = local.getSeasonList(root).mapIndexed { index, item ->
            val show = insert(item, parent.id, index + 1)
            assertEquals(FetchType.Episodes, show.fetchType)
            val files = local.getEpisodeList(item).sortedBy { it.episode_number }
            val episodes = Injekt.get<EpisodeRepository>().addAll(
                files.mapIndexed { order, episode ->
                    Episode.create().copy(
                        mangaId = show.id,
                        name = episode.name,
                        url = episode.url,
                        chapterNumber = episode.episode_number.toDouble(),
                        sourceOrder = files.lastIndex.toLong() - order,
                        dateUpload = episode.date_upload,
                        dateFetch = now - order,
                    )
                },
            )
            assertEquals(listOf(1.0, 2.0), episodes.map { it.episodeNumber })
            val file = local.getVideoList(files.first()).single().videoUrl.toUri().toFile()
            val clip = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            Series(parent, show, episodes, clip)
        }
        assertEquals(2, seasons.size)
        assertEquals(seasons.map { it.season.id }.toSet(), shows.getAnimeSeasonsById(parent.id).map { it.id }.toSet())
        return seasons.first()
    }
}
