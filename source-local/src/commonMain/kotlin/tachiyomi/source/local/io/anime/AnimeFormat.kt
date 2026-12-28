package tachiyomi.source.local.io.anime

import com.hippo.unifile.UniFile
import tachiyomi.core.common.storage.extension

object AnimeFormat {
    private val videoTypes = setOf("avi", "flv", "m4v", "mkv", "mov", "mp4", "webm", "wmv")
    private val supportedTypes = videoTypes + setOf("torrent", "m3u", "m3u8")

    fun isSupported(file: UniFile): Boolean = file.isFile && file.extension?.lowercase() in supportedTypes

    // Don't probe playlists or torrent descriptors as if they were local video streams.
    internal fun canExtractFrame(file: UniFile): Boolean = file.extension?.lowercase() in videoTypes
}
