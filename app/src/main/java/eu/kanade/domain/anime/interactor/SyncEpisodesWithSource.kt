package eu.kanade.domain.anime.interactor

import eu.kanade.domain.anime.model.copyFromSEpisode
import eu.kanade.domain.anime.model.toSAnime
import eu.kanade.domain.anime.service.AnimeEpisodeRecognition
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.data.chapter.ChapterSanitizer.sanitize
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.NoEpisodesException
import tachiyomi.anime.domain.episode.model.toEpisodeUpdate
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.core.common.util.system.logcat
import tachiyomi.source.local.entries.anime.isLocal
import java.time.ZonedDateTime

class SyncEpisodesWithSource(
    private val handler: AnimeDatabaseHandler,
    private val episodes: ChapterRepository,
    private val shouldUpdate: ShouldUpdateDbChapter,
    private val updateAnime: UpdateAnime,
    private val preferences: LibraryPreferences,
    private val renameDownload: suspend (AnimeSource, Anime, Episode, Episode) -> Unit,
) {
    /** Return only new releases, excluding changed URLs, excluded groups and already seen duplicates. */
    suspend fun await(
        rawSourceEpisodes: List<SEpisode>,
        anime: Anime,
        source: AnimeSource,
        manualFetch: Boolean = false,
        fetchWindow: Pair<Long, Long> = 0L to 0L,
    ): List<Episode> {
        if (rawSourceEpisodes.isEmpty() && !source.isLocal()) throw NoEpisodesException()

        val now = ZonedDateTime.now()
        val sourceAnime = anime.toSAnime()
        // Never execute extension code or perform file I/O while holding a SQLite transaction.
        val incoming = rawSourceEpisodes.distinctBy { it.url }.map { raw ->
            val item = SEpisode.create().apply { copyFrom(raw) }
            if (source is AnimeHttpSource) source.prepareNewEpisode(item, sourceAnime)
            val name = item.name.sanitize(anime.ogTitle).ifBlank { item.name }
            val number = AnimeEpisodeRecognition.parseEpisodeNumber(anime.ogTitle, name, item.episode_number.toDouble())
            Episode.create().copyFromSEpisode(item).copy(mangaId = anime.id, name = name, chapterNumber = number)
        }.distinctBy { it.url }

        val markDuplicates = LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_NEW in
            preferences.markDuplicateReadChapterAsRead().get()
        val (changes, additions) = handler.await(inTransaction = true) {
            val changes = reconcile(
                incoming,
                episodes.getChapterByMangaId(anime.id),
                now.toInstant().toEpochMilli(),
                markDuplicates,
            )
            val added = if (changes.new.isEmpty()) emptyList() else episodes.addAll(changes.new)
            // The repository returns an empty list on insert failure. Roll back before deleting any old rows.
            check(added.size == changes.new.size) { "Failed to insert anime episodes" }
            if (changes.updated.isNotEmpty()) {
                episodes.updateAll(changes.updated.map { it.second.toEpisodeUpdate() })
            }
            if (changes.removed.isNotEmpty()) episodes.removeChaptersWithIds(changes.removed)
            updateAnime.recordFetch(anime, now, fetchWindow, manualFetch, changes.hasChanges)
            val excluded = if (added.isEmpty()) {
                emptySet()
            } else {
                excluded_scanlatorsQueries.getExcludedScanlatorsByAnimeId(anime.id).executeAsList().toSet()
            }
            changes to added.filterNot { it.seen || it.scanlator in excluded }
        }
        for ((old, new) in changes.updated) {
            if (source.isLocal() || (old.name == new.name && old.scanlator == new.scanlator)) continue
            try {
                renameDownload(source, anime, old, new)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A revoked SAF grant must not hide new releases after the database commit.
                logcat(LogPriority.WARN, e) { "Could not rename download for episode ${old.id}" }
            }
        }
        return additions
    }

    internal data class Changes(
        val new: List<Episode>,
        val updated: List<Pair<Episode, Episode>>,
        val removed: List<Long>,
    ) {
        val hasChanges get() = new.isNotEmpty() || updated.isNotEmpty() || removed.isNotEmpty()
    }

    internal fun reconcile(
        incoming: List<Episode>,
        existing: List<Episode>,
        now: Long,
        markDuplicates: Boolean,
    ): Changes {
        val byUrl = existing.associateBy { it.url }
        val incomingUrls = incoming.mapTo(hashSetOf()) { it.url }
        val missing = existing.filter { it.url !in incomingUrls }.associateBy { it.id }.toMutableMap()
        val replacements = matchReplacements(incoming, byUrl, missing)
        val seen = existing.filter { it.seen && it.isRecognizedNumber }.mapTo(hashSetOf()) { it.episodeNumber }
        val added = mutableListOf<Episode>()
        val updated = mutableListOf<Pair<Episode, Episode>>()
        var fallbackDate = now
        for ((index, item) in incoming.withIndex()) {
            val entry = item.copy(sourceOrder = index.toLong())
            if (entry.dateUpload > 0) fallbackDate = entry.dateUpload
            // Preserve the row ID (and associated history and playback position) across source URL changes.
            val old = byUrl[entry.url] ?: replacements[entry.url]
            if (old == null) {
                added += entry.copy(
                    dateFetch = now + incoming.size - index,
                    dateUpload = entry.dateUpload.takeIf { it > 0 } ?: fallbackDate,
                    read = markDuplicates && entry.episodeNumber in seen,
                )
            } else {
                val merged = old.copy(
                    url = entry.url,
                    name = entry.name,
                    scanlator = entry.scanlator ?: old.scanlator,
                    chapterNumber = entry.episodeNumber,
                    sourceOrder = entry.sourceOrder,
                    dateUpload = entry.dateUpload.takeIf { it > 0 } ?: old.dateUpload,
                    fillermark = entry.fillermark || old.fillermark,
                    summary = entry.summary ?: old.summary,
                    previewUrl = entry.previewUrl ?: old.previewUrl,
                )
                if (merged.url != old.url || shouldUpdate.await(old, merged)) updated += old to merged
            }
        }
        return Changes(added, updated, missing.keys.toList())
    }

    // Reserve exact release-group matches first. A new dub listed before the old sub must not
    // steal its playback position when the source changes both URLs in the same update.
    private fun matchReplacements(
        incoming: List<Episode>,
        byUrl: Map<String, Episode>,
        missing: MutableMap<Long, Episode>,
    ): Map<String, Episode> {
        if (missing.isEmpty()) return emptyMap()
        val replacements = mutableMapOf<String, Episode>()
        val candidates = missing.values.filter { it.isRecognizedNumber }
            .groupBy { it.episodeNumber to it.scanlator }
            .mapValues { ArrayDeque(it.value) }
        val unmatched = mutableListOf<Episode>()
        for (entry in incoming) {
            if (!entry.isRecognizedNumber || entry.url in byUrl) continue
            val match = candidates[entry.episodeNumber to entry.scanlator]?.removeFirstOrNull()
            if (match == null) {
                unmatched += entry
            } else {
                missing.remove(match.id)
                replacements[entry.url] = match
            }
        }
        // Only infer a group rename when there is one unambiguous pair left for that number.
        val previous = missing.values.groupBy { it.episodeNumber }
        for ((number, items) in unmatched.groupBy { it.episodeNumber }) {
            val entry = items.singleOrNull() ?: continue
            val match = previous[number]?.singleOrNull() ?: continue
            missing.remove(match.id)
            replacements[entry.url] = match
        }
        return replacements
    }
}
