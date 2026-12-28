package eu.kanade.tachiyomi.data.backup.create.creators

import android.content.Context
import android.content.pm.PackageManager
import eu.kanade.tachiyomi.data.backup.AnimeBackupData
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeHistory
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeSource
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeTracking
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtension
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.backupFeedMapper
import eu.kanade.tachiyomi.data.backup.models.backupMergedMangaReferenceMapper
import eu.kanade.tachiyomi.data.backup.models.backupSavedSearchMapper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.Anime_sync
import tachiyomi.anime.data.Animes
import tachiyomi.anime.data.Episodes
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import java.io.File

internal class AnimeBackupCreator(
    private val db: AnimeDatabase,
    private val edits: CustomMangaRepository,
) {
    suspend fun appendTo(backup: Backup, options: BackupOptions): Backup {
        val coroutineContext = currentCoroutineContext()
        return db.transactionWithResult {
            val entries = if (options.libraryEntries) {
                selectedAnime(options).map {
                    coroutineContext.ensureActive()
                    it.toBackupAnime(options)
                }
            } else {
                emptyList()
            }
            val searches = if (options.savedSearchesFeeds) {
                db.saved_searchQueries.selectAll(backupSavedSearchMapper).executeAsList()
            } else {
                emptyList()
            }
            val feeds = if (options.savedSearchesFeeds) {
                db.feed_saved_searchQueries.selectAllFeedWithSavedSearch(backupFeedMapper).executeAsList()
            } else {
                emptyList()
            }
            val sourceIds = entries.mapTo(linkedSetOf()) { it.source }
            searches.mapTo(sourceIds) { it.source }
            feeds.mapTo(sourceIds) { it.source }
            val sourceManager = AnimeBackupData.sourceManager
            val sources = sourceIds.map { id ->
                val name = sourceManager?.get(id)?.name ?: db.sourcesQueries.findOne(id).executeAsOneOrNull()?.name
                BackupAnimeSource(name ?: id.toString(), id)
            }
            backup.copy(
                backupAnime = entries,
                backupAnimeSources = sources,
                backupAnimeCategories = if (options.categories) {
                    db.categoriesQueries.getCategories().executeAsList().filter { it.id > 0 }.map {
                        BackupCategory(it.name, it.order, it.id, it.flags, it.hidden != 0L)
                    }
                } else {
                    emptyList()
                },
                backupAnimeExtensionStores = if (options.extensionStores) {
                    db.anime_extension_storeQueries.getAll(::BackupExtensionStore).executeAsList()
                } else {
                    emptyList()
                },
                backupCustomButton = if (options.customButtons) {
                    db.custom_buttonsQueries.findAll().executeAsList().map {
                        BackupCustomButtons(it.name, it.isFavorite, it.sortIndex, it.content, it.longPressContent, it.onStartup)
                    }
                } else {
                    emptyList()
                },
                backupAnimeSavedSearches = searches,
                backupAnimeFeeds = feeds,
            )
        }
    }

    private fun selectedAnime(options: BackupOptions): Collection<Animes> {
        val selected = db.animesQueries.getFavorites().executeAsList().associateByTo(linkedMapOf()) { it._id }
        if (options.readEntries) {
            db.animesQueries.getSeenAnimeNotInLibrary().executeAsList().associateByTo(selected) { it._id }
        }
        db.mergedQueries.selectAllMergedAnimes().executeAsList().associateByTo(selected) { it._id }

        // A watched season may not itself be a favorite. Include both sides of the relationship.
        val missingParents = selected.values.mapNotNull { it.parent_id }.toSet() - selected.keys
        missingParents.forEach { id ->
            db.animesQueries.getAnimeById(id).executeAsOneOrNull()?.let { selected[id] = it }
        }
        selected.keys.chunked(800).forEach { ids ->
            db.animesQueries.getChildrenByParentIds(ids).executeAsList().associateByTo(selected) { it._id }
        }
        return selected.values
    }

    private fun Animes.toBackupAnime(options: BackupOptions): BackupAnime {
        val custom = if (options.customInfo) edits.get(_id) else null
        val episodes = if (options.chapters || options.history) {
            db.episodesQueries.getEpisodesByAnimeId(_id, 0, 0, 0).executeAsList()
        } else {
            emptyList()
        }
        val history = if (options.history) {
            val urls = episodes.associate { it._id to it.url }
            db.historyQueries.getHistoryByAnimeId(_id).executeAsList().mapNotNull {
                val url = urls[it.episode_id] ?: return@mapNotNull null
                BackupAnimeHistory(url, it.last_seen?.time ?: 0, it.time_watch)
            }
        } else {
            emptyList()
        }
        return BackupAnime(
            source = source,
            url = url,
            title = title,
            artist = artist,
            author = author,
            description = description,
            genre = genre.orEmpty(),
            status = status.toInt(),
            thumbnailUrl = thumbnail_url,
            dateAdded = date_added,
            favorite = favorite,
            viewer_flags = viewer.toInt(),
            episodeFlags = episode_flags.toInt(),
            updateStrategy = update_strategy,
            lastModifiedAt = last_modified_at,
            favoriteModifiedAt = favorite_modified_at,
            version = version,
            notes = notes,
            initialized = initialized,
            backgroundUrl = background_url,
            id = _id,
            parentId = parent_id,
            seasonFlags = season_flags,
            seasonNumber = season_number,
            seasonSourceOrder = season_source_order,
            fetchType = fetch_type,
            customTitle = custom?.title,
            customArtist = custom?.artist,
            customAuthor = custom?.author,
            customDescription = custom?.description,
            customGenre = custom?.genre,
            customStatus = custom?.status?.toInt() ?: 0,
            customThumbnailUrl = custom?.thumbnailUrl,
            excludedScanlators = db.excluded_scanlatorsQueries.getExcludedScanlatorsByAnimeId(_id).executeAsList(),
            mergedMangaReferences = db.mergedQueries.selectByMergeId(_id, backupMergedMangaReferenceMapper).executeAsList(),
            episodes = if (options.chapters) episodes.map(Episodes::toBackupEpisode) else emptyList(),
            history = history,
            categories = if (options.categories) {
                db.categoriesQueries.getCategoriesByAnimeId(_id).executeAsList().map { it.order }
            } else {
                emptyList()
            },
            tracking = if (options.tracking) {
                db.anime_syncQueries.getTracksByAnimeId(_id).executeAsList().map(Anime_sync::toBackupTrack)
            } else {
                emptyList()
            },
        )
    }
}

