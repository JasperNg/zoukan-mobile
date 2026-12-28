package eu.kanade.tachiyomi.animesource

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import okhttp3.Headers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import xyz.nulldev.ts.api.http.serializer.FilterSerializer

class AnimeSourceContractsTest {
    @Test
    fun `Anime and manga retain their distinct update strategies`() {
        val anime = SAnime("show", "Show", update_strategy = AnimeUpdateStrategy.ONLY_FETCH_ONCE)
        assertSame(AnimeUpdateStrategy.ONLY_FETCH_ONCE, anime.copy().update_strategy)
        assertSame(UpdateStrategy.ALWAYS_UPDATE, SManga.create().update_strategy)
    }

    @Test
    fun `Anime and manga filters share saved search JSON without sharing their classes`() {
        val animeCheck = object : AnimeFilter.CheckBox("Selected", true) {}
        val animeGroup = object : AnimeFilter.Group<AnimeFilter<*>>("Group", listOf(animeCheck)) {}
        val animeSort = object : AnimeFilter.Sort("Sort", arrayOf("Name"), AnimeFilter.Sort.Selection(0, false)) {}
        val anime = AnimeFilterList(animeGroup, animeSort)
        val mangaCheck = object : Filter.CheckBox("Selected", true) {}
        val mangaGroup = object : Filter.Group<Filter<*>>("Group", listOf(mangaCheck)) {}
        val mangaSort = object : Filter.Sort("Sort", arrayOf("Name"), Filter.Sort.Selection(0, false)) {}
        val manga = FilterList(mangaGroup, mangaSort)
        val serializer = FilterSerializer()

        val saved = serializer.serialize(anime)
        assertEquals(serializer.serialize(manga), saved)
        animeCheck.state = false
        animeSort.state = null
        serializer.deserialize(anime, saved)
        assertEquals(true, animeCheck.state)
        assertEquals(AnimeFilter.Sort.Selection(0, false), animeSort.state)
        assertSame(animeCheck, animeGroup.state.single())

        mangaCheck.state = false
        serializer.deserialize(manga, saved)
        assertEquals(true, mangaCheck.state)
    }

    @Test
    fun `Hosters round trip extension playback metadata`() {
        val video = Video(
            videoUrl = "https://example.org/stream",
            videoTitle = "1080p",
            headers = Headers.headersOf("Referer", "https://example.org"),
            subtitleTracks = listOf(Track("https://example.org/subs", "en")),
            mpvArgs = listOf("start" to "42"),
            initialized = true,
        )
        val serialized = listOf(Hoster("host", "Name", listOf(video))).serialize()
        assertEquals(video, serialized.toHosterList().single().videoList?.single())
    }
}
