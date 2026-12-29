package eu.kanade.tachiyomi.e2e.downloads

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadJob
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadProvider
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.PlayerDownloadBridge
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.interactor.GetEpisode
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.history.interactor.GetHistory
import tachiyomi.anime.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

@RunWith(AndroidJUnit4::class)
internal class AnimePaheDownloadE2ETest : DownloadFixture() {
    private lateinit var source: AnimeHttpSource
    private lateinit var anime: Anime
    private lateinit var episode: Episode
    private val downloads get() = Injekt.get<AnimeDownloadManager>()
    private val provider get() = Injekt.get<AnimeDownloadProvider>()
    private val bridge get() = PlayerDownloadBridge.get()

    @Before
    fun seedEpisode() {
        source = runBlocking { installedAnimePahe() }
        with(Injekt.get<AnimeDownloadPreferences>()) {
            setForTest(downloadOnlyOverWifi(), false)
            setForTest(autoDownloadWhileReading(), 0)
            setForTest(removeAfterReadSlots(), -1)
            setForTest(removeExcludeCategories(), emptySet())
        }
        runBlocking {
            val repository = Injekt.get<MangaRepository>()
            val title = Anime.create().copy(
                source = source.id,
                url = "/anime/e2e-$unique",
                ogTitle = "AnimePahe $unique",
                initialized = true,
                favorite = true,
                dateAdded = System.currentTimeMillis(),
            )
            anime = repository.insertNetworkManga(listOf(title)).single()
            afterTest { repository.deleteManga(anime.id) }
            val item = Episode.create().copy(
                mangaId = anime.id,
                url = "/play/e2e-$unique/1",
                name = "Episode 1 $unique",
                chapterNumber = 1.0,
                dateFetch = System.currentTimeMillis(),
            )
            episode = Injekt.get<ChapterRepository>().addAll(listOf(item)).single()
            afterTest {
                context.cancelNotification(-1202) // AnimeDownloadJob's failure notification
                downloads.removeEpisodes(listOf(episode), anime, source)
                check(!downloaded(skipCache = true))
            }
        }
    }

    @Test
    fun directMp4DownloadsAndPlaysOffline() {
        // Probe once per suite. Never replay an expiring URL or make playback depend on a hoster.
        runBlocking {
            liveProbe(source.name, { source.client }) {
                val show = source.getPopularAnime(1).animes.first()
                val item = source.getEpisodeList(show).first()
                // Support both the legacy episode API and extensions that return lazy hosters.
                val hoster = EpisodeLoader.getHosters(
                    episode.copy(url = item.url, name = item.name, chapterNumber = item.episode_number.toDouble()),
                    anime.copy(url = show.url, ogTitle = show.title),
                    source,
                ).first()
                val videos = hoster.videoList ?: source.getVideoList(hoster)
                check(videos.isNotEmpty())
                Log.i(DOWNLOAD_TAG, "AnimePahe live episode probe videos=${videos.size}")
            }
        }
        playOffline(download(hls = false), height = 90)
    }

