package eu.kanade.tachiyomi.anime.data.download

import eu.kanade.tachiyomi.anime.data.download.model.AnimeDownload
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.flow.first
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.chapter.repository.ChapterRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.core.common.preference.Preference

/** Persist queue order, never short-lived playback URLs or source headers. */
class AnimeDownloadStore(
    preferences: AnimePreferenceStore,
    private val sources: AnimeSourceManager,
    private val animeRepository: MangaRepository,
    private val episodes: ChapterRepository,
) {
    private val queue = preferences.getString(Preference.appStateKey("active_downloads"))

    fun save(downloads: List<AnimeDownload>) {
        queue.set(downloads.joinToString(",") { it.episode.id.toString() + if (it.changeDownloader) ":ffmpeg" else "" })
    }

    fun clear() = queue.delete()

    suspend fun restore(): List<AnimeDownload> {
        val ids = queue.get().split(',').mapNotNull { raw ->
            raw.substringBefore(':').toLongOrNull()?.let { it to raw.endsWith(":ffmpeg") }
        }.distinctBy { it.first }
        if (ids.isEmpty()) return emptyList()
        sources.isInitialized.first { it }
        val titles = mutableMapOf<Long, Anime>()
        return ids.mapNotNull { (id, remux) ->
            val episode = episodes.getChapterById(id) ?: return@mapNotNull null
            val anime = titles.getOrPut(episode.animeId) { animeRepository.getMangaById(episode.animeId) }
            val source = sources.get(anime.source) as? AnimeHttpSource ?: return@mapNotNull null
            AnimeDownload(source, anime, episode, changeDownloader = remux).apply { status = AnimeDownload.State.QUEUE }
        }
    }
}
