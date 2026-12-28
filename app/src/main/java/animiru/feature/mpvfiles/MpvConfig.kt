package animiru.feature.mpvfiles

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Install bundled files only when a player is requested. Leave user scripts and fonts intact. */
object MpvConfig {
    const val MPV_DIR = "mpv"

    private val copyLock = Mutex()

    suspend fun prepare(context: Context, preferences: AdvancedPlayerPreferences): File = withContext(Dispatchers.IO) {
        copyLock.withLock {
            val directory = context.filesDir.resolve(MPV_DIR)
            val scripts = directory.resolve("scripts")
            val fonts = directory.resolve("fonts")
            scripts.mkdirs()
            fonts.mkdirs()

            // The CA bundle is an asset of mpv-android-lib.
            context.assets.open("cacert.pem").use { directory.resolve("cacert.pem").install(it.readBytes()) }
            context.assets.open("aniyomi.lua").use { scripts.resolve("aniyomi.lua").install(it.readBytes()) }
            directory.resolve("mpv.conf").install(preferences.mpvConf().get().encodeToByteArray())
            directory.resolve("input.conf").install(preferences.mpvInput().get().encodeToByteArray())
            directory.resolve("fonts.conf").install(
                """
                    <fontconfig>
                        <dir>/system/fonts/</dir>
                        <dir>/product/fonts/</dir>
                        <dir>$fonts</dir>
                        <cachedir>${context.cacheDir}</cachedir>
                        <alias><family>serif</family><prefer><family>Noto Serif</family></prefer></alias>
                        <alias><family>Sans Serif</family><prefer><family>Roboto</family><family>Noto Sans</family></prefer></alias>
                        <alias><family>monospace</family><prefer><family>Droid Sans Mono</family></prefer></alias>
                    </fontconfig>
                """.trimIndent().encodeToByteArray(),
            )
            directory
        }
    }

    private fun File.install(bytes: ByteArray) {
        if (isFile && length() == bytes.size.toLong() && readBytes().contentEquals(bytes)) return
        AtomicFile(this).writeBytes(bytes)
    }
}
