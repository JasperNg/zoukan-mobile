package eu.kanade.tachiyomi.anime

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.cache.AnimeArtworkCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadProvider
import eu.kanade.tachiyomi.anime.data.download.ffmpegArguments
import eu.kanade.tachiyomi.anime.data.download.isTorrentUrl
import eu.kanade.tachiyomi.anime.data.download.needsRemux
import eu.kanade.tachiyomi.anime.data.download.streamUrl
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.index.AndroidDirectoryLister
import eu.kanade.tachiyomi.data.download.index.DirectoryLister
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexScanner
import eu.kanade.tachiyomi.data.download.index.DownloadIndexStore
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import eu.kanade.tachiyomi.torrentutils.model.TorrentFile
import eu.kanade.tachiyomi.torrentutils.model.TorrentInfo
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.source.model.StubSource
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.hours

class AnimeDownloadsTest {
    @Test
    fun `video paths share the SAF root but never touch manga downloads`() {
        val root = mockk<UniFile>()
        val downloads = mockk<UniFile>()
        val sourceDir = mockk<UniFile>()
        val animeDir = mockk<UniFile>()
        every { root.createDirectory("anime-downloads") } returns downloads
        every { downloads.exists() } returns true
        every { downloads.findFile(".nomedia") } returns mockk()
        every { downloads.createDirectory("Source (EN)") } returns sourceDir
        every { sourceDir.createDirectory("One_Two") } returns animeDir
        val provider = AnimeDownloadProvider(mockk(), AnimeStorageManager { root })
        every { root.findFile("anime-downloads") } returns null
        provider.downloadsDir shouldBe null
        verify(exactly = 0) { root.createDirectory(any()) }
        provider.getAnimeDir("One/Two", StubSource(12, "en", "Source")) shouldBeSameInstanceAs animeDir
        verify(exactly = 1) { root.createDirectory("anime-downloads") }
        provider.getEpisodeDirName("Episode 1", "Group") shouldBe "Group_Episode 1"
        provider.getEpisodeDirName("", null) shouldBe "Episode"
        provider.getAnimeDirName("..") shouldBe "(invalid)"
        provider.getAnimeDirName("../escape").contains('/') shouldBe false
    }

    @Test
    fun `restart and ordinary reads do no walks and journaled mutations survive`(@TempDir dir: File) = runTest {
        val source = StubSource(12, "en", "Source")
        val anime = Anime.create().copy(id = 7, ogTitle = "Series", source = 12)
        val root = dir.resolve("base")
        val title = root.resolve("anime-downloads/Source (EN)/Series")
        for (name in listOf("1", "2.tmp", "3")) {
            title.resolve(name).mkdirs()
            title.resolve("$name/video.mp4").writeBytes(ByteArray(if (name == "3") 0 else 100))
        }
        val manager = mockk<AnimeSourceManager> { every { getOrStub(12) } returns source }
        val provider = AnimeDownloadProvider(mockk(), AnimeStorageManager { error("Unexpected SAF read") })
        val files = AndroidDirectoryLister(mockk())
        var listings = 0
        val scanner = DownloadIndexScanner(
            DirectoryLister { uri, parent ->
                listings++
                files.list(uri, parent)
            },
        )
        fun restart(): AnimeDownloadCache {
            val coordinator = DownloadIndexCoordinator(
                { root.toURI().toString() },
                DownloadIndexStore(dir),
                scanner,
                backgroundScope,
                StandardTestDispatcher(testScheduler),
            )
            return AnimeDownloadCache(provider, manager, coordinator).also { testScheduler.runCurrent() }
        }
        val cache = restart()
        cache.state.value.readiness shouldBe IndexReadiness.READY
        cache.getDownloadedEpisodes(anime) shouldBe setOf("1")
        listings shouldBe 6
        listings = 0
        cache.addEpisode("Source (EN)", "Series", "2", 30, sourceId = 12, animeId = 7)
        cache.renameEpisode("Source (EN)", "Series", "2", "Two")
        cache.renameAnime("Source (EN)", "Series", "New", 7)
        cache.renameSource("Source (EN)", "New Source")
        cache.addEpisode("New Source", "New", "3", 24)
        cache.removeEpisodes("New Source", "New", setOf("1", "3"))
        val restored = restart()
        advanceTimeBy(48.hours)
        repeat(150) {
            restored.getDownloadCount(anime) shouldBe 1
            restored.getDownloadedEpisodes(anime) shouldBe setOf("Two")
            restored.getTotalDownloadCount() shouldBe 1
            restored.getDownloadSize(anime) shouldBe 30L
            restored.getTotalDownloadSize() shouldBe 30L
            restored.isEpisodeDownloaded("Two", null, "New", 12) shouldBe true
        }
        restored.removeAnime("New Source", "New")
        restart().getTotalDownloadCount() shouldBe 0
        listings shouldBe 0
        restored.invalidate()
        testScheduler.runCurrent()
        listings shouldBe 6
    }

