package eu.kanade.tachiyomi.data.download

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.index.IndexDelta
import eu.kanade.tachiyomi.data.download.index.IndexedLeaf
import eu.kanade.tachiyomi.data.download.index.LeafKind
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * This class is used to manage chapter downloads in the application. It must be instantiated once
 * and retrieved through dependency injection. You can use this class to queue new chapters or query
 * downloaded chapters.
 */
class DownloadManager(
    private val context: Context,
    private val provider: DownloadProvider = Injekt.get(),
    private val cache: DownloadCache = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
) {

    /**
     * Downloader whose only task is to download chapters.
     */
    private val downloader = Downloader(context, provider, cache)

    val isRunning: Boolean
        get() = downloader.isRunning

    /**
     * Queue to delay the deletion of a list of chapters until triggered.
     */
    private val pendingDeleter = DownloadPendingDeleter(context)

    val queueState
        get() = downloader.queueState

    // For use by DownloadService only
    suspend fun downloaderStart(): Boolean {
        downloader.awaitRestore()
        return downloader.start()
    }
    fun downloaderStop(reason: String? = null) = downloader.stop(reason)

    val isDownloaderRunning
        get() = DownloadJob.isRunningFlow(context)

    /**
     * Tells the downloader to begin downloads.
     */
    fun startDownloads() {
        if (downloader.isRunning) return

        if (DownloadJob.isRunning(context)) {
            downloader.start()
        } else {
            DownloadJob.start(context)
        }
    }

    /**
     * Tells the downloader to pause downloads.
     */
    fun pauseDownloads() {
        downloader.pause()
        downloader.stop()
    }

    /**
     * Empties the download queue.
     */
    fun clearQueue() {
        downloader.clearQueue()
        downloader.stop()
    }

    /**
     * Returns the download from queue if the chapter is queued for download
     * else it will return null which means that the chapter is not queued for download
     *
     * @param chapterId the chapter to check.
     */
    fun getQueuedDownloadOrNull(chapterId: Long): Download? {
        return queueState.value.find { it.chapter.id == chapterId }
    }

    fun startDownloadNow(chapterId: Long) {
        downloader.prioritize(chapterId, ::startDownloads)
    }

    /**
     * Reorders the download queue.
     *
     * @param downloads value to set the download queue to
     */
    fun reorderQueue(downloads: List<Download>) {
        downloader.updateQueue(downloads)
    }

    /**
     * Tells the downloader to enqueue the given list of chapters.
     *
     * @param manga the manga of the chapters.
     * @param chapters the list of chapters to enqueue.
     * @param autoStart whether to start the downloader after enqueing the chapters.
     */
    fun downloadChapters(manga: Manga, chapters: List<Chapter>, autoStart: Boolean = true) {
        downloader.queueChapters(manga, chapters, autoStart)
    }

    /**
     * Tells the downloader to enqueue the given list of downloads at the start of the queue.
     *
     * @param downloads the list of downloads to enqueue.
     */
    fun addDownloadsToStartOfQueue(downloads: List<Download>) {
        if (downloads.isEmpty()) return
        queueState.value.toMutableList().apply {
            addAll(0, downloads)
            reorderQueue(this)
        }
        if (!DownloadJob.isRunning(context)) startDownloads()
    }

    /**
     * Builds the page list of a downloaded chapter.
     *
     * @param source the source of the chapter.
     * @param manga the manga of the chapter.
     * @param chapter the downloaded chapter.
     * @return the list of pages from the chapter.
     */
    fun buildPageList(source: Source, manga: Manga, chapter: Chapter): List<Page> {
        val chapterDir = provider.findChapterDir(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            // SY -->
            manga.ogTitle,
            // SY <--
            source,
        )
        return buildPageList(chapterDir)
    }

    internal fun buildPageList(chapterDir: UniFile?): List<Page> {
        val files = chapterDir?.listFiles().orEmpty()
            .filter { it.isFile && ImageUtil.isImage(it.name) { it.openInputStream() } }

        if (files.isEmpty()) {
            throw Exception(context.stringResource(MR.strings.page_list_empty_error))
        }

        return files.sortedBy { it.name }
            .mapIndexed { i, file ->
                Page(i, uri = file.uri).apply { status = Page.State.Ready }
            }
    }

    internal suspend fun lookupChapter(manga: Manga, name: String, scanlator: String?, url: String): OpenLookupResult<UniFile> {
        val before = cache.state.value
        val (source, title) = cache.path(before.index, manga.source, manga.ogTitle, manga.id)
            ?: return OpenLookupResult.Unavailable("Unknown download source")
        return provider.lookup(before, source, title, provider.getValidChapterDirNames(name, scanlator, url))
    }

    /**
     * Returns true if the chapter is downloaded.
     *
     * @param chapterName the name of the chapter to query.
     * @param chapterScanlator scanlator of the chapter to query
     * @param mangaTitle the title of the manga to query.
     * @param sourceId the id of the source of the chapter.
     * @param skipCache retained for compatibility. Use lookupChapter for a physical check.
     */
    fun isChapterDownloaded(
        chapterName: String,
        chapterScanlator: String?,
        chapterUrl: String,
        mangaTitle: String,
        sourceId: Long,
        skipCache: Boolean = false,
    ): Boolean {
        return cache.isChapterDownloaded(chapterName, chapterScanlator, chapterUrl, mangaTitle, sourceId, skipCache)
    }

    /**
     * Returns the amount of downloaded chapters.
     */
    fun getDownloadCount(): Int {
        return cache.getTotalDownloadCount()
    }

    /**
     * Returns the amount of downloaded chapters for a manga.
     *
     * @param manga the manga to check.
     */
    fun getDownloadCount(manga: Manga): Int {
        return cache.getDownloadCount(manga)
    }

    fun cancelQueuedDownloads(downloads: List<Download>) {
        removeFromDownloadQueue(downloads.map { it.chapter })
    }

    /**
     * Deletes the directories of a list of downloaded chapters.
     *
     * @param chapters the list of chapters to delete.
     * @param manga the manga of the chapters.
     * @param source the source of the chapters.
     */
    fun deleteChapters(
        chapters: List<Chapter>,
        manga: Manga,
        source: Source,
        // KMK -->
        /** Ignore categories exclusion */
        ignoreCategoryExclusion: Boolean = false,
        // KMK <--
    ) {
        launchIO {
            val filteredChapters = getChaptersToDelete(
                chapters,
                manga,
                // KMK -->
                ignoreCategoryExclusion,
                // KMK <--
            )
            if (filteredChapters.isEmpty()) {
                return@launchIO
            }

            removeFromDownloadQueue(filteredChapters)

            if (source.isLocal()) {
                provider.findChapterDirs(filteredChapters, manga, source).second.forEach { it.delete() }
                return@launchIO
            }
            deleteMatching(manga, source, provider.chapterAliases(filteredChapters))
        }
    }

    fun deleteManga(manga: Manga, source: Source, removeQueued: Boolean = true) {
        launchIO {
            if (removeQueued) downloader.removeFromQueue(manga)
            val chapters = Injekt.get<GetChaptersByMangaId>().await(manga.id)
            if (source.isLocal()) {
                val (folder, files) = provider.findChapterDirs(chapters, manga, source)
                files.forEach { it.delete() }
                if (folder != null) provider.deleteIfEmpty(folder)
                return@launchIO
            }
            deleteMatching(manga, source, provider.chapterAliases(chapters))
        }
    }

    private suspend fun deleteMatching(
        manga: Manga,
        source: Source,
        selected: Set<String>,
        cleanupAliases: Set<String>? = null,
    ): Int {
        val generation = cache.generation
        val sourceDir = provider.findSourceDir(source) ?: return 0
        val folder = sourceDir.findFile(provider.getMangaDirName(manga.ogTitle)) ?: return 0
        val title = folder.name ?: return 0
        val entries = provider.listing(folder)?.entries ?: return 0
        val orphans = cleanupAliases?.let {
            provider.findUnmatchedChapterDirs(folder, entries, it).toSet()
        }.orEmpty()
        val deleted = mutableSetOf<String>()
        for (entry in entries) {
            if (entry !in orphans && (entry.name !in selected || (!entry.isDirectory && !entry.name.endsWith(".cbz", true)))) continue
            if (provider.child(folder, entry)?.delete() == true) deleted += entry.name
        }

        val sourceName = sourceDir.name ?: provider.getSourceDirName(source)
        if (deleted.isNotEmpty()) cache.removed(sourceName, title, deleted, generation)
        if (queueState.value.any { it.manga.id == manga.id } || !provider.deleteIfEmpty(folder)) return deleted.size
        cache.removedTitle(sourceName, title, generation)
        if (queueState.value.none { provider.getSourceDirName(it.source) == sourceName } && provider.deleteIfEmpty(sourceDir)) {
            cache.removedSource(sourceName, generation)
        }
        return deleted.size + 1
    }

    private fun removeFromDownloadQueue(chapters: List<Chapter>) {
        val wasRunning = downloader.isRunning
        if (wasRunning) {
            downloader.pause()
        }

        downloader.removeFromQueue(chapters)

        if (wasRunning) {
            if (queueState.value.isEmpty()) {
                downloader.stop()
            } else if (queueState.value.isNotEmpty()) {
                downloader.start()
            }
        }
    }

    // SY -->
    /**
     * return the list of all manga folders
     */
    fun getMangaFolders(source: Source): List<UniFile> {
        return provider.findSourceDir(source)?.listFiles()?.toList().orEmpty()
    }

    /**
     * Deletes the directories of chapters that were read or have no match
     *
     * @param allChapters the list of chapters to delete.
     * @param manga the manga of the chapters.
     * @param source the source of the chapters.
     */
    suspend fun cleanupChapters(
        allChapters: List<Chapter>,
        manga: Manga,
        source: Source,
        removeRead: Boolean,
        removeNonFavorite: Boolean,
    ): Int {
        if (allChapters.isEmpty() || source.isLocal() || queueState.value.any { it.manga.id == manga.id }) return 0
        val known = provider.chapterAliases(allChapters)
        val selected = when {
            removeNonFavorite && !manga.favorite -> known
            removeRead -> provider.chapterAliases(allChapters.filter { it.read }) -
                provider.chapterAliases(allChapters.filterNot { it.read })
            else -> emptySet()
        }
        return deleteMatching(manga, source, selected, known)
    }
    // SY <--

    /**
     * Adds a list of chapters to be deleted later.
     *
     * @param chapters the list of chapters to delete.
     * @param manga the manga of the chapters.
     */
    suspend fun enqueueChaptersToDelete(chapters: List<Chapter>, manga: Manga) {
        pendingDeleter.addChapters(getChaptersToDelete(chapters, manga), manga)
    }

    /**
     * Triggers the execution of the deletion of pending chapters.
     */
    fun deletePendingChapters() {
        val pendingChapters = pendingDeleter.getPendingChapters()
        for ((manga, chapters) in pendingChapters) {
            val source = sourceManager.get(manga.source) ?: continue
            deleteChapters(chapters, manga, source)
        }
    }

    /**
     * Renames source download folder
     *
     * @param oldSource the old source.
     * @param newSource the new source.
     */
    suspend fun renameSource(oldSource: Source, newSource: Source) = withContext(Dispatchers.IO + NonCancellable) {
        val expected = cache.generation
        val oldName = provider.getSourceDirName(oldSource)
        val newName = provider.getSourceDirName(newSource)
        if (oldName == newName) return@withContext
        val folder = provider.findSourceDir(oldSource) ?: return@withContext
        if (rename(folder, oldName, newName)) {
            cache.record(IndexDelta.RenameSource(oldSourceDir = oldName, newSourceDir = newName), expected)
        }
    }

    suspend fun renameManga(manga: Manga, newTitle: String) = withContext(Dispatchers.IO + NonCancellable) {
        val expected = cache.generation
        val source = sourceManager.getOrStub(manga.source)
        val folder = provider.findMangaDir(manga.ogTitle, source) ?: return@withContext
        val oldName = folder.name ?: return@withContext
        val newName = provider.getMangaDirName(newTitle)
        if (oldName == newName) return@withContext
        downloader.removeFromQueue(manga)
        if (rename(folder, oldName, newName)) {
            cache.renamedTitle(manga, provider.getSourceDirName(source), oldName, newName, expected)
        }
    }

    private fun rename(folder: UniFile, old: String, new: String): Boolean {
        val parent = folder.parentFile ?: return false
        val caseOnly = old.equals(new, ignoreCase = true)
        if (caseOnly) {
            val temp = new + Downloader.TMP_DIR_SUFFIX
            if (parent.findFile(temp) != null || !folder.renameTo(temp)) return false
        }
        if (parent.findFile(new) == null && folder.renameTo(new)) return true
        if (caseOnly) folder.renameTo(old)
        logcat(LogPriority.ERROR) { "Could not rename download $old to $new" }
        return false
    }

    suspend fun renameChapter(source: Source, manga: Manga, oldChapter: Chapter, newChapter: Chapter) =
        withContext(Dispatchers.IO + NonCancellable) {
            if (source.isLocal()) return@withContext
            val expected = cache.generation
            val oldDownload = provider.findChapterDir(oldChapter.name, oldChapter.scanlator, oldChapter.url, manga.ogTitle, source)
                ?: return@withContext
            val oldName = oldDownload.name ?: return@withContext
            val isArchive = oldDownload.isFile && oldName.endsWith(".cbz", true)
            val newName = provider.getChapterDirName(newChapter.name, newChapter.scanlator, newChapter.url) +
                if (isArchive) ".cbz" else ""
            if (oldName == newName || !rename(oldDownload, oldName, newName)) return@withContext
            val leaf = if (isArchive) {
                IndexedLeaf(newName, LeafKind.ARCHIVE, oldDownload.length())
            } else {
                IndexedLeaf(newName, LeafKind.DIRECTORY)
            }
            cache.record(
                IndexDelta.RenameLeaf(
                    sourceDir = provider.getSourceDirName(source),
                    titleDir = provider.getMangaDirName(manga.ogTitle),
                    oldLeafName = oldName,
                    newLeaf = leaf,
                ),
                expected,
            )
        }

    private suspend fun getChaptersToDelete(
        chapters: List<Chapter>,
        manga: Manga,
        // KMK -->
        /** Ignore categories exclusion */
        ignoreCategoryExclusion: Boolean = false,
        // KMK <--
    ): List<Chapter> {
        // KMK -->
        val filteredCategoryManga = if (ignoreCategoryExclusion) {
            chapters
        } else {
            // KMK <--
            // Retrieve the categories that are set to exclude from being deleted on read
            val categoriesToExclude = downloadPreferences.removeExcludeCategories.get().map(String::toLong).toSet()

            val categoriesForManga = getCategories.await(manga.id)
                .map { it.id }
                .ifEmpty { listOf(0) }
            if (categoriesForManga.intersect(categoriesToExclude).isNotEmpty()) {
                chapters.filterNot { it.read }
            } else {
                chapters
            }
        }

        return if (!downloadPreferences.removeBookmarkedChapters.get() &&
            // KMK -->
            // if manually deleting single chapter then will allow deleting bookmark chapter
            (chapters.size > 1 || !ignoreCategoryExclusion)
            // KMK <--
        ) {
            filteredCategoryManga.filterNot { it.bookmark }
        } else {
            filteredCategoryManga
        }
    }

    fun statusFlow(): Flow<Download> = queueState
        .flatMapLatest { downloads ->
            downloads
                .map { download ->
                    download.statusFlow.drop(1).map { download }
                }
                .merge()
        }
        .onStart {
            emitAll(
                queueState.value.filter { download -> download.status == Download.State.DOWNLOADING }.asFlow(),
            )
        }

    fun progressFlow(): Flow<Download> = queueState
        .flatMapLatest { downloads ->
            downloads
                .map { download ->
                    download.progressFlow.drop(1).map { download }
                }
                .merge()
        }
        .onStart {
            emitAll(
                queueState.value.filter { download -> download.status == Download.State.DOWNLOADING }
                    .asFlow(),
            )
        }
}