    @Test
    fun hlsRemuxDownloadsAndPlaysOffline() {
        val file = download(hls = true)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val tracks = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            assertEquals(
                setOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_AUDIO_AAC),
                tracks.map { it.getString(MediaFormat.KEY_MIME) }.toSet(),
            )
            // A truncated download containing only the first segment must not pass.
            val video = tracks.single { it.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC }
            assertTrue(video.getLong(MediaFormat.KEY_DURATION) in 1_900_000L..2_200_000L)
        } finally {
            extractor.release()
        }
        playOffline(file, height = 96)
    }

    @Test
    fun deleteWatchedEpisodeRemovesVideoAndInvalidatesCache() {
        val file = download(hls = false)
        setForTest(Injekt.get<AnimeDownloadPreferences>().removeAfterReadSlots(), 0)
        runBlocking {
            bridge.deleteEpisodeIfNeeded(anime, episode)
            assertTrue("Unwatched episode should be retained", file.isFile)
            Injekt.get<UpdateEpisode>().await(EpisodeUpdate(episode.id, read = true))
            val watched = checkNotNull(Injekt.get<GetEpisode>().await(episode.id))
            assertTrue(watched.seen)
            bridge.deleteEpisodeIfNeeded(anime, watched)
            assertFalse(bridge.isEpisodeDownloaded(anime, watched))
            assertNull(bridge.buildLocalVideo(source, anime, watched))
        }
        assertFalse(downloaded())
        assertFalse(downloaded(skipCache = true))
        assertFalse(file.exists())
        assertNull(provider.findEpisodeDir(episode.name, episode.scanlator, anime.ogTitle, source))
    }

    private fun downloaded(skipCache: Boolean = false) =
        downloads.isEpisodeDownloaded(episode.name, episode.scanlator, anime.ogTitle, source.id, skipCache)

    private fun download(hls: Boolean): File {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val routes = if (hls) {
            mapOf(
                "hls/playlist.m3u8" to "application/vnd.apple.mpegurl",
                "hls/segment0.ts" to "video/mp2t",
                "hls/segment1.ts" to "video/mp2t",
            )
        } else {
            mapOf("bars.mp4" to "video/mp4")
        }
        val resources = routes.mapValues { (path, type) -> Resource(type, assets.open("e2e/$path").use { it.readBytes() }) }
        val server = serve(resources)
        val entry = if (hls) "hls/playlist.m3u8" else "bars.mp4"
        val video = Video(
            videoUrl = "${server.url}/$entry",
            videoTitle = episode.name,
            headers = Headers.EMPTY,
            initialized = true,
        )
        assertFalse(downloaded())
        runBlocking {
            assertTrue(downloads.enqueue(anime, listOf(episode), autoStart = false, video = video))
        }
        val queued = downloads.queueState.value.single()
        assertEquals(episode.id, queued.episode.id)
        assertEquals(source.id, queued.source.id)
        runWorker<AnimeDownloadJob>()
        server.stop()
        server.assertHealthy()
        assertFalse(server.isAlive)
        assertEquals(routes.keys.map { "GET /$it" }.toSet(), server.calls.map { it.route }.toSet())
        assertEquals(AnimeDownload.State.DOWNLOADED, queued.status)
        assertEquals(100, queued.progress)
        assertNull(downloads.getQueuedDownloadOrNull(episode.id))
        assertTrue(downloaded())
        assertTrue(downloaded(skipCache = true))
        val videoFile = runBlocking {
            assertTrue(bridge.isEpisodeDownloaded(anime, episode))
            val local = checkNotNull(bridge.buildLocalVideo(source, anime, episode))
            assertTrue(local.initialized && local.status == Video.State.Ready)
            local.videoUrl.toUri().toFile()
        }
        val folder = checkNotNull(provider.findEpisodeDir(episode.name, episode.scanlator, anime.ogTitle, source))
        assertEquals(folder.uri.toFile(), videoFile.parentFile)
        assertTrue(videoFile.isFile && videoFile.length() > 0L)
        assertEquals(if (hls) "video.mkv" else "video.mp4", videoFile.name)
        if (!hls) assertArrayEquals(resources.getValue("bars.mp4").bytes, videoFile.readBytes())
        Log.i(DOWNLOAD_TAG, "AnimePahe offline ${videoFile.name} bytes=${videoFile.length()}")
        return videoFile
    }

    private fun playOffline(file: File, height: Int) {
        configurePlayer()
        setForTest(Injekt.get<BasePreferences>().downloadedOnly, true)
        lateinit var view: AniyomiMPVView
        withMediaActivity<PlayerActivity>(PlayerActivity.newIntent(context, anime.id, episode.id)) {
            view = awaitVideo(it, episode.name, height, file, afterSeconds = 1.1)
        }
        assertReleased(view)
        // The final onPause checkpoint is written from a background queue, even after MPV has closed.
        await("offline episode progress and history") {
            val saved = Injekt.get<GetEpisode>().await(episode.id)
            saved != null && saved.lastSecondSeen > 0 &&
                Injekt.get<GetHistory>().await(anime.id).any { it.chapterId == episode.id && it.readAt != null }
        }
    }
}
