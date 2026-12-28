package eu.kanade.tachiyomi.ui.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.loader.PlayerLibrary
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.Locale

/** Resolves the same local or extension video as the internal player and consumes its position result. */
class ExternalIntents {
    private data class Playback(
        val anime: Anime,
        val episode: Episode,
        val source: AnimeSource,
        val downloadOwner: Anime,
    )

    private val preferences = Injekt.get<PlayerPreferences>()
    private var pending: Playback? = null

    val animeId get() = pending?.anime?.id
    val episodeId get() = pending?.episode?.id

    suspend fun getExternalIntent(
        context: Context,
        animeId: Long,
        episodeId: Long,
        chosenVideo: Video? = null,
    ): Intent? = withIOContext {
        try {
            val downloads = PlayerDownloadBridge.get()
            val library = PlayerLibrary.load(animeId, episodeId, preferences, downloads)
            val episode = library.episodes.first { it.id == episodeId }
            val source = library.sourceOf(episode)
            val playback = Playback(library.anime, episode, source, library.ownerOf(episode))
            val video = if (chosenVideo != null && !library.downloadedOnly) {
                HosterLoader.getResolvedVideo(source, chosenVideo)
            } else {
                val hosters = EpisodeLoader.getHosters(
                    episode,
                    library.ownerOf(episode),
                    source,
                    downloads,
                    library.downloadedOnly,
                )
                HosterLoader.getBestVideo(source, hosters)
            } ?: return@withIOContext null
            val uri = if (video.isLocalFile() && !video.videoUrl.startsWith("content:")) {
                val path = checkNotNull(video.videoUrl.toUri().path)
                FileProvider.getUriForFile(context, "${context.packageName}.provider", File(path))
            } else {
                video.videoUrl.toUri()
            }
            val target = if (uri.scheme == "magnet") AMNIS else preferences.externalPlayerPreference().get()
            buildIntent(context, playback, video, uri, target).also { pending = playback }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "Cannot open episode in an external player" }
            null
        }
    }

    private fun buildIntent(
        context: Context,
        playback: Playback,
        video: Video,
        uri: Uri,
        target: String,
    ): Intent = Intent(Intent.ACTION_VIEW).apply {
        if (uri.scheme == "magnet") data = uri else setDataAndTypeAndNormalize(uri, getMime(uri))
        if (target.isNotBlank() && isPackageInstalled(target, context.packageManager)) {
            val explicit = getComponent(target)
            if (explicit == null || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && target == VLC_PLAYER)) {
                setPackage(target)
            } else {
                component = explicit
            }
        }
        val position = playback.episode.resumePosition(preferences.preserveWatchingPosition().get())
        putExtra("title", "${playback.anime.title} - ${playback.episode.name}")
        putExtra("position", position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        putExtra("return_result", true)
        putExtra("secure_uri", true)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!video.isLocalFile()) {
            val headers = video.headers ?: (playback.source as? AnimeHttpSource)?.headers
            if (headers != null) {
                putExtra("headers", headers.flatMap { listOf(it.first, it.second) }.toTypedArray())
                putExtra("http-header-fields", headers.joinToString(",") { "${it.first}: ${it.second}" })
                putExtra(
                    "android.media.intent.extra.HTTP_HEADERS",
                    Bundle().apply { headers.forEach { putString(it.first, it.second) } },
                )
            }
        }

        val language = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)
        val preferred = video.subtitleTracks.firstOrNull { it.lang.contains(language, ignoreCase = true) }
            ?: video.subtitleTracks.firstOrNull()
        putExtra("subs", video.subtitleTracks.map { it.url.toUri() }.toTypedArray())
        putExtra("subs.name", video.subtitleTracks.map { it.lang }.toTypedArray())
        preferred?.let {
            putExtra("subs.enable", arrayOf(it.url.toUri()))
            putExtra("subtitles_location", it.url)
        }
    }

    @Suppress("DEPRECATION", "UNUSED_PARAMETER")
    fun onActivityResult(context: Context, intent: Intent?) {
        val playback = pending ?: return
        pending = null
        if (intent == null || playback.source.isPrivatePlayback()) return
        val extras = intent.extras ?: return
        fun number(key: String) = (extras.get(key) as? Number)?.toLong()
        val episode = playback.episode
        val duration = number("duration") ?: number("extra_duration") ?: episode.totalSeconds
        val position = number("position") ?: number("extra_position")
        val complete = intent.getStringExtra("end_by") == "playback_completion"
        val update = when {
            complete -> episode.copy(read = true, totalPages = duration, lastPageRead = duration)
            position == null || position < 0 -> return
            duration <= 0 -> episode.copy(lastPageRead = position)
            else -> episode.progressAt(position, duration, preferences.progressPreference().get())
        }
        val store = PlayerProgressStore()
        store.save(playback.anime, update, update.seen && !episode.seen, downloadOwner = playback.downloadOwner)
        store.close()
    }

    private fun getMime(uri: Uri): String {
        return when (uri.path?.substringAfterLast(".")) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "m3u8" -> "application/x-mpegURL"
            else -> "video/*"
        }
    }

    /**
     * Returns the specific activity to be called.
     * If the package is a part of the supported external players
     *
     * @param packageName the name of the package.
     */
    private fun getComponent(packageName: String): ComponentName? {
        return when (packageName) {
            MPV_PLAYER -> ComponentName(packageName, "$packageName.MPVActivity")
            MX_PLAYER, MX_PLAYER_FREE, MX_PLAYER_PRO -> ComponentName(
                packageName,
                "$packageName.ActivityScreen",
            )
            VLC_PLAYER -> ComponentName(packageName, "$packageName.gui.video.VideoPlayerActivity")
            MPV_KT, MPV_KT_PREVIEW -> ComponentName(packageName, "live.mehiz.mpvkt.ui.player.PlayerActivity")
            MPV_REMOTE -> ComponentName(packageName, "$packageName.MainActivity")
            JUST_PLAYER -> ComponentName(packageName, "$packageName.PlayerActivity")
            NEXT_PLAYER -> ComponentName(packageName, "$packageName.feature.player.PlayerActivity")
            X_PLAYER -> ComponentName(packageName, "com.inshot.xplayer.activities.PlayerActivity")
            AMNIS -> ComponentName(packageName, "$packageName.gui.player.PlayerActivity")
            else -> null
        }
    }

    /**
     * Returns true if the given package is installed on the device.
     *
     * @param packageName the name of the package to be found.
     * @param packageManager the instance of the package manager provided by the device.
     */
    private fun isPackageInstalled(packageName: String, packageManager: PackageManager): Boolean {
        return try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    companion object {
        val externalIntents: ExternalIntents by lazy {
            Injekt.getInstanceOrNull<ExternalIntents>(ExternalIntents::class.java) ?: ExternalIntents()
        }

        suspend fun newIntent(context: Context, animeId: Long, episodeId: Long, video: Video? = null): Intent? =
            externalIntents.getExternalIntent(context, animeId, episodeId, video)
    }
}

// List of supported external players and their packages
const val MPV_PLAYER = "is.xyz.mpv"
const val MX_PLAYER = "com.mxtech.videoplayer"
const val MX_PLAYER_FREE = "com.mxtech.videoplayer.ad"
const val MX_PLAYER_PRO = "com.mxtech.videoplayer.pro"
const val VLC_PLAYER = "org.videolan.vlc"
const val MPV_KT = "live.mehiz.mpvkt"
const val MPV_KT_PREVIEW = "live.mehiz.mpvkt.preview"
const val MPV_REMOTE = "com.husudosu.mpvremote"
const val JUST_PLAYER = "com.brouken.player"
const val NEXT_PLAYER = "dev.anilbeesetti.nextplayer"
const val X_PLAYER = "video.player.videoplayer"
const val AMNIS = "com.amnis"
