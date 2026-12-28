package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import java.io.IOException

class AnimePlayerDownloadsTest {
    private val anime = Anime.create().copy(
        id = 7,
        source = 42,
        ogTitle = "Show",
        chapterFlags = Anime.EPISODE_SORTING_NUMBER,
    )
    private val episode = Episode.create().copy(
        id = 31,
        mangaId = anime.id,
        chapterNumber = 2.0,
        read = true,
        name = "Two",
        scanlator = "Group",
    )
    private val downloads = mockk<AnimeDownloadManager>(relaxUnitFun = true)
    private val episodes = mockk<GetEpisodesByAnimeId>()

    private fun bridge(slots: Int) = AnimePlayerDownloads(
        lazyOf(downloads),
        lazyOf(episodes),
        AnimeDownloadPreferences(
            InMemoryPreferenceStore(sequenceOf(InMemoryPreference("anime_remove_after_read_slots", slots, -1))),
        ),
    )

    @Test
    fun `player uses the indexed download and tolerates a stale entry`() = runTest {
        val bridge = bridge(-1)
        val source = mockk<AnimeSource>()
        val video = Video(videoUrl = "content://video/2", videoTitle = "Two", initialized = true)
        every { downloads.isEpisodeDownloaded("Two", "Group", "Show", 42) } returns true
        every { downloads.buildVideo(source, anime, episode) } returns video andThenThrows IOException("missing")

        bridge.isEpisodeDownloaded(anime, episode) shouldBe true
        bridge.buildLocalVideo(source, anime, episode) shouldBeSameInstanceAs video
        bridge.buildLocalVideo(source, anime, episode) shouldBe null
    }

    @Test
    fun `automatic cleanup skips local sources, disabled cleanup, unseen and unrelated episodes`() = runTest {
        bridge(-1).deleteEpisodeIfNeeded(anime, episode)
        val bridge = bridge(0)
        bridge.deleteEpisodeIfNeeded(anime.copy(source = LocalAnimeSource.ID), episode)
        bridge.deleteEpisodeIfNeeded(anime, episode.copy(read = false))
        bridge.deleteEpisodeIfNeeded(anime, episode.copy(mangaId = 17))
        coVerify(exactly = 0) { downloads.removeEpisodes(any(), any()) }

        every { downloads.isEpisodeDownloaded("Two", "Group", "Show", 42) } returns true
        bridge.deleteEpisodeIfNeeded(anime, episode)
        coVerify(exactly = 1) { downloads.removeEpisodes(listOf(episode), anime) }
    }

    @Test
    fun `delayed cleanup delegates only a watched download at the selected offset`() = runTest {
        val first = episode.copy(id = 30, name = "One", chapterNumber = 1.0)
        val bridge = bridge(1)
        coEvery { episodes.await(anime.id) } returnsMany listOf(
            listOf(episode, first.copy(read = false)),
            listOf(episode, first),
        )
        every { downloads.isEpisodeDownloaded("One", "Group", "Show", 42) } returns true

        bridge.deleteEpisodeIfNeeded(anime, episode)
        bridge.deleteEpisodeIfNeeded(anime, episode)
        coVerify(exactly = 1) { downloads.removeEpisodes(any(), any()) }
        coVerify { downloads.removeEpisodes(listOf(first), anime) }
    }
}
