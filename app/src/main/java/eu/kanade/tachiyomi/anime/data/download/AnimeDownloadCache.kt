package eu.kanade.tachiyomi.anime.data.download

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.data.download.index.DownloadIndex
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.download.index.IndexDelta
import eu.kanade.tachiyomi.data.download.index.IndexedLeaf
import eu.kanade.tachiyomi.data.download.index.IndexedTitleDir
import eu.kanade.tachiyomi.data.download.index.LeafKind
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import kotlinx.coroutines.flow.map
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.core.common.storage.extension
import tachiyomi.source.local.entries.anime.LocalAnimeSource

/** The coordinator owns both persistence and root changes. Reads never wait for restoration. */
class AnimeDownloadCache(
    private val provider: AnimeDownloadProvider,
    private val sources: AnimeSourceManager,
    private val coordinator: DownloadIndexCoordinator,
) {
    private val media = DownloadMedia.ANIME
    val state = coordinator.state(media)
    val changes = state.map { Unit }

    init {
        coordinator.restore(media)
    }

    fun invalidate() {
        coordinator.reindex(media)
    }

    fun invalidateCache() = invalidate()

    private fun DownloadIndex.sourceName(sourceId: Long): String =
        sourceAliases[sourceId] ?: provider.getSourceDirName(this@AnimeDownloadCache.sources.getOrStub(sourceId))

    internal fun path(index: DownloadIndex, anime: Anime): Pair<String, String> {
        val alias = index.ownerAliases[anime.id]
        if (alias != null && index.sources[alias.first]?.titles?.containsKey(alias.second) == true) return alias
        val name = index.sourceName(anime.source)
        val source = index.findSource(name)
        val title = provider.getAnimeDirName(anime.ogTitle)
        return (source?.dirName ?: name) to (source?.findTitle(title)?.dirName ?: title)
    }

    private fun title(anime: Anime): IndexedTitleDir? {
        val index = coordinator.snapshot(media)
        val (source, title) = path(index, anime)
        return index.sources[source]?.titles?.get(title)
    }

    fun isEpisodeDownloaded(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        sourceId: Long,
        skipCache: Boolean = false,
    ): Boolean {
        if (sourceId == LocalAnimeSource.ID) return true
        if (skipCache) {
            val source = sources.getOrStub(sourceId)
            return provider.findEpisodeDir(episodeName, episodeScanlator, animeTitle, source)?.videoFile() != null
        }
        val index = coordinator.snapshot(media)
        return index.isLeafPresent(
            index.sourceName(sourceId),
            provider.getAnimeDirName(animeTitle),
            provider.getValidEpisodeDirNames(episodeName, episodeScanlator),
        )
    }

    fun getDownloadedEpisodes(anime: Anime): Set<String> = title(anime)?.leaves?.keys.orEmpty()

    fun getDownloadCount(anime: Anime) = getDownloadedEpisodes(anime).size

    fun getTotalDownloadCount() = coordinator.snapshot(media).getTotalCount()

    fun getTotalDownloadSize() = coordinator.snapshot(media).getTotalSize()

    fun getDownloadSize(anime: Anime? = null) = if (anime == null) getTotalDownloadSize() else title(anime)?.size() ?: 0L

    suspend fun addEpisode(
        sourceDir: String,
        animeDir: String,
        episodeDir: String,
        sizeBytes: Long,
        documentId: String? = null,
        sourceId: Long? = null,
        animeId: Long? = null,
        generation: Long = state.value.rootGeneration,
    ) = coordinator.applyDelta(
        media,
        IndexDelta.AddLeaf(
            sourceDir = sourceDir,
            titleDir = animeDir,
            leaf = IndexedLeaf(episodeDir, LeafKind.VIDEO, sizeBytes, documentId),
            sourceId = sourceId,
            ownerId = animeId,
        ),
        generation,
    )

    suspend fun removeEpisodes(
        sourceDir: String,
        animeDir: String,
        episodeDirs: Collection<String>,
        generation: Long = state.value.rootGeneration,
    ) = coordinator.applyDelta(
        media,
        IndexDelta.RemoveLeaves(sourceDir = sourceDir, titleDir = animeDir, leafNames = episodeDirs),
        generation,
    )

    suspend fun removeAnime(sourceDir: String, animeDir: String, generation: Long = state.value.rootGeneration) =
        coordinator.applyDelta(media, IndexDelta.RemoveTitle(sourceDir = sourceDir, titleDir = animeDir), generation)

    suspend fun renameSource(oldSourceDir: String, newSourceDir: String, generation: Long = state.value.rootGeneration) =
        coordinator.applyDelta(media, IndexDelta.RenameSource(oldSourceDir = oldSourceDir, newSourceDir = newSourceDir), generation)

    suspend fun renameAnime(
        sourceDir: String,
        oldAnimeDir: String,
        newAnimeDir: String,
        animeId: Long? = null,
        generation: Long = state.value.rootGeneration,
    ) = coordinator.applyDelta(
        media,
        IndexDelta.RenameTitle(sourceDir = sourceDir, oldTitleDir = oldAnimeDir, newTitleDir = newAnimeDir, ownerId = animeId),
        generation,
    )

    suspend fun renameEpisode(
        sourceDir: String,
        animeDir: String,
        oldEpisodeDir: String,
        newEpisodeDir: String,
        generation: Long = state.value.rootGeneration,
        sizeBytes: Long = -1L,
    ): Boolean {
        val old = coordinator.snapshot(media).getTitleLeaves(sourceDir, animeDir)[oldEpisodeDir]
        return coordinator.applyDelta(
            media,
            IndexDelta.RenameLeaf(
                sourceDir = sourceDir,
                titleDir = animeDir,
                oldLeafName = oldEpisodeDir,
                newLeaf = IndexedLeaf(newEpisodeDir, LeafKind.VIDEO, old?.sizeBytes ?: sizeBytes),
            ),
            generation,
        )
    }

    suspend fun evictMissingEpisode(
        rootGeneration: Long,
        revision: Long,
        sourceDir: String,
        animeDir: String,
        episodeDir: String,
    ): Boolean {
        val leaf = coordinator.snapshot(media).sources[sourceDir]?.titles?.get(animeDir)?.leaves?.get(episodeDir) ?: return false
        return coordinator.evictIfMissing(media, OpenLookupResult.ConfirmedMissing(rootGeneration, revision, sourceDir, animeDir, leaf))
    }
}

internal fun UniFile.videoFile(): UniFile? = listFiles().orEmpty().firstOrNull {
    it.isFile && it.extension?.lowercase() in VIDEO_EXTENSIONS && it.length() > 0
}

internal val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "avi", "mov", "flv", "m4v", "wmv", "ts")
