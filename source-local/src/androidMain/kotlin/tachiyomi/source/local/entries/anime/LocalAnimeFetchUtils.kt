package tachiyomi.source.local.entries.anime

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import logcat.LogPriority
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.tachiyomi.MangaDetails
import tachiyomi.domain.chapter.service.ChapterRecognition
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.TemporalQueries
import kotlin.math.abs

/** Reads the sidecar files used by Anikku's local source. */
internal object LocalAnimeFetchUtils {
    private val json = Json { ignoreUnknownKeys = true }
    private val tags = Regex("""^\s*(\[[^]]+]\s*|\([^)]+\)\s*)+|\s*(\[[^]]+]\s*|\([^)]+\)\s*)+$""")
    private val unwanted = Regex("""\b(?:v|ver|version|season|s)[. ]?\d+|\b\d+p\b|hi10""")
    private val episodePrefix = Regex("""\b(?:episode|ep|e)[. ]*(?=\d)""")

    fun episodeNumber(title: String, name: String): Float {
        // Drop release groups, season numbers and resolutions before parsing e.g. S02E03v2.
        // A numeric series title can also occur inside the actual episode number.
        val cleaned = name.lowercase().replace(tags, "").trim().removePrefix(title.lowercase()).replace(unwanted, "")
        val prefix = episodePrefix.find(cleaned)
        val number = if (prefix == null) cleaned else cleaned.substring(prefix.range.last + 1)
        return ChapterRecognition.parseChapterNumber("", number).toFloat()
    }

    private inline fun <reified T> read(file: UniFile): T? {
        return try {
            file.openInputStream().use { json.decodeFromStream<T>(it) }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Ignoring unreadable local metadata: ${file.name}" }
            null
        }
    }

    private fun detailsFile(files: List<UniFile>): UniFile? =
        files.firstOrNull { it.isFile && it.name.equals("details.json", true) }
            ?: files.firstOrNull { it.isFile && it.name.equals("info.json", true) }

    fun readAnimeInfo(anime: SAnime, files: List<UniFile>) {
        val details = read<MangaDetails>(detailsFile(files) ?: return) ?: return
        details.title?.let { anime.title = it }
        details.author?.let { anime.author = it }
        details.artist?.let { anime.artist = it }
        details.description?.let { anime.description = it }
        details.genre?.let { anime.genre = it.joinToString() }
        details.status?.let { anime.status = it }
    }

    fun writeAnimeInfo(anime: SAnime, directory: UniFile) {
        val file = detailsFile(directory.listFiles().orEmpty().toList()) ?: directory.createFile("info.json") ?: return
        val details = with(anime) { MangaDetails(title, author, artist, description, getGenres(), status) }
        file.openOutputStream().use { json.encodeToStream(details, it) }
    }

    fun readEpisodes(files: List<UniFile>): List<EpisodeDetails> {
        val file = files.firstOrNull { it.isFile && it.name.equals("episodes.json", true) } ?: return emptyList()
        return read<List<EpisodeDetails>>(file).orEmpty()
    }

    fun episode(anime: SAnime, file: UniFile, details: List<EpisodeDetails>): SEpisode = SEpisode.create().apply {
        url = "${anime.url}/${file.name}"
        name = file.nameWithoutExtension.orEmpty()
        episode_number = episodeNumber(anime.title, name)
        date_upload = file.lastModified()
        details.firstOrNull { abs(it.episodeNumber - episode_number) < 0.0001f }?.let { info ->
            info.name?.let { name = it }
            info.dateUpload?.let(::parseDate)?.let { date_upload = it }
            fillermark = info.fillermark
            scanlator = info.scanlator
            summary = info.summary
            preview_url = info.previewUrl
        }
    }

    private fun parseDate(value: String): Long? {
        return try {
            val parsed = DateTimeFormatter.ISO_DATE_TIME.parse(value)
            val zone = parsed.query(TemporalQueries.zone()) ?: ZoneId.systemDefault()
            LocalDateTime.from(parsed).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

@Serializable
internal class EpisodeDetails(
    @SerialName("episode_number")
    val episodeNumber: Float,
    val name: String? = null,
    @SerialName("date_upload")
    val dateUpload: String? = null,
    val fillermark: Boolean = false,
    val scanlator: String? = null,
    val summary: String? = null,
    @SerialName("preview_url")
    val previewUrl: String? = null,
)
