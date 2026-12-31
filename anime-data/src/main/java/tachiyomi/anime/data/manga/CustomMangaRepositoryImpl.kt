package tachiyomi.anime.data.manga

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.anime.domain.manga.model.CustomMangaInfo
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

class CustomMangaRepositoryImpl(private val context: Context) : CustomMangaRepository {
    private val editJson by lazy {
        File(context.getExternalFilesDir(null) ?: context.filesDir, "anime-edits.json")
    }

    @Volatile
    private var snapshot: Map<Long, CustomMangaInfo>? = null

    private val initialLoad by lazy {
        CompletableFuture.runAsync({ snapshot = fetchCustomData() }, fileExecutor)
    }

    /** Start the first read without waiting for it in the DI factory. */
    fun warmUp() {
        initialLoad
    }

    override fun get(mangaId: Long): CustomMangaInfo? {
        // Favorites capture edits at construction. A cold lookup must never report a temporary miss.
        val edits = snapshot ?: run {
            initialLoad.join()
            checkNotNull(snapshot)
        }
        return edits[mangaId]
    }

    private fun fetchCustomData(): Map<Long, CustomMangaInfo> {
        val json = try {
            if (!editJson.isFile) return emptyMap()
            Json.decodeFromString<MangaList>(
                editJson.readText(),
            )
        } catch (e: Exception) {
            null
        } ?: return emptyMap()

        val mangasJson = json.animes ?: return emptyMap()
        return mangasJson
            .mapNotNull { mangaJson ->
                val id = mangaJson.id ?: return@mapNotNull null
                id to mangaJson.toManga()
            }
            .toMap()
    }

    override fun set(mangaInfo: CustomMangaInfo) {
        initialLoad.join()
        CompletableFuture.runAsync({ saveCustomInfo(mangaInfo) }, fileExecutor).join()
    }

    private fun saveCustomInfo(mangaInfo: CustomMangaInfo) {
        val edits = checkNotNull(snapshot)
        val updated = if (
            mangaInfo.title == null &&
            mangaInfo.author == null &&
            mangaInfo.artist == null &&
            mangaInfo.thumbnailUrl == null &&
            mangaInfo.description == null &&
            mangaInfo.genre == null &&
            mangaInfo.status == null
        ) {
            edits - mangaInfo.id
        } else {
            edits + (mangaInfo.id to mangaInfo)
        }
        val jsonElements = updated.values.map { it.toJson() }
        editJson.writeText(Json.encodeToString(MangaList(jsonElements)))
        snapshot = updated
    }

    private companion object {
        // Synchronous callers may occupy every DB/IO worker. Never queue their reads behind them.
        val fileExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "AnimeEdits").apply { isDaemon = true }
        }
    }

    @Serializable
    data class MangaList(
        val animes: List<AnimeJson>? = null,
    )

    @Serializable
    data class AnimeJson(
        var id: Long? = null,
        val title: String? = null,
        val author: String? = null,
        val artist: String? = null,
        val thumbnailUrl: String? = null,
        val description: String? = null,
        val genre: List<String>? = null,
        val status: Long? = null,
    ) {

        fun toManga() = CustomMangaInfo(
            id = this@AnimeJson.id!!,
            title = this@AnimeJson.title?.takeUnless { it.isBlank() },
            author = this@AnimeJson.author,
            artist = this@AnimeJson.artist,
            thumbnailUrl = this@AnimeJson.thumbnailUrl,
            description = this@AnimeJson.description,
            genre = this@AnimeJson.genre,
            status = this@AnimeJson.status?.takeUnless { it == 0L },
        )
    }

    private fun CustomMangaInfo.toJson(): AnimeJson {
        return AnimeJson(
            id,
            title,
            author,
            artist,
            thumbnailUrl,
            description,
            genre,
            status,
        )
    }
}
