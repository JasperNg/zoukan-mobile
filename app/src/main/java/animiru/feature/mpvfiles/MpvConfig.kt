package animiru.feature.mpvfiles

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

/** Keep the opt-in SAF mirror separate so disabling it never loads a previously copied script. */
object MpvConfig {
    private val copyLock = Mutex()
    private val bundledScripts = setOf("aniyomi.lua", "zoukan_buttons.lua")

    internal fun directory(filesDir: File, useUserFiles: Boolean): File =
        filesDir.resolve(if (useUserFiles) "mpv-user" else "mpv")

    suspend fun prepare(context: Context, preferences: AdvancedPlayerPreferences): File = withContext(Dispatchers.IO) {
        copyLock.withLock {
            val useUserFiles = preferences.mpvUserFiles().get()
            val directory = directory(context.filesDir, useUserFiles)
            val scripts = directory.resolve("scripts")
            val fonts = directory.resolve("fonts")
            scripts.mkdirs()
            fonts.mkdirs()

            if (useUserFiles) {
                val storage = Injekt.get<AnimeStorageManager>()
                mirror(scripts, storage::getScriptsDirectory, bundledScripts)
                mirror(directory.resolve("script-opts"), storage::getScriptOptsDirectory)
                mirror(directory.resolve("shaders"), storage::getShadersDirectory)
                mirror(fonts, storage::getFontsDirectory)
            }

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

    /** Only replace private copies. The storage provider's files are never modified. */
    internal fun mirror(target: File, source: () -> UniFile?, reserved: Set<String> = emptySet()) {
        target.mkdirs()
        target.listFiles().orEmpty().filter { it.isFile && it.name !in reserved }.forEach {
            check(it.delete()) { "Could not remove obsolete MPV file" }
        }
        try {
            for (entry in source()?.listFiles().orEmpty()) {
                val name = entry.name ?: continue
                if (!entry.isFile || name.isBlank() || name.startsWith('.') ||
                    '/' in name || '\\' in name || name in reserved
                ) {
                    continue
                }
                val file = target.resolve(name)
                try {
                    entry.openInputStream().use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    }
                } catch (e: IOException) {
                    file.delete()
                    logcat(LogPriority.WARN, e) { "Unable to copy an MPV user file" }
                } catch (e: SecurityException) {
                    file.delete()
                    throw e
                }
            }
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Unable to list MPV user files" }
        } catch (e: SecurityException) {
            logcat(LogPriority.WARN, e) { "Access to MPV user files was revoked" }
        }
    }

    private fun File.install(bytes: ByteArray) {
        if (isFile && length() == bytes.size.toLong() && readBytes().contentEquals(bytes)) return
        AtomicFile(this).writeBytes(bytes)
    }
}
