package eu.kanade.tachiyomi.ui.player

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.anime.model.Anime
import tachiyomi.anime.domain.episode.model.Episode

class PlayerViewModelTest {
    private val first = Episode.create().copy(id = 301, mangaId = 7, chapterNumber = 1.0, sourceOrder = 3)
    private val second = first.copy(id = 302, chapterNumber = 2.0, sourceOrder = 2, scanlator = "A")
    private val third = first.copy(id = 303, chapterNumber = 3.0, sourceOrder = 1)
    private val playlist = listOf(first, second, third)

    @Test
    fun `progress marks the exact seen threshold and seeking back never undoes it`() {
        val before = second.progressAt(84_999, 100_000, 0.85f)
        before.seen shouldBe false
        val at = before.progressAt(85_000, 100_000, 0.85f)
        at.seen shouldBe true
        at.lastSecondSeen shouldBe 85_000L
        at.totalSeconds shouldBe 100_000L
        at.progressAt(12_000, 100_000, 0.85f).seen shouldBe true
        at.resumePosition(preserve = false) shouldBe 0
        at.resumePosition(preserve = true) shouldBe 85_000L
    }

    @Test
    fun `unknown durations and invalid timestamps cannot complete an episode`() {
        second.progressAt(1_000, 0, 0.85f) shouldBe second
        second.progressAt(-1, 10_000, 0.85f) shouldBe second
        second.progressAt(0, 10_000, 0f).seen shouldBe false
        val complete = second.progressAt(10_020, 10_000, 1f)
        complete.lastSecondSeen shouldBe 10_000L
        complete.resumePosition(preserve = true) shouldBe 0
    }

    @Test
    fun `episode progression never wraps or chooses a neighbor for an absent episode`() {
        playlist.adjacentEpisode(first.id, previous = true) shouldBe null
        playlist.adjacentEpisode(first.id, previous = false) shouldBe second
        playlist.adjacentEpisode(second.id, previous = true) shouldBe first
        playlist.adjacentEpisode(second.id, previous = false) shouldBe third
        playlist.adjacentEpisode(third.id, previous = false) shouldBe null
        playlist.adjacentEpisode(null, previous = false) shouldBe null
        playlist.adjacentEpisode(-1, previous = true) shouldBe null
    }

    @Test
    fun `player sorts by episode and keeps an explicitly opened seen translation`() = runTest {
        val selected = second.copy(read = true)
        val duplicate = second.copy(id = 330, scanlator = "B")
        val extra = third.copy(id = 370, chapterNumber = -1.0)
        val otherExtra = extra.copy(id = 371)
        val anime = Anime.create().copy(id = 7, chapterFlags = Anime.EPISODE_SORTING_NUMBER)
        val result = buildPlaylist(
            anime,
            listOf(third, otherExtra, duplicate, first, extra),
            selected,
            skipSeen = true,
            skipFiltered = true,
            skipDupe = true,
            downloadedOnly = false,
        ) { error("Download lookup should not be needed") }
        result.map { it.id } shouldBe listOf(371L, 370L, 301L, 302L, 303L)
        result.adjacentEpisode(selected.id, previous = false) shouldBe third
    }

    @Test
    fun `skip filtered follows both filler filters while keeping the opened episode`() = runTest {
        val filler = second.copy(fillermark = true)
        suspend fun next(filter: Long, skip: Boolean): Episode? = buildPlaylist(
            anime = Anime.create().copy(chapterFlags = Anime.EPISODE_SORTING_NUMBER or filter),
            episodes = listOf(first, filler, third),
            selected = first,
            skipSeen = false,
            skipFiltered = skip,
            skipDupe = false,
            downloadedOnly = false,
        ) { false }.adjacentEpisode(first.id, previous = false)

        next(Anime.EPISODE_SHOW_NOT_FILLERMARKED, true) shouldBe third
        next(Anime.EPISODE_SHOW_NOT_FILLERMARKED, false) shouldBe filler
        next(Anime.EPISODE_SHOW_FILLERMARKED, true) shouldBe filler
    }

    @Test
    fun `downloaded only and bookmark filters keep only matching neighbors`() = runTest {
        val anime = Anime.create().copy(id = 7, chapterFlags = Anime.EPISODE_SHOW_BOOKMARKED)
        val result = buildPlaylist(
            anime,
            listOf(first.copy(bookmark = true), second, third.copy(bookmark = true)),
            second,
            skipSeen = false,
            skipFiltered = true,
            skipDupe = false,
            downloadedOnly = true,
        ) { it.id == third.id }
        result.map { it.id } shouldBe listOf(second.id, third.id)
    }
}
