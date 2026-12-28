package tachiyomi.anime.domain.anime.model

import aniyomi.domain.anime.SeasonDisplayMode
import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import io.kotest.matchers.shouldBe
import mihon.anime.domain.manga.model.toDomainManga
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.season.service.SeasonRecognition
import tachiyomi.core.common.preference.TriState

class AnimeTest {

    @Test
    fun `anime sources retain season data while bridging the source API update strategy`() {
        val source = SAnime(
            url = "/series",
            title = "Series",
            genre = "Action, Drama",
            background_url = "/background.jpg",
            fetch_type = FetchType.Seasons,
            season_number = 2.5,
            update_strategy = AnimeUpdateStrategy.ONLY_FETCH_ONCE,
            initialized = true,
        )
        val anime: Anime = source.toDomainManga(123)
        anime.source shouldBe 123L
        anime.title shouldBe source.title
        anime.genre shouldBe listOf("Action", "Drama")
        anime.backgroundUrl shouldBe source.background_url
        anime.fetchType shouldBe FetchType.Seasons
        anime.seasonNumber shouldBe 2.5
        anime.updateStrategy shouldBe UpdateStrategy.ONLY_FETCH_ONCE
        anime.initialized shouldBe true
        source.update_strategy = AnimeUpdateStrategy.ALWAYS_UPDATE
        source.toDomainManga(123).updateStrategy shouldBe UpdateStrategy.ALWAYS_UPDATE
    }

    @Test
    fun `episode and season flags are independent`() {
        val anime = Anime.create().copy(
            chapterFlags = Anime.EPISODE_SHOW_SEEN or Anime.EPISODE_SHOW_FILLERMARKED,
            seasonFlags = Anime.SEASON_SHOW_UNSEEN or Anime.SEASON_SHOW_NOT_FILLERMARKED or
                Anime.SEASON_SORT_SEASON or Anime.SEASON_OVERLAY_CONT_MASK or
                (SeasonDisplayMode.toLong(SeasonDisplayMode.List) shl Anime.SEASON_GRID_DISPLAY_MODE_BIT_OFFSET),
        )
        anime.unreadFilter shouldBe TriState.ENABLED_NOT
        anime.fillermarkedFilter shouldBe TriState.ENABLED_IS
        anime.seasonUnseenFilter shouldBe TriState.ENABLED_IS
        anime.seasonFillermarkedFilter shouldBe TriState.ENABLED_NOT
        anime.seasonSorting shouldBe Anime.SEASON_SORT_SEASON
        anime.seasonContinueOverlay shouldBe true
        anime.seasonDisplayGridMode shouldBe SeasonDisplayMode.List
    }

    @Test
    fun `season recognition separates titles from release tags and respects known numbers`() {
        SeasonRecognition.parseSeasonNumber("Series", "[Group] Series S02 1080p [Dual Audio]") shouldBe 2.0
        assertEquals(3.97, SeasonRecognition.parseSeasonNumber("Series", "Series Season 3 Special"), 1e-12)
        SeasonRecognition.parseSeasonNumber("Series", "Series S04", 5.0) shouldBe 5.0
        SeasonRecognition.parseSeasonNumber("Series", "Series S04", -2.0) shouldBe -2.0
    }
}
