package eu.kanade.tachiyomi.anime.data.download

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.download.service.DownloadPreferences
import tachiyomi.core.common.storage.extension
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import java.util.concurrent.TimeUnit

/** Index only titles that have been queried. Never walk the entire library at startup. */
class AnimeDownloadCache(
    private val provider: AnimeDownloadProvider,
    private val sources: AnimeSourceManager,
    private val preferences: DownloadPreferences,
    scope: CoroutineScope,
) {
    private data class Entry(val timestamp: Long, val names: Set<String>)

    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var generation = 0L
    private var nameCount = 0

    init {
        scope.launch { provider.storageChanges.collect { invalidateCache() } }
    }

    fun invalidateCache() = synchronized(cache) {
        generation += 1
        cache.clear()
        nameCount = 0
    }

    private fun names(title: String, source: AnimeSource): Set<String> {
        // Never open the SAF tree for every episode on a cache hit. Changing roots clears the index.
        val key = "${source.id}/${provider.getSourceDirName(source)}/${provider.getAnimeDirName(title)}"
        val now = System.nanoTime()
        val ttl = TimeUnit.HOURS.toNanos(preferences.downloadCacheRenewInterval().get().toLong())
        val before = synchronized(cache) {
            cache[key]?.let { if (now - it.timestamp < ttl) return it.names }
            generation
        }
        // DocumentProvider calls can block. Keep the lock free for other sources and cache hits.
        val names = provider.findAnimeDir(title, source)?.episodeDirectories().orEmpty()
            .filter { it.videoFile() != null }
            .mapNotNullTo(hashSetOf()) { it.name }
        synchronized(cache) {
            if (before != generation) return names
            cache.remove(key)?.let { nameCount -= it.names.size }
            if (names.size > MAX_NAMES) return names
            nameCount += names.size
            cache[key] = Entry(now, names)
            while (cache.size > MAX_TITLES || nameCount > MAX_NAMES) {
                val first = cache.entries.iterator()
                nameCount -= first.next().value.names.size
                first.remove()
            }
        }
        return names
    }

    fun isEpisodeDownloaded(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        sourceId: Long,
        skipCache: Boolean = false,
    ): Boolean {
        if (sourceId == LocalAnimeSource.ID) return true
        val source = sources.getOrStub(sourceId)
        if (skipCache) {
            return provider.findEpisodeDir(episodeName, episodeScanlator, animeTitle, source)?.videoFile() != null
        }
        val entries = names(animeTitle, source)
        return provider.getValidEpisodeDirNames(episodeName, episodeScanlator).any { it in entries }
    }

    fun getDownloadCount(anime: Anime): Int = names(anime.ogTitle, sources.getOrStub(anime.source)).size

    fun getTotalDownloadCount(): Int = animeDirectories().sumOf { dir ->
        dir.episodeDirectories().count { it.videoFile() != null }
    }

    fun getDownloadSize(anime: Anime? = null): Long {
        val directories = if (anime == null) {
            animeDirectories()
        } else {
            listOfNotNull(provider.findAnimeDir(anime.ogTitle, sources.getOrStub(anime.source))).asSequence()
        }
        return directories.sumOf { dir -> dir.episodeDirectories().sumOf { it.videoFile()?.length() ?: 0L } }
    }

    private fun animeDirectories() = provider.downloadsDir?.listFiles().orEmpty().asSequence()
        .filter { it.isDirectory }
        .flatMap { it.listFiles().orEmpty().asSequence() }
        .filter { it.isDirectory }

    private fun UniFile.episodeDirectories() = listFiles().orEmpty().asSequence()
        .filter { it.isDirectory && it.name?.endsWith(AnimeDownloader.TMP_DIR_SUFFIX) == false }

    private companion object {
        const val MAX_TITLES = 128
        const val MAX_NAMES = 8192
    }
}

internal fun UniFile.videoFile(): UniFile? = listFiles().orEmpty().firstOrNull {
    it.isFile && it.extension?.lowercase() in VIDEO_EXTENSIONS && it.length() > 0
}

private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "avi", "mov", "flv", "m4v", "wmv", "ts")
