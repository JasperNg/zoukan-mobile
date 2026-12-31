package eu.kanade.tachiyomi.anime.ui.detail

import aniyomi.domain.anime.SeasonAnime
import eu.kanade.domain.anime.interactor.UpdateAnime
import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.animesource.model.FetchType
import exh.source.MERGED_SOURCE_ID
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.service.getEpisodeSort
import tachiyomi.anime.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.anime.domain.manga.interactor.UpdateMangaNotes
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.model.MergedMangaReference
import tachiyomi.core.common.preference.TriState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class AnimeDetailData(
    val anime: Anime,
    val episodes: List<Episode>,
    val seasons: List<SeasonAnime>,
    val children: Map<Long, Anime> = emptyMap(),
    val references: List<MergedMangaReference> = emptyList(),
) {
    val isMerged get() = anime.source == MERGED_SOURCE_ID
    val isSeasons get() = anime.fetchType == FetchType.Seasons
    val empty get() = if (isSeasons) seasons.isEmpty() else episodes.isEmpty()
    val infoAnime get() = children[references.find { it.isInfoManga }?.animeId] ?: anime

    fun owner(episode: Episode): Anime = children[episode.animeId] ?: anime
}

internal data class AnimeDetails(
    val data: AnimeDetailData,
    val sourceName: String,
    val webUrl: String?,
    val episodes: List<Episode>,
    val downloaded: Set<Long>,
    val queue: Map<Long, AnimeDownload>,
    val downloadedOnly: Boolean,
    val listPending: Boolean = false,
) {
    val anime get() = data.anime
    val filtered = downloadedOnly || EpisodeFilter.entries.any { it.state(anime) != TriState.DISABLED }
    val next = episodes.let { if (anime.sortDescending()) it.asReversed() else it }.let { ordered ->
        ordered.firstOrNull { !it.seen && it.lastSecondSeen > 0 } ?: ordered.firstOrNull { !it.seen }
    }
}

internal enum class EpisodeFilter(val mask: Long, val include: Long, val exclude: Long) {
    Unseen(Anime.EPISODE_UNSEEN_MASK, Anime.EPISODE_SHOW_UNSEEN, Anime.EPISODE_SHOW_SEEN),
    Downloaded(Anime.EPISODE_DOWNLOADED_MASK, Anime.EPISODE_SHOW_DOWNLOADED, Anime.EPISODE_SHOW_NOT_DOWNLOADED),
    Bookmarked(Anime.EPISODE_BOOKMARKED_MASK, Anime.EPISODE_SHOW_BOOKMARKED, Anime.EPISODE_SHOW_NOT_BOOKMARKED),
    Filler(Anime.EPISODE_FILLERMARKED_MASK, Anime.EPISODE_SHOW_FILLERMARKED, Anime.EPISODE_SHOW_NOT_FILLERMARKED),
    ;

    fun state(anime: Anime): TriState = when (anime.chapterFlags and mask) {
        include -> TriState.ENABLED_IS
        exclude -> TriState.ENABLED_NOT
        else -> TriState.DISABLED
    }

    fun flag(state: TriState): Long = when (state) {
        TriState.DISABLED -> Anime.SHOW_ALL
        TriState.ENABLED_IS -> include
        TriState.ENABLED_NOT -> exclude
    }
}

internal fun Anime.needsDownloads(downloadedOnly: Boolean) =
    downloadedOnly || EpisodeFilter.Downloaded.state(this) != TriState.DISABLED

internal fun visibleEpisodes(
    anime: Anime,
    episodes: List<Episode>,
    downloaded: Set<Long>,
    downloadedOnly: Boolean,
): List<Episode> {
    val download = if (downloadedOnly) TriState.ENABLED_IS else EpisodeFilter.Downloaded.state(anime)
    val unseen = anime.unreadFilter
    val bookmark = anime.bookmarkedFilter
    val filler = anime.fillermarkedFilter
    return episodes.filter {
        unseen.matches(!it.seen) && bookmark.matches(it.bookmark) && filler.matches(it.fillermark) &&
            download.matches(it.id in downloaded)
    }.sortedWith(getEpisodeSort(anime))
}

private fun TriState.matches(value: Boolean): Boolean = this == TriState.DISABLED || value == (this == TriState.ENABLED_IS)

internal data class AnimeInfoDraft(
    val title: String,
    val author: String,
    val artist: String,
    val description: String,
    val genres: String,
    val thumbnail: String,
    val status: Long,
) : java.io.Serializable {
    constructor(anime: Anime) : this(
        anime.title,
        anime.author.orEmpty(),
        anime.artist.orEmpty(),
        anime.description.orEmpty(),
        anime.genre.orEmpty().joinToString(", "),
        anime.thumbnailUrl.orEmpty(),
        anime.status,
    )

    /** Null means "follow the source", so a later refresh can still update unedited fields. */
    fun overrides(anime: Anime): CustomMangaInfo {
        fun String.changed(original: String?) = trim().takeIf { it.isNotBlank() && it != original?.trim() }
        val tags = genres.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return CustomMangaInfo(
            id = anime.id,
            title = title.changed(anime.ogTitle),
            author = author.changed(anime.ogAuthor),
            artist = artist.changed(anime.ogArtist),
            description = description.changed(anime.ogDescription),
            genre = tags.takeIf { it.isNotEmpty() && it != anime.ogGenre },
            thumbnailUrl = thumbnail.changed(anime.ogThumbnailUrl),
            status = status.takeIf { it != 0L && it != anime.ogStatus },
        )
    }
}

internal class AnimeEdits(
    private val custom: SetCustomMangaInfo = Injekt.get(),
    private val notes: UpdateMangaNotes = Injekt.get(),
    private val update: UpdateAnime = Injekt.get(),
) {
    suspend fun saveInfo(anime: Anime, draft: AnimeInfoDraft?) {
        custom.set(draft?.overrides(anime) ?: CustomMangaInfo(id = anime.id, title = null))
        // Custom info is file-backed. Invalidate observers that captured computed metadata at creation.
        check(update.await(AnimeUpdate(id = anime.id, coverLastModified = System.currentTimeMillis())))
    }

    suspend fun saveNotes(animeId: Long, value: String) {
        check(notes(animeId, value))
    }
}
