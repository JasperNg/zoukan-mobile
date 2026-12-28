package tachiyomi.source.local.entries.anime

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.FetchType
import tachiyomi.source.local.io.anime.AnimeFormat
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem

actual class LocalAnimeFetchTypeManager(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val fileSystem: LocalAnimeSourceFileSystem,
) {
    actual fun find(animeUrl: String): FetchType = find(fileSystem.getFilesInAnimeDirectory(animeUrl))

    internal fun find(files: List<UniFile>, showHiddenFolders: Boolean = false): FetchType = when {
        files.any { !it.name.orEmpty().startsWith('.') && AnimeFormat.isSupported(it) } -> FetchType.Episodes
        files.any { it.isDirectory && (showHiddenFolders || !it.name.orEmpty().startsWith('.')) } -> FetchType.Seasons
        else -> FetchType.Episodes
    }
}
