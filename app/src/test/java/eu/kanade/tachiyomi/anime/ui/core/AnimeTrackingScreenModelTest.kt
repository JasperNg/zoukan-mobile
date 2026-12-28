package eu.kanade.tachiyomi.anime.ui.core

import eu.kanade.tachiyomi.anime.ui.detail.AnimeMatch
import eu.kanade.tachiyomi.anime.ui.detail.RemoteProgress
import eu.kanade.tachiyomi.anime.ui.detail.linkedTrack
import eu.kanade.tachiyomi.anime.ui.detail.parseAnimeMatch
import eu.kanade.tachiyomi.data.track.Tracker
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test

class AnimeTrackingScreenModelTest {
    @Test
    fun `anime matches map each tracker format and reject malformed records`() {
        val records = listOf(
            """{"id":17,"title":"Night","num_episodes":12}""",
            """{"id":17,"title":{"userPreferred":"Night"},"episodes":12}""",
            """{"id":"17","attributes":{"canonicalTitle":"Night","episodeCount":12}}""",
            """{"id":"17","name":"Night","episodes":12}""",
            """{"id":17,"name":"Night","name_cn":"","eps":12}""",
        )
        records.forEachIndexed { index, json ->
            val match = requireNotNull(parseAnimeMatch(index + 1L, Json.parseToJsonElement(json).jsonObject))
            match.title shouldBe "Night"
            match.remoteId shouldBe 17L
            match.episodes shouldBe 12L
        }
        parseAnimeMatch(2, Json.parseToJsonElement("""{"id":17,"title":null}""").jsonObject) shouldBe null
        parseAnimeMatch(1, Json.parseToJsonElement("""{"title":"Unknown"}""").jsonObject) shouldBe null
    }

    @Test
    fun `binding an existing remote entry retains its progress score and library id`() {
        val tracker = mockk<Tracker>()
        every { tracker.id } returns 3L
        every { tracker.getCompletionStatus() } returns 2L
        every { tracker.getReadingStatus() } returns 1L
        val item = AnimeMatch(17, "Night", 12, "/anime/17", null)
        val progress = RemoteProgress(12, libraryId = 39, score = 8.0)
        val linked = linkedTrack(5, tracker, item, progress, progress.libraryId)
        linked.animeId shouldBe 5L
        linked.lastEpisodeSeen shouldBe 12.0
        linked.score shouldBe 8.0
        linked.libraryId shouldBe 39L
        linked.status shouldBe 2L
        linkedTrack(5, tracker, item, null, 40).status shouldBe 1L
    }
}
