package eu.kanade.presentation.components

import eu.kanade.presentation.theme.colorscheme.MonochromeColorScheme
import eu.kanade.tachiyomi.anime.ui.browse.AnimeGlobalSearchScreen
import eu.kanade.tachiyomi.anime.ui.browse.BrowseAnimeSourceScreen
import eu.kanade.tachiyomi.anime.ui.detail.AnimeScreen
import eu.kanade.tachiyomi.ui.main.exitOnIncognitoEnd
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.more.DownloadQueueState
import eu.kanade.tachiyomi.ui.more.queueStatus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ShellStateTest {
    @Test
    fun `anime banner requires both a running update and its own preference`() {
        progressBanner(false, null, true, false, false, false) shouldBe null
        progressBanner(false, 0f, true, false, false, false) shouldBe ProgressBanner.AnimeUpdate
        progressBanner(false, 0.5f, false, false, false, false) shouldBe null
        progressBanner(true, 0.5f, true, true, true, true) shouldBe ProgressBanner.MangaUpdate
        progressBanner(false, 0.5f, false, true, true, true) shouldBe ProgressBanner.Sync
        progressBanner(false, null, false, false, true, true) shouldBe ProgressBanner.Restore
        progressBanner(false, null, false, false, false, true) shouldBe ProgressBanner.Indexing
    }

    @Test
    fun `dark monochrome progress surface needs dark icons unlike the normal surface`() {
        val colors = MonochromeColorScheme.darkScheme
        colors.secondary.useDarkStatusIcons() shouldBe true
        colors.surface.useDarkStatusIcons() shouldBe false
    }

    @Test
    fun `incognito exit leaves browse routes and source details only`() {
        BrowseAnimeSourceScreen(1).exitOnIncognitoEnd() shouldBe true
        AnimeGlobalSearchScreen().exitOnIncognitoEnd() shouldBe true
        AnimeScreen(1, fromSource = true).exitOnIncognitoEnd() shouldBe true
        AnimeScreen(1).exitOnIncognitoEnd() shouldBe false
        MangaScreen(1, fromSource = true).exitOnIncognitoEnd() shouldBe true
        MangaScreen(1).exitOnIncognitoEnd() shouldBe false
    }

    @Test
    fun `queue summary follows both running state and pending count`() {
        queueStatus(false, 0) shouldBe DownloadQueueState.Stopped
        queueStatus(true, 0) shouldBe DownloadQueueState.Stopped
        queueStatus(false, 3) shouldBe DownloadQueueState.Paused(3)
        queueStatus(true, 2) shouldBe DownloadQueueState.Downloading(2)
    }
}
