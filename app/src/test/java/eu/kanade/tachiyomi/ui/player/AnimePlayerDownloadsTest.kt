package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadProvider
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadStore
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.index.DirectoryEntry
import eu.kanade.tachiyomi.data.download.index.DirectoryLister
import eu.kanade.tachiyomi.data.download.index.DirectoryListing
import eu.kanade.tachiyomi.data.download.index.DownloadIndex
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexScanner
import eu.kanade.tachiyomi.data.download.index.DownloadIndexStore
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import java.io.File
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
        coEvery { downloads.openVideo(source, anime, episode) } returns OpenLookupResult.Found(video) andThenThrows IOException("missing")

        bridge.isEpisodeDownloaded(anime, episode) shouldBe true
        bridge.buildLocalVideo(source, anime, episode) shouldBeSameInstanceAs video
        bridge.buildLocalVideo(source, anime, episode) shouldBe null
    }

    @Test
    fun `scoped playback evicts only a confirmed deletion and never streams offline`(@TempDir dir: File) = runTest {
        val root = dir.toURI().toString()
        val media = DownloadMedia.ANIME
        val store = DownloadIndexStore(dir)
        store.save(root, media, DownloadIndex())
        val coordinator = DownloadIndexCoordinator(
            { root },
            store,
            DownloadIndexScanner(DirectoryLister { _, _ -> error("Unexpected scan") }),
            backgroundScope,
            StandardTestDispatcher(testScheduler),
        )
        val source = StubSource(42, "en", "Source")
        var probes = 0
        var mode = "found"
        val lister = DirectoryLister { _, parent ->
            fun folder(name: String) = DirectoryEntry(name, name, true)
            val entries = when (parent) {
                null -> {
                    probes++
                    listOf(folder("anime-downloads"))
                }
                "anime-downloads" -> listOf(folder("Source (EN)"))
                "Source (EN)" -> listOf(folder("Show"))
                "Show" -> listOf(folder("Group_Two"))
                "Group_Two" -> when (mode) {
                    "denied" -> throw SecurityException()
                    "failed" -> throw IOException()
                    "missing", "partial" -> emptyList()
                    else -> listOf(DirectoryEntry("video.mkv", "video.mkv", false, if (mode == "empty") 0 else 10))
                }
                else -> error("Unrelated path")
            }
            DirectoryListing(entries, complete = parent != "Group_Two" || mode != "partial")
        }
        val provider = AnimeDownloadProvider(mockk(), mockk(), lister)
        val cache = AnimeDownloadCache(provider, mockk(), coordinator)
        cache.addEpisode("Source (EN)", "Show", "Group_Two", 10, sourceId = 42, animeId = 7)
        cache.addEpisode("Source (EN)", "Show", "Other", 20)
        val queue = mockk<AnimeDownloadStore> { coEvery { restore() } returns emptyList() }
        val manager = AnimeDownloadManager(mockk(), provider, cache, queue, mockk(), mockk(), mockk(), mockk(), mockk(), backgroundScope)
        val player = AnimePlayerDownloads(lazyOf(manager), lazyOf(episodes), AnimeDownloadPreferences(InMemoryPreferenceStore()))
        val video = EpisodeLoader.getHosters(episode, anime, source, player, true).single().videoList?.single()
        video?.videoUrl?.endsWith("/video.mkv") shouldBe true
        probes shouldBe 1
        val revision = manager.state.value.revision
        for (failure in listOf("denied", "failed", "partial", "empty")) {
            mode = failure
            EpisodeLoader.getHosters(episode, anime, source, player, true) shouldBe emptyList()
            manager.state.value.revision shouldBe revision
        }
        mode = "missing"
        EpisodeLoader.getHosters(episode, anime, source, player, true) shouldBe emptyList()
        manager.state.value.revision shouldBe revision + 1
        manager.getDownloadedEpisodes(anime) shouldBe setOf("Other")
        store.load(root, media)?.getTitleLeaves("Source (EN)", "Show")?.keys shouldBe setOf("Other")
        probes shouldBe 6
    }

    @Test
    fun `missing video falls back only when streaming is enabled`() = runTest {
        val source = mockk<AnimeSource>()
        val player = bridge(-1)
        coEvery { downloads.openVideo(source, anime, episode) } returns null
        coEvery { source.getHosterList(any()) } returns emptyList()
        EpisodeLoader.getHosters(episode, anime, source, player, true) shouldBe emptyList()
        coVerify(exactly = 0) { source.getHosterList(any()) }
        EpisodeLoader.getHosters(episode, anime, source, player, false) shouldBe emptyList()
        coVerify(exactly = 1) { source.getHosterList(any()) }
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