    @Test
    fun `artwork budgets evict old network images and preserve custom artwork after failed writes`(@TempDir dir: File) {
        val cache = AnimeArtworkCache(dir.resolve("covers"), dir.resolve("custom"), 6)
        val original = byteArrayOf(1, 2, 3, 4)
        cache.putCustom(1, original.inputStream())
        cache.put("first", original.inputStream())
        val old = requireNotNull(cache.file("first"))
        old.setLastModified(1)
        cache.put("newer", original.inputStream())
        old.exists() shouldBe false
        cache.file("newer")?.length() shouldBe 4L
        shouldThrow<IOException> { cache.putCustom(1, ByteArray(7).inputStream()) }
        cache.custom(1).readBytes().toList() shouldBe original.toList()
        cache.putCustom(1, byteArrayOf(5, 6).inputStream())
        cache.custom(1).readBytes().toList() shouldBe listOf<Byte>(5, 6)
        dir.resolve("custom").listFiles()?.size shouldBe 1
    }

    @Test
    fun `direct HTTP stays streamable while HLS and DASH use FFmpeg including extensionless manifests`() {
        val direct = Video(videoUrl = "https://cdn.example/episode.mp4?key=1")
        direct.needsRemux() shouldBe false
        direct.copy(videoUrl = "https://cdn.example/list.M3U8?token=1").needsRemux() shouldBe true
        direct.copy(videoUrl = "https://cdn.example/list.mpd").needsRemux() shouldBe true
        direct.needsRemux("application/dash+xml") shouldBe true
        direct.needsRemux("application/vnd.apple.mpegurl") shouldBe true
    }

    @Test
    fun `FFmpeg arguments isolate quoted labels and avoid forwarding cookies to external subtitle hosts`() {
        val video = Video(
            videoUrl = "https://cdn.example/episode.m3u8",
            subtitleTracks = listOf(Track("https://sub.example/ep.ass", "Sub \"one\" -i")),
        )
        val args = video.ffmpegArguments(headersOf("Cookie", "session=one", "Referer", "origin"), "file with space.mkv")
        args.last() shouldBe "file with space.mkv"
        args.count { it == "-i" } shouldBe 2
        args.count { "Cookie:" in it } shouldBe 1
        args.contains("title=Sub \"one\" -i") shouldBe true
        shouldThrow<IllegalArgumentException> {
            video.copy(ffmpegStreamArgs = listOf("i" to "file:///local"))
                .ffmpegArguments(headersOf(), "unused")
        }
    }

    @Test
    fun `torrent routing uses the requested file index and safely encodes its name`() {
        "magnet:?xt=urn:btih:123".isTorrentUrl() shouldBe true
        "https://source.example/a.torrent?id=1".isTorrentUrl() shouldBe true
        "https://source.example/a.mp4".isTorrentUrl() shouldBe false
        val torrent = TorrentInfo("series", listOf(TorrentFile("dir/Episode #3.mkv", 4, 10, "abc")), "abc", 10)
        val stream = torrent.streamUrl(4)
        stream.isTorrentUrl() shouldBe true
        val url = stream.toHttpUrl()
        url.pathSegments.last() shouldBe "Episode #3.mkv"
        url.queryParameter("link") shouldBe "abc"
        url.queryParameter("index") shouldBe "4"
    }
}
