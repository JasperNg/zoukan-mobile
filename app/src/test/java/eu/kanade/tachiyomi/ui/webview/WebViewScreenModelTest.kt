package eu.kanade.tachiyomi.ui.webview

import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import okhttp3.Headers
import org.junit.jupiter.api.Test

class WebViewScreenModelTest {

    @Test
    fun `a source whose headers throw an Error opens the page without them`() {
        // Like an extension calling TODO() in headersBuilder()
        val source = mockk<HttpSource> { every { headers } throws NotImplementedError("headers") }

        val model = WebViewScreenModel(
            sourceId = SOURCE_ID,
            sourceManager = mockk { every { get(SOURCE_ID) } returns source },
            network = mockk(),
        )

        model.headers.shouldBeEmpty()
    }

    @Test
    fun `unmatched manga id resolves safe anime headers`() {
        val anime = mockk<AnimeHttpSource> {
            every { headers } returns Headers.headersOf(
                "User-Agent",
                "Anime",
                "Referer",
                "https://example.org/",
                "Origin",
                "https://example.org",
                "Host",
                "example.org",
            )
        }
        val sources = mockk<AnimeSourceManager> { every { get(SOURCE_ID) } returns anime }
        val model = WebViewScreenModel(
            sourceId = SOURCE_ID,
            sourceManager = mockk { every { get(SOURCE_ID) } returns null },
            network = mockk(),
            animeSources = { sources },
        )
        model.headers shouldBe mapOf("user-agent" to "Anime", "referer" to "https://example.org/")
    }

    @Test
    fun `anime detail prefers anime headers for an id shared by both catalogues`() {
        val anime = mockk<AnimeHttpSource> { every { headers } returns Headers.headersOf("User-Agent", "Anime") }
        val manga = mockk<HttpSource> { every { headers } returns Headers.headersOf("User-Agent", "Manga") }
        val sources = mockk<AnimeSourceManager> { every { get(SOURCE_ID) } returns anime }
        fun headers(isAnime: Boolean) = WebViewScreenModel(
            sourceId = SOURCE_ID,
            sourceManager = mockk { every { get(SOURCE_ID) } returns manga },
            network = mockk(),
            isAnimeSource = isAnime,
            animeSources = { sources },
        ).headers
        headers(false)["user-agent"] shouldBe "Manga"
        headers(true)["user-agent"] shouldBe "Anime"
        every { anime.headers } throws NotImplementedError()
        headers(true).shouldBeEmpty()
    }

    private companion object {
        const val SOURCE_ID = 1L
    }
}
