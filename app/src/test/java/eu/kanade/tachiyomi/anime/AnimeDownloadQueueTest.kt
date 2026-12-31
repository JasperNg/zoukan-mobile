package eu.kanade.tachiyomi.anime

import android.app.ActivityManager
import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadProvider
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadStore
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloader
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.MemoryTier
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

class AnimeDownloadQueueTest {
    private val context = mockk<Context> { every { getSystemService(ActivityManager::class.java) } returns null }
    private val downloader = mockk<AnimeDownloader>()
    private val store = mockk<AnimeDownloadStore>(relaxUnitFun = true)
    private val anime = Anime.create().copy(id = 14, source = 7, ogTitle = "Series")
    private val source = mockk<AnimeHttpSource> { every { id } returns 7L }

    private fun item(id: Long, provider: AnimeHttpSource = source) = AnimeDownload(
        provider,
        anime.copy(source = provider.id),
        Episode.create().copy(id = id, mangaId = anime.id, name = "Episode $id"),
    ).apply { status = AnimeDownload.State.QUEUE }

    private fun manager(scope: CoroutineScope): AnimeDownloadManager {
        val prefs = mockk<DownloadPreferences> {
            every { parallelSourceLimit() } returns InMemoryPreference("limit", null, 100)
        }
        return AnimeDownloadManager(
            context, mockk(), mockk(), store, downloader, mockk(), prefs, mockk(), mockk(), scope,
        )
    }

    @Test
    fun `persistence restores ordered IDs once and discards stale episodes without saving playback credentials`() = runTest {
        val saved = InMemoryPreference("queue", null, "")
        val shared = mockk<PreferenceStore> {
            every { getString(Preference.appStateKey("anime_active_downloads"), "") } returns saved
        }
        val sources = mockk<AnimeSourceManager> {
            every { isInitialized } returns MutableStateFlow(true)
            every { get(anime.source) } returns source
        }
        val titles = mockk<MangaRepository> { coEvery { getMangaById(14) } returns anime }
        val queue = listOf(item(3).copy(changeDownloader = true), item(1), item(2), item(1))
        queue.first().video = Video(videoUrl = "https://example.org/video?token=secret")
        val episodes = mockk<ChapterRepository> {
            coEvery { getChapterById(3) } returns queue.first().episode
            coEvery { getChapterById(1) } returns queue[1].episode
            coEvery { getChapterById(2) } returns null
        }
        val storage = AnimeDownloadStore(AnimePreferenceStore(shared), sources, titles, episodes)
        storage.save(queue)
        saved.get() shouldBe "3:ffmpeg,1,2,1"
        val restored = storage.restore()
        restored.map { it.episode.id } shouldBe listOf(3L, 1L)
        restored.map { it.changeDownloader } shouldBe listOf(true, false)
        restored.all { it.video == null && it.status == AnimeDownload.State.QUEUE } shouldBe true
        coVerify(exactly = 1) { titles.getMangaById(14) }
        storage.clear()
        storage.restore() shouldBe emptyList()
    }

    @Test
    fun `new priority and regular downloads respect the anime filler preference`() = runTest {
        val allow = InMemoryPreference("anime_pref_allow_download_fillermarked", null, false)
        val shared = mockk<PreferenceStore>(relaxed = true) {
            every { getBoolean(allow.key(), false) } returns allow
        }
        val sources = mockk<AnimeSourceManager> {
            every { isInitialized } returns MutableStateFlow(true)
            every { get(anime.source) } returns source
        }
        coEvery { store.restore() } returns emptyList()
        val manager = AnimeDownloadManager(
            context, mockk(), mockk(relaxed = true), store, downloader, sources,
            DownloadPreferences(AnimePreferenceStore(shared)), mockk(), mockk(), backgroundScope,
        )
        val regular = item(1).episode
        val filler = item(2).episode.copy(fillermark = true)
        manager.addDownloadsToStartOfQueue(listOf(AnimeDownload(source, anime, filler)))
        manager.queueState.value shouldBe emptyList()
        manager.enqueue(anime, listOf(regular, filler), autoStart = false) shouldBe true
        manager.queueState.value.map { it.episode } shouldBe listOf(regular)
        allow.set(true)
        manager.enqueue(anime, listOf(filler), autoStart = false) shouldBe true
        manager.queueState.value.map { it.episode } shouldBe listOf(regular, filler)
    }