private fun Episodes.toBackupEpisode() = BackupEpisode(
    url = url,
    name = name,
    scanlator = scanlator,
    seen = seen,
    bookmark = bookmark,
    fillermark = fillermark,
    lastSecondSeen = last_second_seen,
    totalSeconds = total_seconds,
    dateFetch = date_fetch,
    dateUpload = date_upload,
    episodeNumber = episode_number.toFloat(),
    sourceOrder = source_order,
    lastModifiedAt = last_modified_at,
    version = version,
    summary = summary,
    previewUrl = preview_url,
)

private fun Anime_sync.toBackupTrack() = BackupAnimeTracking(
    syncId = sync_id.toInt(),
    libraryId = library_id ?: 0L,
    mediaId = remote_id,
    trackingUrl = remote_url,
    title = title,
    lastEpisodeSeen = last_episode_seen.toFloat(),
    totalEpisodes = total_episodes.toInt(),
    score = score.toFloat(),
    status = status.toInt(),
    startedWatchingDate = start_date,
    finishedWatchingDate = finish_date,
    private = private_,
)

// Only include installed anime packages when explicitly requested. Restoring a library never installs code.
@Suppress("DEPRECATION")
internal fun Context.animeExtensionPackages(): List<BackupExtension> =
    packageManager.getInstalledPackages(PackageManager.GET_CONFIGURATIONS)
        .filter { info -> info.reqFeatures.orEmpty().any { it.name == "tachiyomi.animeextension" } }
        .mapNotNull { info ->
            val path = info.applicationInfo?.publicSourceDir ?: return@mapNotNull null
            BackupExtension(info.packageName, File(path).readBytes())
        }
