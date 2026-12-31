package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.all.MergedSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.archive.epubReader
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

/**
 * Loader used to retrieve the [PageLoader] for a given chapter.
 */
class ChapterLoader(
    private val context: Context,
    private val downloadManager: DownloadManager,
    private val downloadedOnly: () -> Boolean,
    private val manga: Manga,
    private val source: Source,
    // SY -->
    private val sourceManager: SourceManager,
    private val readerPrefs: ReaderPreferences,
    private val coordinator: DownloadIndexCoordinator = Injekt.get(),
    private val mergedManga: Map<Long, Manga>?,
    // SY <--
) {

    /**
     * Assigns the chapter's page loader and loads the its pages. Returns immediately if the chapter
     * is already loaded.
     */
    suspend fun loadChapter(chapter: ReaderChapter /* SY --> */, page: Int? = null/* SY <-- */) {
        if (chapterIsReady(chapter)) {
            return
        }

        chapter.state = ReaderChapter.State.Loading
        withIOContext {
            logcat { "Loading pages for ${chapter.chapter.name}" }
            try {
                val owner = if (source is MergedSource) {
                    requireNotNull(mergedManga?.get(chapter.chapter.manga_id))
                } else {
                    manga
                }
                val actualSource = if (source is MergedSource) sourceManager.getOrStub(owner.source) else source
                val loader = getPageLoader(chapter, owner, actualSource)
                chapter.pageLoader = loader
                val pages = try {
                    loader.getPages()
                } catch (failure: Exception) {
                    if (failure is CancellationException || loader !is DownloadPageLoader) throw failure
                    // A file can disappear between resolving its handle and opening it. Corruption isn't absence.
                    val retry = lookup(owner, chapter)
                    if (retry !is OpenLookupResult.ConfirmedMissing) throw failure
                    loader.recycle()
                    resolveDownload(retry, coordinator, downloadedOnly()) { context.stringResource(MR.strings.chapter_not_found) }
                    remoteLoader(chapter, actualSource).also { chapter.pageLoader = it }.getPages()
                }.onEach { it.chapter = chapter }

                if (pages.isEmpty()) {
                    throw Exception(context.stringResource(MR.strings.page_list_empty_error))
                }

                // If the chapter is partially read, set the starting page to the last the user read
                // otherwise use the requested page.
                if (!chapter.chapter.read /* --> EH */ ||
                    readerPrefs
                        .preserveReadingPosition
                        .get() ||
                    page != null // <-- EH
                ) {
                    chapter.requestedPage = /* SY --> */ page ?: /* SY <-- */ chapter.chapter.last_page_read
                }

                chapter.state = ReaderChapter.State.Loaded(pages)
            } catch (e: Throwable) {
                chapter.state = ReaderChapter.State.Error(e)
                throw e
            }
        }
    }

    /**
     * Checks [chapter] to be loaded based on present pages and loader in addition to state.
     */
    private fun chapterIsReady(chapter: ReaderChapter): Boolean {
        return chapter.state is ReaderChapter.State.Loaded && chapter.pageLoader != null
    }

    private suspend fun lookup(owner: Manga, chapter: ReaderChapter) = with(chapter.chapter) {
        downloadManager.lookupChapter(owner, name, scanlator, url)
    }

    private suspend fun getPageLoader(chapter: ReaderChapter, owner: Manga, actualSource: Source): PageLoader {
        if (actualSource is LocalSource) {
            return when (val format = actualSource.getFormat(chapter.chapter)) {
                is Format.Directory -> DirectoryPageLoader(format.file)
                is Format.Archive -> ArchivePageLoader(format.file.archiveReader(context))
                is Format.Epub -> EpubPageLoader(format.file.epubReader(context))
            }
        }

        val handle = resolveDownload(lookup(owner, chapter), coordinator, downloadedOnly()) {
            context.stringResource(MR.strings.chapter_not_found)
        }
        return if (handle != null) DownloadPageLoader(handle, downloadManager) else remoteLoader(chapter, actualSource)
    }

    private fun remoteLoader(chapter: ReaderChapter, actualSource: Source): PageLoader = when (actualSource) {
        is HttpSource -> HttpPageLoader(chapter, actualSource)
        is StubSource -> error(context.stringResource(MR.strings.source_not_installed, actualSource.toString()))
        else -> error(context.stringResource(MR.strings.loader_not_implemented_error))
    }
}

/** Null permits HTTP fallback. A missing permission must never invalidate an indexed chapter. */
internal suspend fun <T> resolveDownload(
    result: OpenLookupResult<T>,
    coordinator: DownloadIndexCoordinator,
    downloadedOnly: Boolean,
    offlineError: () -> String,
): T? {
    when (result) {
        is OpenLookupResult.Found -> return result.handle
        is OpenLookupResult.ConfirmedMissing -> try {
            coordinator.evictIfMissing(DownloadMedia.MANGA, result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            coordinator.logcat(LogPriority.ERROR, failure) { "Failed to persist missing chapter" }
        }
        is OpenLookupResult.Unavailable -> Unit
    }
    if (downloadedOnly) throw IOException(offlineError())
    return null
}