    @Test
    fun `cancellation and ordering before restoration are applied to the entire persisted queue`() = runTest {
        val pending = (1L..4L).map { item(it) }
        coEvery { store.restore() } returns pending
        val manager = manager(backgroundScope)
        manager.cancelQueuedDownloads(listOf(pending[1]))
        manager.reorderQueue(pending.reversed())
        verify(exactly = 0) { store.save(any()) }
        testScheduler.runCurrent()
        val expected = listOf(pending[3], pending[2], pending[0])
        manager.queueState.value shouldBe expected
        verify(exactly = 1) { store.save(expected) }
    }

    @Test
    fun `queue observes the RAM cap, serializes each source and retries only failed transfers`() = runTest {
        val cap = MemoryTier.maxConcurrentLibraryUpdateSources(context)
        val pending = (1L..8L).flatMap { sourceId ->
            val provider = mockk<AnimeHttpSource> { every { id } returns sourceId }
            listOf(item(2 * sourceId, provider), item(2 * sourceId + 1, provider))
        }
        coEvery { store.restore() } returns pending
        val manager = manager(backgroundScope)
        val batches = mutableListOf<ConcurrentLinkedQueue<Long>>()
        coEvery { downloader.download(any()) } coAnswers {
            val entry = firstArg<AnimeDownload>()
            batches.last().add(entry.source.id)
            if (entry.episode.id == 3L) throw IOException("offline")
        }
        manager.runQueue { _, _ -> batches.add(ConcurrentLinkedQueue()) } shouldBe 1
        batches.maxOf { it.size } shouldBe cap
        batches.all { it.size == it.distinct().size } shouldBe true
        val failed = manager.queueState.value.single()
        failed.episode.id shouldBe 3L
        failed.status shouldBe AnimeDownload.State.ERROR
        manager.isRunning shouldBe false
        coEvery { downloader.download(failed) } returns Unit
        manager.runQueue { _, _ -> } shouldBe 0
        manager.queueState.value shouldBe emptyList()
        coVerify(exactly = pending.size + 1) { downloader.download(any()) }
        verify { store.save(emptyList()) }
    }

    @Test
    fun `partial deletion batches successes and preserves the parent and failed files`() = runTest {
        val parent = mockk<UniFile> {
            every { isDirectory } returns true
            every { delete() } returnsMany listOf(false, true)
        }
        val selected = (1L..3L).map { item(it).episode }
        val files = selected.map { entry ->
            mockk<UniFile> {
                every { name } returns entry.name
                every { isDirectory } returns true
                every { delete() } returns (entry.id != 2L)
            }
        }
        val provider = mockk<AnimeDownloadProvider> {
            every { getSourceDirName(source) } returns "Source"
            every { getAnimeDirName("Series") } returns "Series"
            every { findAnimeDir("Series", source) } returns parent
            every { findEpisodeDirs(selected, anime, source) } returns (parent to files)
        }
        val cache = mockk<AnimeDownloadCache> {
            every { state } returns MutableStateFlow(DownloadIndexState("base", 1))
            coEvery { removeEpisodes(any(), any(), any(), any()) } returns true
            coEvery { removeAnime(any(), any(), any()) } returns true
        }
        coEvery { store.restore() } returns emptyList()
        val preferences = mockk<DownloadPreferences> {
            every { removeExcludeCategories() } returns InMemoryPreference("excluded", null, emptySet<String>())
            every { removeBookmarkedChapters() } returns InMemoryPreference("removeBookmarks", null, false)
        }
        val manager = AnimeDownloadManager(
            context, provider, cache, store, downloader, mockk(), preferences, mockk(), mockk(), backgroundScope,
        )
        manager.removeEpisodes(selected, anime, source)
        coVerify(exactly = 1) { cache.removeEpisodes("Source", "Series", setOf("Episode 1", "Episode 3"), 1) }
        verify(exactly = 0) { parent.delete() }
        manager.removeAnime(anime, source)
        coVerify(exactly = 0) { cache.removeAnime(any(), any(), any()) }
        manager.removeAnime(anime, source)
        coVerify(exactly = 1) { cache.removeAnime("Source", "Series", 1) }
    }

