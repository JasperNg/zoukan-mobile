package eu.kanade.tachiyomi.anime.ui.category

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.category.AnimeCategoryItem
import eu.kanade.presentation.anime.category.ReorderableAnimeList
import eu.kanade.presentation.category.components.CategoryCreateDialog
import eu.kanade.presentation.category.components.CategoryDeleteDialog
import eu.kanade.presentation.category.components.CategoryFloatingActionButton
import eu.kanade.presentation.category.components.CategoryRenameDialog
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.collections.immutable.toPersistentList
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.plus

class AnimeCategoryScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { AnimeCategoryScreenModel() }
        val state by model.state.collectAsState()
        val list = rememberLazyListState()
        val snackbar = remember { SnackbarHostState() }
        var creating by rememberSaveable { mutableStateOf(false) }
        var renaming by rememberSaveable { mutableStateOf<Category?>(null) }
        var deleting by rememberSaveable { mutableStateOf<Category?>(null) }
        val error = stringResource(MR.strings.internal_error)
        LaunchedEffect(state.failed) {
            if (state.failed) {
                snackbar.showSnackbar(error)
                model.clearError()
            }
        }
        Scaffold(
            topBar = { behavior ->
                AppBar(
                    title = stringResource(MR.strings.action_edit_categories),
                    navigateUp = navigator::pop,
                    scrollBehavior = behavior,
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                CategoryFloatingActionButton(
                    lazyListState = list,
                    onCreate = { creating = true },
                    modifier = Modifier.testTag("anime_category_add_button"),
                )
            },
        ) { padding ->
            val categories = state.categories
            when {
                categories == null -> LoadingScreen()
                categories.isEmpty() -> EmptyScreen(MR.strings.information_empty_category, Modifier.padding(padding))
                else -> ReorderableAnimeList(
                    entries = categories,
                    padding = padding + PaddingValues(bottom = 80.dp),
                    id = { it.id },
                    listState = list,
                    onMove = model::changeOrder,
                ) { category ->
                    val index = categories.indexOfFirst { it.id == category.id }
                    AnimeCategoryItem(
                        category = category,
                        canMoveUp = index > 0,
                        canMoveDown = index in 0 until categories.lastIndex,
                        onMove = { model.changeOrder(category, index + it) },
                        onRename = { renaming = category },
                        onHide = { model.hideCategory(category) },
                        onDelete = { deleting = category },
                    )
                }
            }
        }
        val names = remember(state.categories) { state.categories.orEmpty().map { it.name }.toPersistentList() }
        if (creating) {
            CategoryCreateDialog(
                onDismissRequest = { creating = false },
                onCreate = model::createCategory,
                categories = names,
            )
        }
        renaming?.let { category ->
            CategoryRenameDialog(
                onDismissRequest = { renaming = null },
                onRename = { model.renameCategory(category, it) },
                categories = names,
                category = category.name,
            )
        }
        deleting?.let { category ->
            CategoryDeleteDialog(
                onDismissRequest = { deleting = null },
                onDelete = { model.deleteCategory(category.id) },
                category = category.name,
            )
        }
    }
}
