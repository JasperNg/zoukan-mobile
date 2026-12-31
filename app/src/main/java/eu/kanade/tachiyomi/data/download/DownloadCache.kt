package eu.kanade.tachiyomi.data.download

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.index.DownloadIndex
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadMedia.MANGA
import eu.kanade.tachiyomi.data.download.index.IndexDelta
import eu.kanade.tachiyomi.data.download.index.IndexReadiness
import eu.kanade.tachiyomi.data.download.index.IndexedLeaf
import eu.kanade.tachiyomi.data.download.index.LeafKind
import eu.kanade.tachiyomi.source.AndroidSourceManager
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Manga naming and ownership adapter. Reading a snapshot never starts storage work. */
class DownloadCache(
    private val provider: DownloadProvider = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val coordinator: DownloadIndexCoordinator = Injekt.get(),
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    internal val state = coordinator.state(MANGA)
    internal val generation get() = state.value.rootGeneration

    val changes = combine(
        state,
        sourceManager.sources,
        (sourceManager as? AndroidSourceManager)?.stubRevision ?: flowOf(0L),
    ) { _, _, _ -> Unit }.shareIn(scope, SharingStarted.Lazily, replay = 1)

    val isInitializing = state.map { it.readiness == IndexReadiness.SCANNING }
        .stateIn(scope, SharingStarted.WhileSubscribed(), false)

    private fun sourceName(id: Long): String? {
        val source = sourceManager.get(id) ?: (sourceManager as? AndroidSourceManager)?.cachedStub(id)
        return source?.let(provider::getSourceDirName)
    }

    internal fun path(index: DownloadIndex, sourceId: Long, title: String, ownerId: Long? = null): Pair<String, String>? {
        val name = provider.getMangaDirName(title)
        val source = sourceName(sourceId) ?: index.sourceAliases[sourceId]
        val directory = source?.let(index::findSource)
        val folder = directory?.findTitle(name)
        if (folder != null) return directory.dirName to folder.dirName
        val alias = ownerId?.let { index.ownerAliases[it] }
        if (alias != null && index.findSource(alias.first)?.findTitle(alias.second) != null) return alias
        val previous = index.sourceAliases[sourceId]?.let(index::findSource)
        val previousTitle = previous?.findTitle(name)
        if (previousTitle != null) return previous.dirName to previousTitle.dirName
        return source?.let { it to name }
    }

    @Suppress("UNUSED_PARAMETER")
    fun isChapterDownloaded(
        chapterName: String,
        chapterScanlator: String?,
        chapterUrl: String,
        mangaTitle: String,
        sourceId: Long,
        skipCache: Boolean,
    ): Boolean {
        val index = coordinator.snapshot(MANGA)
        val (source, title) = path(index, sourceId, mangaTitle) ?: return false
        val folder = index.sources[source]?.titles?.get(title) ?: return false
        return folder.findLeaf(provider.getValidChapterDirNames(chapterName, chapterScanlator, chapterUrl)) != null
    }

    fun getTotalDownloadCount() = coordinator.snapshot(MANGA).getTotalCount(IndexedLeaf::stem)

    fun getDownloadCount(manga: Manga) = getDownloadCount(manga.id, manga.source, manga.ogTitle)

    internal fun getDownloadCount(owner: Long, sourceId: Long, mangaTitle: String): Int {
        val index = coordinator.snapshot(MANGA)
        val (source, title) = path(index, sourceId, mangaTitle, owner) ?: return 0
        return index.getTitleCount(source, title, IndexedLeaf::stem)
    }

    fun getTotalDownloadSize() = coordinator.snapshot(MANGA).getTotalSize()

    fun getDownloadSize(manga: Manga): Long {
        val index = coordinator.snapshot(MANGA)
        val (source, title) = path(index, manga.source, manga.ogTitle, manga.id) ?: return 0
        return index.getTitleSize(source, title)
    }

    internal suspend fun record(delta: IndexDelta, expectedGeneration: Long) {
        try {
            coordinator.applyDelta(MANGA, delta, expectedGeneration)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            // The coordinator publishes FAILED. A journal error cannot undo a physical operation.
            logcat(LogPriority.ERROR, e) { "Could not record a manga download change" }
        }
    }

    suspend fun addChapter(chapterDirName: String, mangaUniFile: UniFile, manga: Manga) {
        val expected = generation
        val file = mangaUniFile.findFile(chapterDirName) ?: mangaUniFile.findFile("$chapterDirName.cbz") ?: return
        val name = file.name ?: return
        val kind = when {
            file.isDirectory -> LeafKind.DIRECTORY
            file.isFile && name.endsWith(".cbz", true) -> LeafKind.ARCHIVE
            else -> return
        }
        val source = mangaUniFile.parentFile?.name ?: sourceName(manga.source) ?: return
        val title = mangaUniFile.name ?: return
        added(manga, source, title, IndexedLeaf(name, kind, if (kind == LeafKind.ARCHIVE) file.length() else -1), expected)
    }

    internal suspend fun added(manga: Manga, source: String, title: String, leaf: IndexedLeaf, expected: Long) =
        record(IndexDelta.AddLeaf(sourceDir = source, titleDir = title, leaf = leaf, sourceId = manga.source, ownerId = manga.id), expected)

    suspend fun removeChapter(chapter: Chapter, manga: Manga) = removeChapters(listOf(chapter), manga)

    suspend fun removeChapters(chapters: List<Chapter>, manga: Manga) = removeFolders(provider.chapterAliases(chapters).toList(), manga)

    suspend fun removeFolders(folders: List<String>, manga: Manga) {
        val before = state.value
        val (source, title) = path(before.index, manga.source, manga.ogTitle, manga.id) ?: return
        removed(source, title, folders, before.rootGeneration)
    }

    internal suspend fun removed(source: String, title: String, names: Collection<String>, expected: Long) =
        record(IndexDelta.RemoveLeaves(sourceDir = source, titleDir = title, leafNames = names), expected)

    suspend fun removeManga(manga: Manga) {
        val before = state.value
        val (source, title) = path(before.index, manga.source, manga.ogTitle, manga.id) ?: return
        removedTitle(source, title, before.rootGeneration)
    }

    internal suspend fun removedTitle(source: String, title: String, expected: Long) =
        record(IndexDelta.RemoveTitle(sourceDir = source, titleDir = title), expected)

    suspend fun removeSource(source: Source) = removedSource(provider.getSourceDirName(source), generation)

    internal suspend fun removedSource(source: String, expected: Long) =
        record(IndexDelta.RemoveSource(sourceDir = source), expected)

    suspend fun renameManga(manga: Manga, mangaUniFile: UniFile, newTitle: String) {
        val source = mangaUniFile.parentFile?.name ?: sourceName(manga.source) ?: return
        renamedTitle(manga, source, provider.getMangaDirName(manga.ogTitle), provider.getMangaDirName(newTitle), generation)
    }

    internal suspend fun renamedTitle(manga: Manga, source: String, old: String, new: String, expected: Long) =
        record(IndexDelta.RenameTitle(sourceDir = source, oldTitleDir = old, newTitleDir = new, ownerId = manga.id), expected)

    fun invalidateCache() {
        coordinator.reindex(MANGA)
    }
}
