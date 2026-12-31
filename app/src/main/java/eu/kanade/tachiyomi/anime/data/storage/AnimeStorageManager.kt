package eu.kanade.tachiyomi.anime.data.storage

import com.hippo.unifile.UniFile

/** Follow the same SAF tree as the local anime source, without nesting videos in manga downloads. */
class AnimeStorageManager(private val root: () -> UniFile?) {

    fun getDownloadsDirectory(): UniFile? = root()?.findFile("anime-downloads")

    fun createDownloadsDirectory(): UniFile? = root()?.createDirectory("anime-downloads")

    fun getLocalSourceDirectory(): UniFile? = root()?.createDirectory("localanime")

    fun getMPVConfigDirectory(): UniFile? = root()?.createDirectory("mpv-config")

    fun getFontsDirectory(): UniFile? = getMPVConfigDirectory()?.createDirectory("fonts")

    fun getScriptsDirectory(): UniFile? = getMPVConfigDirectory()?.createDirectory("scripts")

    fun getScriptOptsDirectory(): UniFile? = getMPVConfigDirectory()?.createDirectory("script-opts")

    fun getShadersDirectory(): UniFile? = getMPVConfigDirectory()?.createDirectory("shaders")
}
