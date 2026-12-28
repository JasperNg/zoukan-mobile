package eu.kanade.tachiyomi.anime.data.cache

import eu.kanade.tachiyomi.util.storage.DiskUtil
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only fetched artwork is disposable. A user's custom image is the sole copy and lives in filesDir. */
internal class AnimeArtworkCache(
    private val directory: File,
    private val customDirectory: File,
    private val maxBytes: Long,
) {
    init {
        directory.mkdirs()
        trim()
    }

    fun file(url: String?): File? = url?.let {
        File(directory.apply { mkdirs() }, DiskUtil.hashKeyForDisk(it)).apply {
            if (isFile) setLastModified(System.currentTimeMillis())
        }
    }

    fun custom(id: Long?) = File(customDirectory.apply { mkdirs() }, DiskUtil.hashKeyForDisk(id.toString()))

    @Synchronized
    fun put(url: String, input: InputStream) {
        val target = requireNotNull(file(url))
        write(target, input)
        trim()
    }

    @Synchronized
    fun putCustom(id: Long, input: InputStream) = write(custom(id), input)

    private fun write(target: File, input: InputStream) {
        val tmp = File.createTempFile("image", ".tmp", target.parentFile)
        try {
            tmp.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    total += count
                    if (total > maxBytes) throw IOException("Anime artwork exceeds cache budget")
                    output.write(buffer, 0, count)
                }
                if (total == 0L) throw IOException("Empty anime artwork")
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    @Synchronized
    fun trim() {
        val files = directory.listFiles()?.filter { it.isFile && it.extension != "tmp" } ?: return
        var size = files.sumOf { it.length() }
        if (size <= maxBytes) return
        for (file in files.sortedBy { it.lastModified() }) {
            val bytes = file.length()
            if (file.delete()) size -= bytes
            if (size <= maxBytes) break
        }
    }

    @Synchronized
    fun delete(id: Long, url: String?, includeCustom: Boolean): Int =
        listOfNotNull(file(url), if (includeCustom) custom(id) else null).count { it.delete() }
}
