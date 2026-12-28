package tachiyomi.source.local.entries.anime

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.io.anime.AnimeFormat
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem

class LocalAnimeSourceTest {
    private val context = mockk<Context>()
    private val storage = mockk<StorageManager>()
    private val files = LocalAnimeSourceFileSystem(storage)
    private val source = LocalAnimeSource(context, files)

    @Test
    fun `Supported formats are case insensitive and directories are never episodes`() {
        for (extension in listOf("mp4", "MKV", "WebM", "avi", "mov", "m3u8", "torrent")) {
            assertTrue(AnimeFormat.isSupported(file("Episode.$extension")))
        }
        assertFalse(AnimeFormat.isSupported(directory("Season.mp4")))
        assertFalse(AnimeFormat.isSupported(file("Chapter.cbz")))
        assertFalse(AnimeFormat.canExtractFrame(file("playlist.m3u8")))
    }

    @Test
    fun `Nested seasons resolve one child at a time and cannot escape the anime root`() = runBlocking {
        val video = file("Episode 1.mkv")
        val season = directory("Season 2", video)
        install(directory("Series", directory("Season 10"), season, directory(".hidden")))
        val manager = LocalAnimeFetchTypeManager(context, files)

        assertEquals(FetchType.Seasons, manager.find("Series"))
        assertEquals(FetchType.Episodes, manager.find("Series/Season 2"))
        assertSame(season, files.getAnimeDirectory("Series/Season 2"))
        assertSame(video, files.getEpisodeFile("Series/Season 2/Episode 1.mkv"))
        assertNull(files.getAnimeDirectory("Series/../local"))
        assertNull(files.getAnimeDirectory("/Series"))
        assertNull(files.getEpisodeFile("Series/Season 2"))

        val seasons = source.getSeasonList(SAnime("Series", "Series"))
        assertEquals(listOf("Series/Season 2", "Series/Season 10"), seasons.map { it.url })
        assertEquals("Season 2", seasons.first().title)
    }

    @Test
    fun `Season detection respects the hidden folder preference`() = runBlocking {
        install(directory("Series", directory("Season 1", directory(".Specials"), file(".hidden.mp4"))))
        val series = SAnime("Series", "Series")
        assertEquals(FetchType.Episodes, source.getSeasonList(series).single().fetch_type)

        val withHidden = LocalAnimeSource(context, files, allowHiddenFiles = { true })
        val season = withHidden.getSeasonList(series).single()
        assertEquals(FetchType.Seasons, season.fetch_type)
        assertEquals(".Specials", withHidden.getSeasonList(season).single().title)
    }

    @Test
    fun `Episode markers win over tags release years and resolutions`() {
        assertEquals(3f, LocalAnimeFetchUtils.episodeNumber("Series", "[Group] Series - S02E03v2 [1080p]"))
        assertEquals(4.5f, LocalAnimeFetchUtils.episodeNumber("Series", "Series Season 1 Ep. 4.5"))
        assertEquals(27f, LocalAnimeFetchUtils.episodeNumber("Show 42", "Show 42 - 027 (BD 1080p)"))
        assertEquals(86f, LocalAnimeFetchUtils.episodeNumber("86", "[Group] 86 - 086 [1080p]"))
        assertEquals(-1f, LocalAnimeFetchUtils.episodeNumber("Series", "Series - Trailer [1080p]"))
    }

    @Test
    fun `Sidecars change display metadata without changing the playable season path`() = runBlocking {
        val details = file("details.json", """{"title":"Series","genre":["Drama","Comedy"],"unknown":true}""")
        val episodes = file(
            "episodes.json",
            """[
                {"episode_number":1,"name":"Pilot","date_upload":"2025-01-01T00:00:00Z","fillermark":true,
                 "scanlator":"Team","summary":"Summary","preview_url":"cover://pilot"},
                {"episode_number":2,"name":"Two","date_upload":"invalid"}
            ]""",
        )
        val season = directory(
            "Season 1",
            details,
            episodes,
            file("Series S01E01.MKV"),
            file("Series S01E02.mp4"),
            file("Series S01E02-thumbnail.jpg"),
            file(".hidden.webm"),
            file("cover.jpg"),
            file("background.png"),
            file("notes.txt"),
        )
        install(directory("Series", season))
        // ImageUtil reads the system display size on first use, even when just checking file extensions.
        mockkStatic(Resources::class)
        val anime = try {
            val resources = mockk<Resources>()
            every { Resources.getSystem() } returns resources
            every { resources.displayMetrics } returns mockk()
            source.getAnimeDetails(SAnime("Series/Season 1", "Season 1"))
        } finally {
            unmockkStatic(Resources::class)
        }
        val result = source.getEpisodeList(anime)

        assertEquals("Series", anime.title)
        assertEquals("Drama, Comedy", anime.genre)
        assertEquals("content://local/cover.jpg", anime.thumbnail_url)
        assertEquals("content://local/background.png", anime.background_url)
        assertEquals(listOf(2f, 1f), result.map { it.episode_number })
        assertEquals("content://local/Series S01E02-thumbnail.jpg", result.first().preview_url)
        assertEquals(MODIFIED, result.first().date_upload)
        val pilot = result.last()
        assertEquals("Pilot", pilot.name)
        assertEquals("Series/Season 1/Series S01E01.MKV", pilot.url)
        assertEquals(1735689600000L, pilot.date_upload)
        assertTrue(pilot.fillermark)
        assertEquals("Team", pilot.scanlator)
        assertEquals("Summary", pilot.summary)
        assertEquals("cover://pilot", pilot.preview_url)
        val hoster = source.getHosterList(pilot).single()
        assertEquals("content://local/Series S01E01.MKV", source.getVideoList(hoster).single().videoUrl)
    }

    private fun install(vararg entries: UniFile) {
        val root = directory("localanime", *entries)
        every { storage.getLocalSourceDirectory()?.parentFile?.createDirectory("localanime") } returns root
    }

    private fun directory(label: String, vararg children: UniFile): UniFile = mockk {
        every { name } returns label
        every { isFile } returns false
        every { isDirectory } returns true
        every { listFiles() } returns arrayOf(*children)
        every { findFile(any()) } answers {
            val childName = firstArg<String>()
            children.firstOrNull { it.name == childName }
        }
    }

    private fun file(label: String, content: String = ""): UniFile {
        val location = mockk<Uri>()
        every { location.toString() } returns "content://local/$label"
        return mockk {
            every { name } returns label
            every { isFile } returns true
            every { isDirectory } returns false
            every { lastModified() } returns MODIFIED
            every { uri } returns location
            every { openInputStream() } answers { content.byteInputStream() }
        }
    }

    companion object {
        private const val MODIFIED = 1700000000000L
    }
}
