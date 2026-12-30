package eu.kanade.tachiyomi.anime.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.browse.AnimeExtensionStoresContent
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser

class AnimeExtensionStoresScreen(private val url: String? = null) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val model = rememberScreenModel { AnimeExtensionStoresScreenModel(initialUrl = url) }
        val state by model.state.collectAsState()
        AnimeExtensionStoresContent(
            state = state,
            navigateUp = navigator::pop,
            onRefresh = model::refreshRepos,
            onEdit = model::editUrl,
            onAdd = model::createRepo,
            onDelete = model::confirmDelete,
            onConfirmDelete = model::deleteRepo,
            onDismiss = model::dismissDialog,
            onCopyKey = { context.copyToClipboard(it.name, it.signingKey) },
            onCopy = { context.copyToClipboard(it.name, it.indexUrl) },
            onOpen = { context.openInBrowser(it) },
        )
    }
}
