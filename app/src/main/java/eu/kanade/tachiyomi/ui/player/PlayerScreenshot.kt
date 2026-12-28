package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.data.saver.Image
import eu.kanade.tachiyomi.data.saver.ImageSaver
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.ui.player.loader.toSourceEpisode
import eu.kanade.tachiyomi.util.storage.DiskUtil
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.interactor.UpdateEpisode
import tachiyomi.anime.domain.episode.model.Episode
import tachiyomi.anime.domain.episode.model.EpisodeUpdate
import tachiyomi.anime.domain.manga.model.AnimeUpdate
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import tachiyomi.anime.domain.manga.repository.MangaRepository
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.source.local.image.anime.LocalAnimeBackgroundManager
import tachiyomi.source.local.image.anime.LocalAnimeCoverManager
import tachiyomi.source.local.image.anime.LocalEpisodeThumbnailManager
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/** Use a reopenable file. ImageSaver reads the header before opening the image again for copying. */
internal fun File.saveScreenshot(
    context: Context,
    title: String,
    folder: String,
    share: Boolean,
): Uri {
    val location = if (share) Location.Cache else Location.Pictures.create(folder)
    val name = if (share) "mpv_screenshot" else DiskUtil.buildValidFilename(title)
    return ImageSaver(context).save(Image.Page(inputStream = ::inputStream, name = name, location = location))
}

internal suspend fun File.setAnimeArt(
    context: Context,
    anime: Anime,
    episode: Episode,
    type: ArtType,
): SetAsCover {
    val local = anime.source == LocalAnimeSource.ID
    if (!local && !anime.favorite) return SetAsCover.AddToLibraryFirst

    val uri = if (local) {
        val fs = LocalAnimeSourceFileSystem(Injekt.get())
        val item = SAnime.create().also {
            it.url = anime.url
            it.title = anime.title
        }
        val saved = inputStream().use {
            when (type) {
                ArtType.Cover -> LocalAnimeCoverManager(context, fs).update(item, it)
                ArtType.Background -> LocalAnimeBackgroundManager(context, fs).update(item, it)
                ArtType.Thumbnail -> LocalEpisodeThumbnailManager(context, fs).update(item, episode.toSourceEpisode(), it)
            }
        }
        saved?.uri ?: return SetAsCover.Error
    } else {
        val directory = context.filesDir.resolve("anime-art/${anime.id}").apply { mkdirs() }
        val name = if (type == ArtType.Thumbnail) "Thumbnail-${episode.id}" else type.name
        val target = directory.resolve("$name.png")
        val output = AtomicFile(target)
        val stream = output.startWrite()
        try {
            inputStream().use { it.copyTo(stream) }
            output.finishWrite(stream)
        } catch (error: Exception) {
            output.failWrite(stream)
            throw error
        }
        target.toUri()
    }
    val now = System.currentTimeMillis()
    val update = when (type) {
        ArtType.Thumbnail -> {
            Injekt.get<UpdateEpisode>().await(EpisodeUpdate(episode.id, previewUrl = uri.toString()))
            return SetAsCover.Success
        }
        ArtType.Cover -> {
            if (!local) {
                val custom = Injekt.get<CustomMangaRepository>()
                val info = custom.get(anime.id) ?: CustomMangaInfo(anime.id, title = null)
                custom.set(info.copy(thumbnailUrl = uri.toString()))
            }
            AnimeUpdate(
                id = anime.id,
                thumbnailUrl = if (local) uri.toString() else null,
                coverLastModified = now,
            )
        }
        ArtType.Background -> AnimeUpdate(
            id = anime.id,
            backgroundUrl = uri.toString(),
            backgroundLastModified = now,
        )
    }
    return if (Injekt.get<MangaRepository>().update(update)) SetAsCover.Success else SetAsCover.Error
}
