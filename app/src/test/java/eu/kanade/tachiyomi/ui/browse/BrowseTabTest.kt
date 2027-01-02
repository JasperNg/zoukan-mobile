package eu.kanade.tachiyomi.ui.browse

// KMK -->
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.ui.home.HomeScreen
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference

class BrowseTabTest {
    private val preferences = UiPreferences(InMemoryPreferenceStore())
    private val anime = browsePages(hideFeed = false, feedFirst = false)
    private val feedFirst = browsePages(hideFeed = false, feedFirst = true)
    private val hiddenFeed = browsePages(hideFeed = true, feedFirst = true)

    @Test
    fun `unset and unknown tags use the configured first page`() {
        preferences.browsePageTag.get() shouldBe ""
        for (tag in listOf("", "unknown")) {
            preferences.browsePageTag.set(tag)
            val saved = preferences.savedBrowsePage()
            saved shouldBe null
            feedFirst[feedFirst.browsePageIndex(saved)] shouldBe BrowsePage.Feed
            anime[anime.browsePageIndex(saved)] shouldBe BrowsePage.Sources
            hiddenFeed[hiddenFeed.browsePageIndex(saved)] shouldBe BrowsePage.Sources
        }
    }

    @Test
    fun `each page is stored as an app state tag and restored by name`() {
        Preference.isAppState(preferences.browsePageTag.key()) shouldBe true
        for (page in BrowsePage.entries) {
            preferences.saveBrowsePage(page)
            preferences.browsePageTag.get() shouldBe page.tag
            preferences.savedBrowsePage() shouldBe page
        }
    }

    @Test
    fun `switching media carries the latest selection in both directions`() {
        anime.browsePageIndex(feedFirst[0]) shouldBe 1
        feedFirst.browsePageIndex(anime[0]) shouldBe 1
        hiddenFeed.browsePageIndex(anime[2]) shouldBe 1
        anime.browsePageIndex(hiddenFeed[2]) shouldBe 3
    }

    @Test
    fun `hiding Feed falls back to Sources and carries Sources back to Anime`() {
        preferences.saveBrowsePage(BrowsePage.Feed)
        val fallback = hiddenFeed[hiddenFeed.browsePageIndex(preferences.savedBrowsePage())]
        fallback shouldBe BrowsePage.Sources
        preferences.saveBrowsePage(fallback)
        anime.browsePageIndex(preferences.savedBrowsePage()) shouldBe 0
    }

    @Test
    fun `changing Feed preferences retains every available page`() {
        for (pages in listOf(feedFirst, hiddenFeed, anime)) {
            for (page in pages) {
                pages[pages.browsePageIndex(page)] shouldBe page
            }
        }
    }

    @Test
    fun `pending Anime shortcut waits for Anime and overrides the shared page`() {
        val request = HomeScreen.Tab.Browse(toExtensions = true, anime = true)
        preferences.saveBrowsePage(BrowsePage.Feed)
        request.pageFor(anime = false) shouldBe null
        val index = anime.browsePageIndex(preferences.savedBrowsePage(), request.pageFor(anime = true))
        preferences.saveBrowsePage(anime[index])
        preferences.savedBrowsePage() shouldBe BrowsePage.Extensions
        hiddenFeed.browsePageIndex(preferences.savedBrowsePage()) shouldBe 1
    }

    @Test
    fun `pending Manga shortcut opens Sources even when Feed comes first`() {
        val request = HomeScreen.Tab.Browse()
        preferences.saveBrowsePage(BrowsePage.Extensions)
        request.pageFor(anime = true) shouldBe null
        val index = feedFirst.browsePageIndex(preferences.savedBrowsePage(), request.pageFor(anime = false))
        preferences.saveBrowsePage(feedFirst[index])
        preferences.savedBrowsePage() shouldBe BrowsePage.Sources
        anime.browsePageIndex(preferences.savedBrowsePage()) shouldBe 0
    }
}
// KMK <--
