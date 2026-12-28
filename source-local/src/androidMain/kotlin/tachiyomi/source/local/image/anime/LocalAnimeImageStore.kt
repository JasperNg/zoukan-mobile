package tachiyomi.source.local.image.anime

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.storage.DiskUtil
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import java.io.InputStream

internal fun List<UniFile>.findImage(stem: String): UniFile? = firstOrNull { file ->
    file.nameWithoutExtension.equals(stem, ignoreCase = true) && file.isImage()
}

internal fun List<UniFile>.episodeThumbnails(): Map<String, UniFile> = asSequence()
    .filter { it.nameWithoutExtension?.endsWith("-thumbnail", ignoreCase = true) == true && it.isImage() }
    .associateBy { it.nameWithoutExtension.orEmpty().lowercase() }

private fun UniFile.isImage() = isFile && ImageUtil.isImage(name) { openInputStream() }

internal class LocalAnimeImageStore(
    private val context: Context,
    private val fileSystem: LocalAnimeSourceFileSystem,
) {
    fun find(animeUrl: String, stem: String) = fileSystem.getFilesInAnimeDirectory(animeUrl).findImage(stem)

    fun update(animeUrl: String, stem: String, inputStream: InputStream): UniFile? {
        // The picked image may be the target itself. Read it before opening the output stream.
        val image = inputStream.use { it.readBytes() }
        val directory = fileSystem.getAnimeDirectory(animeUrl) ?: return null
        val existing = if (stem.endsWith("-thumbnail")) directory.findFile("$stem.jpg") else find(animeUrl, stem)
        val file = existing ?: directory.createFile("$stem.jpg") ?: return null
        file.openOutputStream().use { it.write(image) }
        DiskUtil.createNoMediaFile(directory, context)
        return file
    }
}
