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
import eu.kanade.tachiyomi.torrentutils.model.TorrentFile
import eu.kanade.tachiyomi.torrentutils.model.TorrentInfo
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.storage.service.StorageManager
import java.io.File
import java.io.IOException

class AnimeDownloadsTest {
    @Test
    fun `video paths share the SAF root but never touch manga downloads`() {
        val shared = mockk<StorageManager>()
        val root = mockk<UniFile>()
        val localManga = mockk<UniFile>()
        val downloads = mockk<UniFile>()
        val sourceDir = mockk<UniFile>()
        val animeDir = mockk<UniFile>()
        every { shared.getLocalSourceDirectory() } returns localManga
        every { localManga.parentFile } returns root
        every { root.createDirectory("anime-downloads") } returns downloads
        every { downloads.exists() } returns true
        every { downloads.findFile(".nomedia") } returns mockk()
        every { downloads.createDirectory("Source (EN)") } returns sourceDir
        every { sourceDir.createDirectory("One_Two") } returns animeDir
        val provider = AnimeDownloadProvider(mockk(), AnimeStorageManager(shared))
        provider.getAnimeDir("One/Two", StubSource(12, "en", "Source")) shouldBeSameInstanceAs animeDir
        verify(exactly = 0) { shared.getDownloadsDirectory() }
        provider.getEpisodeDirName("Episode 1", "Group") shouldBe "Group_Episode 1"
        provider.getEpisodeDirName("", null) shouldBe "Episode"
        provider.getAnimeDirName("..") shouldBe "(invalid)"
        provider.getAnimeDirName("../escape").contains('/') shouldBe false
    }

    @Test
    fun `cache ignores interrupted transfers and refreshes after changing the shared storage location`() = runTest {
        val changes = MutableSharedFlow<Unit>(replay = 1)
        val source = StubSource(12, "en", "Source")
        val anime = Anime.create().copy(ogTitle = "Series", source = 12)
        val playable = mockk<UniFile> {
            every { isFile } returns true
            every { name } returns "video.mkv"
            every { length() } returns 100L
        }
        fun dir(folder: String, vararg entries: UniFile) = mockk<UniFile> {
            every { name } returns folder
            every { isDirectory } returns true
            every { listFiles() } returns arrayOf(*entries)
        }
        val episodes = dir("Series", dir("1", playable), dir("2"), dir(".anime-3.tmp", playable))
        val manager = mockk<AnimeSourceManager> { every { getOrStub(12) } returns source }
        val provider = mockk<AnimeDownloadProvider> {
            every { storageChanges } returns changes
            every { getSourceDirName(source) } returns "Source (EN)"
            every { getAnimeDirName("Series") } returns "Series"
            every { findAnimeDir("Series", source) } returns episodes
        }
        val cache = AnimeDownloadCache(provider, manager, DownloadPreferences(InMemoryPreferenceStore()), backgroundScope)
        testScheduler.runCurrent()
        cache.getDownloadCount(anime) shouldBe 1
        cache.getDownloadCount(anime) shouldBe 1
        verify(exactly = 1) { provider.findAnimeDir("Series", source) }
        every { provider.findAnimeDir("Series", source) } returns null
        changes.emit(Unit)
        testScheduler.runCurrent()
        cache.getDownloadCount(anime) shouldBe 0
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
