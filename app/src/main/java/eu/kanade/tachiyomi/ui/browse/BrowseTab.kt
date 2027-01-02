package eu.kanade.tachiyomi.ui.browse

// KMK -->
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.MediaSwitcher
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionsTabContent
import eu.kanade.tachiyomi.anime.ui.browse.AnimeFeedTabContent
import eu.kanade.tachiyomi.anime.ui.browse.AnimeGlobalSearchScreen
import eu.kanade.tachiyomi.anime.ui.browse.AnimeMigrateTabContent
import eu.kanade.tachiyomi.anime.ui.browse.AnimeSourcesTabContent
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.DiscordScreen
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsScreenModel
import eu.kanade.tachiyomi.ui.browse.extension.extensionsTab
import eu.kanade.tachiyomi.ui.browse.feed.FeedScreenModel
import eu.kanade.tachiyomi.ui.browse.feed.feedTab
import eu.kanade.tachiyomi.ui.browse.migration.sources.migrateSourceTab
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.browse.source.sourcesTab
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
// KMK <--

data object BrowseTab : Tab {
    @Suppress("unused")
    private fun readResolve(): Any = BrowseTab

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_browse_enter)
            return TabOptions(
                index = 4u,
                title = stringResource(MR.strings.browse),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        if (Injekt.get<UiPreferences>().animeBrowse.get()) {
            navigator.push(AnimeGlobalSearchScreen())
        } else {
            navigator.push(GlobalSearchScreen())
        }
    }

    private val pendingTab = MutableStateFlow<HomeScreen.Tab.Browse?>(null)

    fun open(tab: HomeScreen.Tab.Browse) {
        Injekt.get<UiPreferences>().animeBrowse.set(tab.anime)
        pendingTab.value = tab
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val preferences = remember { Injekt.get<UiPreferences>() }
        val hideFeed by preferences.hideFeedTab.collectAsState()
        val feedFirst by preferences.feedTabInFront.collectAsState()

        // KMK -->
        val request = pendingTab.collectAsState().value
        MediaSwitcher("browse", preferences.animeBrowse) { anime, switcher ->
            val pages = browsePages(hideFeed = !anime && hideFeed, feedFirst = !anime && feedFirst)
            val requestedPage = request?.pageFor(anime)
            // Keep list state per medium, but always start the pager from the shared page tag.
            val state = remember(anime, pages) {
                val index = pages.browsePageIndex(preferences.savedBrowsePage(), requestedPage)
                PagerState(index) { pages.size }
            }
            LaunchedEffect(state, requestedPage) {
                if (requestedPage != null) {
                    state.scrollToPage(pages.indexOf(requestedPage))
                    pendingTab.compareAndSet(request, null)
                }
                snapshotFlow { state.currentPage }.collect { preferences.saveBrowsePage(pages[it]) }
            }
            // KMK <--
            if (anime) {
                val tabs = pages.map { page ->
                    when (page) {
                        BrowsePage.Sources -> AnimeSourcesTabContent().copy(titleRes = MR.strings.label_sources)
                        BrowsePage.Feed -> AnimeFeedTabContent()
                        BrowsePage.Extensions -> AnimeExtensionsTabContent().copy(titleRes = MR.strings.label_extensions)
                        BrowsePage.Migrate -> AnimeMigrateTabContent().copy(titleRes = MR.strings.label_migration)
                    }
                }
                TabbedScreen(
                    titleContent = switcher,
                    tabs = tabs.toImmutableList(),
                    tabTag = { "browse_anime_${pages[it].tag}" },
                    state = state,
                )
            } else {
                val extensions = rememberScreenModel { ExtensionsScreenModel() }
                val extensionsState by extensions.state.collectAsState()
                val feed = rememberScreenModel { FeedScreenModel() }
                val favorites = rememberScreenModel { BulkFavoriteScreenModel() }
                val tabs = pages.map { page ->
                    when (page) {
                        BrowsePage.Sources -> sourcesTab()
                        BrowsePage.Feed -> feedTab(feed, favorites)
                        BrowsePage.Extensions -> extensionsTab(extensions)
                        BrowsePage.Migrate -> migrateSourceTab()
                    }
                }
                TabbedScreen(
                    titleContent = switcher,
                    tabs = tabs.toImmutableList(),
                    tabTag = { "browse_manga_${pages[it].tag}" },
                    state = state,
                    searchQuery = extensionsState.searchQuery,
                    onChangeSearchQuery = extensions::search,
                    feedScreenModel = feed,
                    bulkFavoriteScreenModel = favorites,
                )
            }
        }

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true

            // AM (DISCORD) -->
            with(DiscordRPCService) {
                // KMK -->
                requestScreen(context, DiscordScreen.BROWSE)
                // KMK <--
            }
            // <-- AM (DISCORD)
        }
    }
}

internal enum class BrowsePage(val tag: String) {
    Sources("sources"),
    Feed("feed"),
    Extensions("extensions"),
    Migrate("migrate"),
}

internal fun browsePages(hideFeed: Boolean, feedFirst: Boolean) = buildList {
    if (!hideFeed && feedFirst) add(BrowsePage.Feed)
    add(BrowsePage.Sources)
    if (!hideFeed && !feedFirst) add(BrowsePage.Feed)
    add(BrowsePage.Extensions)
    add(BrowsePage.Migrate)
}

// KMK -->
internal fun UiPreferences.savedBrowsePage(): BrowsePage? {
    val tag = browsePageTag.get()
    return BrowsePage.entries.find { it.tag == tag }
}

internal fun UiPreferences.saveBrowsePage(page: BrowsePage) {
    if (browsePageTag.get() != page.tag) browsePageTag.set(page.tag)
}

internal fun HomeScreen.Tab.Browse.pageFor(anime: Boolean): BrowsePage? = when {
    this.anime != anime -> null
    toExtensions -> BrowsePage.Extensions
    else -> BrowsePage.Sources
}

internal fun List<BrowsePage>.browsePageIndex(selected: BrowsePage?, requested: BrowsePage? = null): Int =
    indexOf(requested ?: selected).coerceAtLeast(0)
// KMK <--
