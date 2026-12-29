package eu.kanade.tachiyomi.e2e.downloads

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import androidx.core.net.toFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.model.copyFromSChapter
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadJob
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.adaptivity.xmlutil.serialization.XML
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
internal class MangaFireDownloadE2ETest : DownloadFixture() {
    private val manager get() = Injekt.get<DownloadManager>()
    private val provider get() = Injekt.get<DownloadProvider>()

    @Test
    fun chapterDownloadsOpensInOfflineReaderSavesProgressAndDeletes() {
        configureReader()
        with(Injekt.get<DownloadPreferences>()) {
            setForTest(downloadOnlyOverWifi, false)
            setForTest(saveChaptersAsCBZ, false)
            setForTest(splitTallImages, false)
            setForTest(removeAfterReadSlots, -1)
        }
        setForTest(Injekt.get<SourcePreferences>().dataSaverDownloader, false)
        val source = runBlocking { installedMangaFire() }
        val (manga, chapter, pages) = runBlocking { selectChapter(source) }
        val routes = pages.indices.associate { "pages/$it" to pages[it] }
        val server = serve(routes)
        fun downloaded(skipCache: Boolean = false) =
            manager.isChapterDownloaded(chapter.name, chapter.scanlator, chapter.url, manga.ogTitle, source.id, skipCache)

        assertFalse(downloaded())
        check(manager.queueState.value.isEmpty() && !manager.isRunning) { "Existing chapter queue on test device" }
        afterTest {
            manager.getQueuedDownloadOrNull(chapter.id)?.let { manager.cancelQueuedDownloads(listOf(it)) }
            provider.findMangaDir(manga.ogTitle, source)?.delete()
            Injekt.get<DownloadCache>().removeManga(manga)
            context.cancelNotification(Notifications.ID_DOWNLOAD_CHAPTER_ERROR)
        }
        manager.downloadChapters(manga, listOf(chapter), autoStart = false)
        val queued = checkNotNull(manager.getQueuedDownloadOrNull(chapter.id))
        assertEquals(source.id, queued.source.id)
        // Use the downloader's resume path. It still fetches every image, writes ComicInfo, publishes
        // the chapter through the real provider and populates the same index used by the reader.
        queued.pages = routes.keys.mapIndexed { index, path -> Page(index, imageUrl = "${server.url}/$path") }
        runDownloadJob(queued)
        server.stop()
        server.assertHealthy()
        assertFalse(server.isAlive)
        assertEquals(routes.keys.map { "GET /$it" }.toSet(), server.calls.map { it.route }.toSet())
        assertTrue(downloaded(skipCache = true))
        await("MangaFire chapter in the download index") { downloaded() }
        val directory = checkNotNull(
            provider.findChapterDir(chapter.name, chapter.scanlator, chapter.url, manga.ogTitle, source),
        ).uri.toFile()
        val metadata = Injekt.get<XML>().decodeFromString(
            ComicInfo.serializer(),
            directory.resolve(COMIC_INFO_FILE).readText(),
        )
        assertEquals(chapter.name, metadata.title?.value)
        assertEquals(source.getChapterUrl(chapter.toSChapter()), metadata.web?.value)
        val files = manager.buildPageList(source, manga, chapter).map { checkNotNull(it.uri).toFile() }
        assertEquals(pages.size, files.size)
        val widths = files.mapIndexed { index, file ->
            assertEquals(directory, file.parentFile)
            assertTrue(file.isFile && file.length() > 0L)
            assertArrayEquals(pages[index].bytes, file.readBytes())
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0)
            bounds.outWidth
        }

