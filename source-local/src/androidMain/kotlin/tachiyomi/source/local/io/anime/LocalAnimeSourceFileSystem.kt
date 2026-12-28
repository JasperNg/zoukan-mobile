package tachiyomi.source.local.io.anime

import com.hippo.unifile.UniFile
import tachiyomi.domain.storage.service.StorageManager

actual class LocalAnimeSourceFileSystem(
    private val storageManager: StorageManager,
) {
    // Keep Aniyomi's localanime directory beside Komikku's local manga directory.
    actual fun getBaseDirectory(): UniFile? =
        storageManager.getLocalSourceDirectory()?.parentFile?.createDirectory("localanime")

    actual fun getFilesInBaseDirectory(): List<UniFile> = getBaseDirectory()?.listFiles().orEmpty().toList()

    actual fun getAnimeDirectory(name: String): UniFile? = resolve(name)?.takeIf { it.isDirectory }

    actual fun getFilesInAnimeDirectory(name: String): List<UniFile> =
        getAnimeDirectory(name)?.listFiles().orEmpty().toList()

    actual fun getEpisodeFile(url: String): UniFile? = resolve(url)?.takeIf(AnimeFormat::isSupported)

    private fun resolve(path: String): UniFile? {
        // UniFile.findFile only resolves one child at a time on document providers.
        var current = getBaseDirectory() ?: return null
        for (part in path.split('/')) {
            if (part.isEmpty() || part == "." || part == ".." || '\\' in part) return null
            current = current.findFile(part) ?: return null
        }
        return current
    }
}
