package tachiyomi.anime.data.manga

import kotlinx.coroutines.flow.Flow
import logcat.LogPriority
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.manga.model.Manga
import tachiyomi.anime.domain.manga.model.MergeMangaSettingsUpdate
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.anime.domain.manga.repository.AnimeDownloadOwner
import tachiyomi.anime.domain.manga.repository.MangaMergeRepository
import tachiyomi.core.common.util.system.logcat

class MangaMergeRepositoryImpl(
    private val handler: AnimeDatabaseHandler,
) : MangaMergeRepository {

    override suspend fun getMergedManga(): List<Manga> {
        return handler.awaitList { mergedQueries.selectAllMergedAnimes(MangaMapper::mapManga) }
    }

    override suspend fun subscribeMergedManga(): Flow<List<Manga>> {
        return handler.subscribeToList { mergedQueries.selectAllMergedAnimes(MangaMapper::mapManga) }
    }

    override suspend fun getMergedMangaById(id: Long): List<Manga> {
        return handler.awaitList { mergedQueries.selectMergedAnimesById(id, MangaMapper::mapManga) }
    }

    override suspend fun getMergedDownloadOwnersByMergeIds(
        mergeIds: Collection<Long>,
    ): Map<Long, List<AnimeDownloadOwner>> {
        return mergeIds.distinct().chunked(DOWNLOAD_OWNER_BATCH_SIZE).flatMap { ids ->
            handler.awaitList {
                mergedQueries.getMergedDownloadOwnersByMergeIds(ids) { mergeId, id, source, title ->
                    mergeId to AnimeDownloadOwner(id, source, title)
                }
            }
        }.groupBy({ it.first }, { it.second })
    }

    override suspend fun subscribeMergedMangaById(id: Long): Flow<List<Manga>> {
        return handler.subscribeToList { mergedQueries.selectMergedAnimesById(id, MangaMapper::mapManga) }
    }

    override suspend fun getReferencesById(id: Long): List<MergedMangaReference> {
        return handler.awaitList { mergedQueries.selectByMergeId(id, MergedMangaMapper::map) }
    }

    override suspend fun subscribeReferencesById(id: Long): Flow<List<MergedMangaReference>> {
        return handler.subscribeToList { mergedQueries.selectByMergeId(id, MergedMangaMapper::map) }
    }

    override suspend fun updateSettings(update: MergeMangaSettingsUpdate): Boolean {
        return try {
            partialUpdate(update)
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            false
        }
    }

    override suspend fun updateAllSettings(values: List<MergeMangaSettingsUpdate>): Boolean {
        return try {
            partialUpdate(*values.toTypedArray())
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            false
        }
    }

    private suspend fun partialUpdate(vararg values: MergeMangaSettingsUpdate) {
        handler.await(inTransaction = true) {
            values.forEach { value ->
                mergedQueries.updateSettingsById(
                    id = value.id,
                    getEpisodeUpdates = value.getChapterUpdates,
                    downloadEpisodes = value.downloadChapters,
                    infoAnime = value.isInfoManga,
                    episodePriority = value.chapterPriority?.toLong(),
                    episodeSortMode = value.chapterSortMode?.toLong(),
                )
            }
        }
    }

    override suspend fun insert(reference: MergedMangaReference): Long? {
        // last_insert_rowid() must run on the same connection as the insert under WAL.
        return handler.awaitOneOrNullExecutable(inTransaction = true) {
            mergedQueries.insert(
                infoAnime = reference.isInfoManga,
                getEpisodeUpdates = reference.getChapterUpdates,
                episodeSortMode = reference.chapterSortMode.toLong(),
                episodePriority = reference.chapterPriority.toLong(),
                downloadEpisodes = reference.downloadChapters,
                mergeId = reference.mergeId!!,
                mergeUrl = reference.mergeUrl,
                animeId = reference.mangaId,
                animeUrl = reference.mangaUrl,
                animeSource = reference.mangaSourceId,
            )
            mergedQueries.selectLastInsertedRowId()
        }
    }

    override suspend fun insertAll(references: List<MergedMangaReference>) {
        handler.await(true) {
            references.forEach { reference ->
                mergedQueries.insert(
                    infoAnime = reference.isInfoManga,
                    getEpisodeUpdates = reference.getChapterUpdates,
                    episodeSortMode = reference.chapterSortMode.toLong(),
                    episodePriority = reference.chapterPriority.toLong(),
                    downloadEpisodes = reference.downloadChapters,
                    mergeId = reference.mergeId!!,
                    mergeUrl = reference.mergeUrl,
                    animeId = reference.mangaId,
                    animeUrl = reference.mangaUrl,
                    animeSource = reference.mangaSourceId,
                )
            }
        }
    }

    override suspend fun deleteById(id: Long) {
        handler.await {
            mergedQueries.deleteById(id)
        }
    }

    override suspend fun deleteByMergeId(mergeId: Long) {
        handler.await {
            mergedQueries.deleteByMergeId(mergeId)
        }
    }

    override suspend fun getMergeMangaForDownloading(mergeId: Long): List<Manga> {
        return handler.awaitList { mergedQueries.selectMergedAnimesForDownloadingById(mergeId, MangaMapper::mapManga) }
    }
}
