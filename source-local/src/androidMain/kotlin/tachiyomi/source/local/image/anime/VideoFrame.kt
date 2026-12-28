package tachiyomi.source.local.image.anime

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.hippo.unifile.UniFile
import java.io.File
import java.io.IOException

/** Read a frame halfway through the video, using a fresh SAF handle for each native command. */
internal fun UniFile.extractVideoFrame(context: Context): ByteArray? {
    fun input(): String = if (uri.scheme == "content") {
        FFmpegKitConfig.getSafParameterForRead(context, uri)
    } else {
        filePath ?: throw IOException("No local path for $uri")
    }

    val probe = FFprobeKit.executeWithArguments(
        arrayOf("-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", input()),
    )
    val duration = probe.allLogsAsString.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 0.0
    val output = File.createTempFile("anime_frame_", ".jpg", context.cacheDir)
    try {
        val session = FFmpegKit.executeWithArguments(
            arrayOf("-ss", (duration / 2).toString(), "-i", input(), "-frames:v", "1", "-update", "1", "-y", output.path),
        )
        return if (ReturnCode.isSuccess(session.returnCode) && output.length() > 0) output.readBytes() else null
    } finally {
        output.delete()
    }
}