    @Test
    fun `only confirmed source title and episode moves are journaled`() = runTest {
        val next = mockk<AnimeHttpSource> { every { id } returns 7L }
        val first = item(1).episode
        val second = item(2).episode
        val sources = mockk<AnimeSourceManager> { every { getOrStub(7) } returns source }
        val provider = mockk<AnimeDownloadProvider> {
            every { getSourceDirName(source) } returns "Source"
            every { getSourceDirName(next) } returns "New"
            every { getAnimeDirName(any()) } answers { firstArg<String>() }
            every { getEpisodeDirName(second.name, null) } returns second.name
            every { renameSource(source, next) } returnsMany listOf(false, true)
            every { renameAnime(source, anime, "New title") } returnsMany listOf(false, true)
            every { renameEpisode(source, anime, first, second) } returnsMany listOf(null, first.name to 10L)
        }
        val cache = mockk<AnimeDownloadCache> {
            every { state } returns MutableStateFlow(DownloadIndexState("base", 3))
            coEvery { renameSource("Source", "New", 3) } returns true
            coEvery { renameAnime("Source", "Series", "New title", 14, 3) } returns true
            coEvery { renameEpisode("Source", "Series", first.name, second.name, 3, 10) } returns true
        }
        coEvery { store.restore() } returns emptyList()
        val manager = AnimeDownloadManager(context, provider, cache, store, downloader, sources, mockk(), mockk(), mockk(), backgroundScope)
        repeat(2) {
            manager.renameEpisode(source, anime, first, second)
            manager.renameAnime(anime, "New title")
            manager.renameSource(source, next)
            testScheduler.runCurrent()
        }
        coVerify(exactly = 1) { cache.renameSource("Source", "New", 3) }
        coVerify(exactly = 1) { cache.renameAnime("Source", "Series", "New title", 14, 3) }
        coVerify(exactly = 1) { cache.renameEpisode("Source", "Series", first.name, second.name, 3, 10) }
    }

    @Test
    fun `direct HTTP copies the full response before publishing a playable episode`() = runTest {
        val bytes = ByteArray(150_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val target = mockk<UniFile> {
            every { openOutputStream() } returns output
            every { length() } answers { output.size().toLong() }
            every { renameTo("video.webm") } returns true
        }
        val tmp = mockk<UniFile> {
            every { findFile("video.part") } returns null
            every { createFile("video.part") } returns target
            every { renameTo("Episode 5") } returns true
        }
        val parent = mockk<UniFile> {
            every { createDirectory(".anime-5.tmp") } returns tmp
            every { findFile(any()) } returns null
        }
        val provider = mockk<AnimeDownloadProvider> {
            every { getAnimeDirName("Series") } returns "Series"
            every { getSourceDirName(source) } returns "Source"
            every { getEpisodeDirName("Episode 5", null) } returns "Episode 5"
            every { findEpisodeDir("Episode 5", null, "Series", source) } returns null
            every { getAnimeDir("Series", source) } returns parent
        }
        val cache = mockk<AnimeDownloadCache> {
            every { state } returns MutableStateFlow(DownloadIndexState("base", 3))
            coEvery { addEpisode("Source", "Series", "Episode 5", bytes.size.toLong(), null, 7, 14, 3) } returns true
        }
        val request = Request.Builder().url("https://cdn.example/5.webm").build()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(bytes.toResponseBody("video/webm".toMediaType())).build()
        val entry = item(5).apply { video = Video(videoUrl = request.url.toString(), initialized = true) }
        every { source.headers } returns Headers.EMPTY
        every { source.safeVideoRequest(any()) } returns request
        coEvery { source.getVideo(request, entry) } returns response
        AnimeDownloader(context, provider, cache, mockk()).download(entry)
        output.toByteArray().contentEquals(bytes) shouldBe true
        entry.progress shouldBe 100
        coVerifyOrder {
            target.renameTo("video.webm")
            tmp.renameTo("Episode 5")
            cache.addEpisode("Source", "Series", "Episode 5", bytes.size.toLong(), null, 7, 14, 3)
        }
        verify(exactly = 0) { tmp.delete() }
        val existing = mockk<UniFile> {
            every { name } returns "Episode 5"
            every { listFiles() } returns arrayOf(target)
        }
        every { target.isFile } returns true
        every { target.name } returns "video.webm"
        every { provider.findEpisodeDir("Episode 5", null, "Series", source) } returns existing
        AnimeDownloader(context, provider, cache, mockk()).download(entry)
        coVerify(exactly = 2) { cache.addEpisode("Source", "Series", "Episode 5", bytes.size.toLong(), null, 7, 14, 3) }
        coVerify(exactly = 1) { source.getVideo(request, entry) }
    }
}
