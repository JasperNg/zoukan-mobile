package eu.kanade.tachiyomi.anime.ui.core

import eu.kanade.tachiyomi.anime.ui.updates.AnimeUpdatesScreenModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.updates.model.UpdatesWithRelations
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class AnimeUpdatesScreenModelTest {
    private fun update(anime: Long, episode: Long, time: String, seen: Boolean = false) =
        mockk<UpdatesWithRelations> {
            every { animeId } returns anime
            every { episodeId } returns episode
            every { read } returns seen
            every { dateFetch } returns Instant.parse(time).toEpochMilli()
        }

    @Test
    fun `groups by local day then anime with oldest unseen episode first and no duplicate rows`() {
        val rows = listOf(
            update(5, 12, "2026-06-30T20:00:00Z"),
            update(5, 12, "2026-07-01T01:00:00Z"),
            update(5, 11, "2026-07-01T00:00:00Z"),
            update(5, 13, "2026-07-01T02:00:00Z", seen = true),
            update(6, 14, "2026-07-01T00:30:00Z"),
            update(5, 10, "2026-06-30T19:00:00Z", seen = true),
        )
        val days = AnimeUpdatesScreenModel.groupUpdates(rows, ZoneOffset.UTC)
        days.keys.toList() shouldBe listOf(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 6, 30))
        val groups = days.values.first()
        groups.map { it.animeId } shouldBe listOf(5L, 6L)
        groups.first().episodes.map { it.episodeId } shouldBe listOf(11L, 12L, 13L)
        days.values.last().single().episodes.single().episodeId shouldBe 10L
        val keys = days.values.flatten().map { it.key }
        keys.distinct().size shouldBe 3
        val local = AnimeUpdatesScreenModel.groupUpdates(rows, ZoneId.of("America/New_York"))
        local.keys.single() shouldBe LocalDate.of(2026, 6, 30)
    }

    @Test
    fun `all-seen groups start with the newest watched release`() {
        val rows = listOf(
            update(5, 11, "2026-07-01T01:00:00Z", seen = true),
            update(5, 12, "2026-07-01T02:00:00Z", seen = true),
        )
        val group = AnimeUpdatesScreenModel.groupUpdates(rows, ZoneOffset.UTC).values.single().single()
        group.episodes.map { it.episodeId } shouldBe listOf(12L, 11L)
        AnimeUpdatesScreenModel.groupUpdates(emptyList()).isEmpty() shouldBe true
    }
}
