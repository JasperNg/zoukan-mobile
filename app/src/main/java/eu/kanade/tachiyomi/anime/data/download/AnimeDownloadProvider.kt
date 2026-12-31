package eu.kanade.tachiyomi.anime.data.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.data.download.index.AndroidDirectoryLister
import eu.kanade.tachiyomi.data.download.index.DirectoryEntry
import eu.kanade.tachiyomi.data.download.index.DirectoryLister
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import eu.kanade.tachiyomi.data.download.index.IndexedLeaf
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.net.URI

// Source IDs can share a physical directory. Only serialize file mutations and publication, never a network transfer.
private val mutationLocks = Array(64) { Mutex() }

internal fun AnimeDownloadProvider.mutationLock(source: AnimeSource): Mutex =
    mutationLocks[getSourceDirName(source).lowercase().hashCode().mod(mutationLocks.size)]

/**
 * This class is used to provide the directories where the downloads should be saved.
 * It uses the following path scheme: /<root downloads dir>/<source name>/<anime>/<episode>
 *
 * @param context the application context.
 */
class AnimeDownloadProvider(
    private val context: Context,
    private val storageManager: AnimeStorageManager = Injekt.get(),
    private val directoryLister: DirectoryLister? = null,
) {

    private val lister by lazy { directoryLister ?: AndroidDirectoryLister(context.contentResolver) }

    internal val downloadsDir: UniFile?
        get() = storageManager.getDownloadsDirectory()

    /**
     * Returns the download directory for an anime. For internal use only.
     *
     * @param animeTitle the title of the anime to query.
     * @param source the source of the anime.
     */
    internal fun getAnimeDir(animeTitle: String, source: AnimeSource): UniFile {
        val root = storageManager.createDownloadsDirectory()
        DiskUtil.createNoMediaFile(root, context)
        return root?.createDirectory(getSourceDirName(source))
            ?.createDirectory(getAnimeDirName(animeTitle)) ?: run {
            logcat(LogPriority.ERROR) { "Invalid download directory" }
            throw IOException(
                context.stringResource(
                    MR.strings.invalid_location,
                    root?.displayablePath ?: "",
                ),
            )
        }
    }

    /**
     * Returns the download directory for a source if it exists.
     *
     * @param source the source to query.
     */
    fun findSourceDir(source: AnimeSource): UniFile? {
        return downloadsDir?.findFile(getSourceDirName(source))
    }

    /**
     * Returns the download directory for an anime if it exists.
     *
     * @param animeTitle the title of the anime to query.
     * @param source the source of the anime.
     */
    fun findAnimeDir(animeTitle: String, source: AnimeSource): UniFile? {
        val sourceDir = findSourceDir(source)
        return sourceDir?.findFile(getAnimeDirName(animeTitle))
    }

    /**
     * Returns the download directory for an episode if it exists.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     * @param animeTitle the title of the anime to query.
     * @param source the source of the episode.
     */
    fun findEpisodeDir(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        source: AnimeSource,
    ): UniFile? {
        val animeDir = findAnimeDir(animeTitle, source)
        return getValidEpisodeDirNames(episodeName, episodeScanlator).asSequence()
            .mapNotNull { animeDir?.findFile(it) }
            .firstOrNull()
    }

    /**
     * Returns a list of downloaded directories for the episodes that exist.
     *
     * @param episodes the episodes to query.
     * @param anime the anime of the episode.
     * @param source the source of the episode.
     */
    fun findEpisodeDirs(episodes: List<Episode>, anime: Anime, source: AnimeSource): Pair<UniFile?, List<UniFile>> {
        val animeDir = findAnimeDir(anime.ogTitle, source) ?: return null to emptyList()
        return animeDir to episodes.mapNotNull { episode ->
            getValidEpisodeDirNames(episode.name, episode.scanlator).asSequence()
                .mapNotNull { animeDir.findFile(it) }
                .firstOrNull()
        }
    }

    /**
     * Returns the download directory name for a source.
     *
     * @param source the source to query.
     */
    fun getSourceDirName(source: AnimeSource): String {
        return DiskUtil.buildValidFilename(source.toString())
    }

    /**
     * Returns the download directory name for an anime.
     *
     * @param animeTitle the title of the anime to query.
     */
    fun getAnimeDirName(animeTitle: String): String {
        return DiskUtil.buildValidFilename(animeTitle)
    }

    /**
     * Returns the episode directory name for an episode.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    fun getEpisodeDirName(episodeName: String, episodeScanlator: String?): String {
        val newEpisodeName = sanitizeEpisodeName(episodeName)
        return DiskUtil.buildValidFilename(
            when {
                !episodeScanlator.isNullOrBlank() -> "${episodeScanlator}_$newEpisodeName"
                else -> newEpisodeName
            },
        )
    }

    /**
     * Return the new name for the episode (in case it's empty or blank)
     *
     * @param episodeName the name of the episode
     */
    private fun sanitizeEpisodeName(episodeName: String): String {
        return episodeName.ifBlank {
            "Episode"
        }
    }

    /**
     * Returns the episode directory name for an episode.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    fun getOldEpisodeDirName(episodeName: String, episodeScanlator: String?): String {
        return DiskUtil.buildValidFilename(
            when {
                episodeScanlator != null -> "${episodeScanlator}_$episodeName"
                else -> episodeName
            },
        )
    }

    fun isEpisodeDirNameChanged(oldEpisode: Episode, newEpisode: Episode): Boolean {
        return getEpisodeDirName(oldEpisode.name, oldEpisode.scanlator) !=
            getEpisodeDirName(newEpisode.name, newEpisode.scanlator)
    }

    /**
     * Returns valid downloaded episode directory names.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    fun getValidEpisodeDirNames(episodeName: String, episodeScanlator: String?): List<String> {
        val episodeDirName = getEpisodeDirName(episodeName, episodeScanlator)
        val oldEpisodeDirName = getOldEpisodeDirName(episodeName, episodeScanlator)
        return listOf(episodeDirName, oldEpisodeDirName).distinct()
    }

    /** Only complete listings can prove absence. UniFile.findFile can also return null on access errors. */
    internal suspend fun openEpisode(
        state: DownloadIndexState,
        sourceDir: String,
        animeDir: String,
        names: List<String>,
        indexed: IndexedLeaf?,
    ): OpenLookupResult<String> {
        val root = state.rootUri
        suspend fun children(id: String?): List<DirectoryEntry> {
            val listing = lister.list(root, id)
            if (listing == null || !listing.complete) throw IOException("Incomplete download listing")
            return listing.entries
        }

        suspend fun directory(id: String?, name: String): DirectoryEntry? {
            val entries = children(id)
            val matches = entries.filter { it.name == name }.ifEmpty { entries.filter { it.name.equals(name, true) } }
            if (matches.isEmpty()) return null
            return matches.single().also { check(it.isDirectory) }
        }

        fun missing() = indexed?.let {
            OpenLookupResult.ConfirmedMissing(state.rootGeneration, state.revision, sourceDir, animeDir, it)
        } ?: OpenLookupResult.Unavailable("Episode not indexed")

        try {
            val downloads = directory(null, "anime-downloads") ?: return OpenLookupResult.Unavailable("Download root unavailable")
            val source = directory(downloads.documentId, sourceDir) ?: return missing()
            val title = directory(source.documentId, animeDir) ?: return missing()
            val episodes = children(title.documentId)
            val candidates = (listOfNotNull(indexed?.name) + names).distinct()
            val visited = mutableSetOf<String>()
            var invalid = false
            for (name in candidates) {
                val matches = episodes.filter { it.name == name }.ifEmpty { episodes.filter { it.name.equals(name, true) } }
                if (matches.isEmpty()) continue
                val episode = matches.single()
                check(episode.isDirectory)
                if (!visited.add(episode.documentId)) continue
                for (file in children(episode.documentId)) {
                    if (file.isDirectory || file.name.substringAfterLast('.', "").lowercase() !in VIDEO_EXTENSIONS) continue
                    val size = lister.videoSize(root, file)
                    if (size != null && size <= 0) {
                        invalid = true
                        continue
                    }
                    val uri = if (root.startsWith("file:")) {
                        File(File(URI(root)), file.documentId).toURI().toASCIIString()
                    } else {
                        DocumentsContract.buildDocumentUriUsingTree(Uri.parse(root), file.documentId).toString()
                    }
                    return OpenLookupResult.Found(uri)
                }
            }
            return if (invalid) OpenLookupResult.Unavailable("Unreadable video") else missing()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return OpenLookupResult.Unavailable("Could not verify download")
        }
    }

    internal fun renameSource(oldSource: AnimeSource, newSource: AnimeSource): Boolean =
        findSourceDir(oldSource)?.moveTo(getSourceDirName(newSource)) == true

    internal fun renameAnime(source: AnimeSource, anime: Anime, newTitle: String): Boolean =
        findAnimeDir(anime.ogTitle, source)?.moveTo(getAnimeDirName(newTitle)) == true

    internal fun renameEpisode(source: AnimeSource, anime: Anime, oldEpisode: Episode, newEpisode: Episode): Pair<String, Long>? {
        if (!isEpisodeDirNameChanged(oldEpisode, newEpisode)) return null
        val old = findEpisodeDir(oldEpisode.name, oldEpisode.scanlator, anime.ogTitle, source) ?: return null
        val previous = old.name ?: return null
        val size = old.videoFile()?.length() ?: return null
        return if (old.moveTo(getEpisodeDirName(newEpisode.name, newEpisode.scanlator))) previous to size else null
    }

    private fun UniFile.moveTo(destination: String): Boolean {
        val previous = name ?: return false
        if (previous == destination || !isDirectory) return false
        val parent = parentFile ?: return false
        if (!previous.equals(destination, ignoreCase = true)) {
            return parent.findFile(destination) == null && renameTo(destination)
        }
        // A case-insensitive provider may return the source for both spellings.
        val temporary = ".anime-${java.util.UUID.randomUUID()}.tmp"
        if (parent.findFile(temporary) != null || !renameTo(temporary)) return false
        if (parent.findFile(destination) == null && renameTo(destination)) return true
        if (!renameTo(previous)) logcat(LogPriority.WARN) { "Could not roll back anime directory rename" }
        return false
    }
}