        setForTest(Injekt.get<BasePreferences>().downloadedOnly, true)
        val getChapter = Injekt.get<GetChapter>()
        withMediaActivity<ReaderActivity>(ReaderActivity.newIntent(context, manga.id, chapter.id)) { reader ->
            awaitPage(reader, chapter.id, 1, pages.size, archive = false, width = widths[0])
            compose.runOnUiThread { (reader.viewModel.state.value.viewer as PagerViewer).moveToNext() }
            awaitPage(reader, chapter.id, 2, pages.size, archive = false, width = widths[1])
            await("reader progress persisted to SQLDelight") { getChapter.await(chapter.id)?.lastPageRead == 1L }
        }
        assertEquals(1L, runBlocking { getChapter.await(chapter.id)?.lastPageRead })
        await("offline reader history") {
            Injekt.get<GetHistory>().await(manga.id).any { it.chapterId == chapter.id && it.readAt != null }
        }
        manager.deleteChapters(listOf(chapter), manga, source, ignoreCategoryExclusion = true)
        await("chapter, files and cached entry removed") {
            !directory.exists() && !downloaded(skipCache = true) && !downloaded()
        }
        assertFalse(downloaded())
    }

    private fun runDownloadJob(queued: Download) {
        fun jobs() = work.getWorkInfosByTag(DownloadJob::class.java.name).get(10, TimeUnit.SECONDS)
        val previous = jobs()
        check(previous.all { it.state.isFinished })
        val ids = previous.map { it.id }.toSet()
        afterTest {
            jobs().filter { it.id !in ids }.forEach { work.cancelWorkById(it.id).result.get(10, TimeUnit.SECONDS) }
        }
        manager.startDownloads()
        var terminal: WorkInfo.State? = null
        await("DownloadJob publishing the chapter", 90_000) {
            val info = jobs().singleOrNull { it.id !in ids }
            check(info?.state != WorkInfo.State.FAILED) { "DownloadJob failed before publication" }
            check(queued.status != Download.State.ERROR) { "Page states: ${queued.pages?.map { it.status }}" }
            terminal = info?.state
            info?.state?.isFinished == true && !manager.isRunning
        }
        // Downloader.stop() cancels the unique DownloadJob after removing the completed queue item.
        assertEquals(Download.State.DOWNLOADED, queued.status)
        assertEquals(queued.pages?.size, queued.downloadedImages)
        assertTrue(manager.queueState.value.isEmpty())
        assertTrue(terminal == WorkInfo.State.CANCELLED || terminal == WorkInfo.State.SUCCEEDED)
    }

    private suspend fun selectChapter(source: HttpSource): Triple<Manga, Chapter, List<Resource>> {
        var title = "MangaFire"
        var url = "/manga/e2e.$unique"
        // MangaFire builds its ComicInfo link from the chapter ID and the source-specific manga URL.
        var selected = SChapter("Chapter 1", "1", chapter_number = 1f).apply {
            memo = buildJsonObject { put("manga_url", "/read/e2e.$unique/en") }
        }
        // Snapshot a complete chapter before queueing. This avoids retrying a refused CDN request
        // and lets the worker consume exactly the same bytes even if the remote URLs expire.
        val live = liveProbe(source.name, { source.client }) {
            // A long-strip chapter can exceed the snapshot budget after hundreds of requests.
            // Compare at most two page lists before fetching images. Never truncate a chapter.
            val candidates = source.getPopularManga(1).mangas.filter { it.title.isNotBlank() && it.url.isNotBlank() }
            var pages = emptyList<Page>()
            for (item in candidates.take(2)) {
                val chapter = source.getMangaUpdate(item, emptyList(), fetchDetails = false, fetchChapters = true)
                    .chapters.first { it.url.isNotBlank() && it.name.isNotBlank() }
                val list = source.getPageList(chapter)
                if (list.size < 2 || (pages.isNotEmpty() && list.size >= pages.size)) continue
                title = item.title
                url = item.url
                selected = chapter
                pages = list
                if (pages.size <= 40) break
            }
            check(pages.size >= 2)
            var remaining = 16L * 1024 * 1024
            pages.map { page ->
                if (page.imageUrl.isNullOrBlank()) page.imageUrl = source.getImageUrl(page)
                source.getImage(page).use { response ->
                    check(!response.body.source().request(remaining + 1))
                    val bytes = response.body.bytes()
                    remaining -= bytes.size
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    check(bounds.outWidth > 0 && bounds.outHeight > 0)
                    Resource(checkNotNull(bounds.outMimeType), bytes)
                }
            }
        }
        val pages = live ?: List(3, ::fixturePage)
        Log.i(
            DOWNLOAD_TAG,
            "MangaFire source=${source.id} live pages=${live?.size ?: 0} fallback pages=${if (live == null) pages.size else 0}",
        )
        val repository = Injekt.get<MangaRepository>()
        val row = Manga.create().copy(
            source = source.id,
            url = "$url#e2e-$unique",
            ogTitle = "${title.take(60)} $unique",
            initialized = true,
            favorite = true,
            dateAdded = System.currentTimeMillis(),
        )
        val manga = repository.insertNetworkManga(listOf(row)).single()
        afterTest { repository.deleteManga(manga.id) }
        val chapter = Chapter.create().copyFromSChapter(selected).copy(
            mangaId = manga.id,
            dateFetch = System.currentTimeMillis(),
        )
        return Triple(manga, Injekt.get<ChapterRepository>().addAll(listOf(chapter)).single(), pages)
    }

    private fun fixturePage(index: Int): Resource {
        val page = Bitmap.createBitmap(320 + index * 20, 520, Bitmap.Config.ARGB_8888)
        return try {
            page.eraseColor(Color.rgb(60 * (index + 1), 80, 175))
            val output = ByteArrayOutputStream()
            check(page.compress(Bitmap.CompressFormat.PNG, 100, output))
            Resource("image/png", output.toByteArray())
        } finally {
            page.recycle()
        }
    }
}
