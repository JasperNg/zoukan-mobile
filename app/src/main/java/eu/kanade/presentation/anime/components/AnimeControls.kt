package eu.kanade.presentation.anime.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarTitle
import kotlinx.coroutines.launch
import tachiyomi.anime.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun AnimeAction(
    icon: ImageVector,
    description: String,
    tag: String,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
        Icon(icon, description, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

@Composable
internal fun AnimeSearchBar(
    title: String,
    tag: String,
    query: String?,
    onQueryChange: (String?) -> Unit,
    onSearch: ((String) -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    BackHandler(enabled = query != null) { onQueryChange(null) }
    AppBar(
        titleContent = {
            if (query == null) {
                AppBarTitle(title)
            } else {
                val focus = remember { FocusRequester() }
                val manager = LocalFocusManager.current
                val field = remember { TextFieldState(initialText = query) }
                val currentQuery by rememberUpdatedState(query)
                val update by rememberUpdatedState(onQueryChange)
                LaunchedEffect(query) {
                    if (field.text.toString() != query) field.setTextAndPlaceCursorAtEnd(query)
                }
                LaunchedEffect(field) {
                    focus.requestFocus()
                    snapshotFlow { field.text.toString() }.collect { if (it != currentQuery) update(it) }
                }
                BasicTextField(
                    state = field,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("$tag.search.input"),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = {
                        manager.clearFocus()
                        val text = field.text.toString().trim()
                        if (text.isNotEmpty()) onSearch?.invoke(text)
                    },
                    decorator = { input ->
                        Box {
                            if (field.text.isEmpty()) {
                                Text(
                                    stringResource(MR.strings.action_search_hint),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            input()
                        }
                    },
                )
            }
        },
        navigateUp = if (query != null) ({ onQueryChange(null) }) else null,
        navigationIcon = Icons.AutoMirrored.Outlined.ArrowBack,
        actions = {
            if (query == null) {
                AnimeAction(Icons.Outlined.Search, stringResource(MR.strings.action_search), "$tag.search") {
                    onQueryChange("")
                }
            } else if (query.isNotEmpty()) {
                AnimeAction(Icons.Outlined.Close, stringResource(MR.strings.action_reset), "$tag.search.clear") {
                    onQueryChange("")
                }
            }
            actions()
        },
    )
}

@Composable
internal fun AnimeModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Material3 derives both system bar icon styles from the sheet content color.
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.onSurfaceVariant) },
        content = content,
    )
}

@Composable
internal fun rememberAnimeSheetState(canDismiss: () -> Boolean = { true }) = rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    confirmValueChange = { it != SheetValue.Hidden || canDismiss() },
)

@Composable
internal fun AnimeSettingsSheet(tag: String, onDismiss: () -> Unit, content: @Composable (Int) -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    AnimeModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberAnimeSheetState(),
        modifier = Modifier.testTag(tag),
    ) {
        PrimaryTabRow(selectedTabIndex = pager.currentPage) {
            listOf(MR.strings.action_filter, MR.strings.action_sort, MR.strings.action_display).forEachIndexed { i, id ->
                Tab(
                    selected = i == pager.currentPage,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    text = { Text(stringResource(id)) },
                    modifier = Modifier.testTag("$tag.tab.$i"),
                )
            }
        }
        HorizontalPager(state = pager, verticalAlignment = Alignment.Top) { page ->
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            ) {
                content(page)
            }
        }
    }
}

@Composable
internal fun AnimeBottomActions(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            content = content,
        )
    }
}

/** Only changed memberships are sent back. Mixed and hidden categories remain untouched. */
@Composable
internal fun AnimeCategoryDialog(
    categories: List<Category>,
    memberships: List<Collection<Long>>,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)?,
    onConfirm: (Map<Long, Boolean>) -> Unit,
) {
    var changes by rememberSaveable { mutableStateOf(mapOf<Long, Boolean>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("anime.categories"),
        title = { Text(stringResource(AYMR.strings.action_edit_anime_categories)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (categories.isEmpty()) Text(stringResource(MR.strings.information_empty_category_dialog))
                categories.forEach { category ->
                    val id = category.id
                    val count = memberships.count { id in it }
                    val initial = when (count) {
                        0 -> ToggleableState.Off
                        memberships.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    }
                    val value = changes[id]?.let { ToggleableState(it) } ?: initial
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("anime.category.$id")
                            .triStateToggleable(state = value, role = Role.Checkbox) {
                                changes = when {
                                    value == ToggleableState.Off && initial == ToggleableState.Indeterminate ->
                                        changes - id
                                    else -> changes + (id to (value != ToggleableState.On))
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        TriStateCheckbox(state = value, onClick = null)
                        Text(category.name)
                    }
                }
                if (onEdit != null) {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("anime.categories.edit")) {
                        Text(stringResource(MR.strings.action_edit_categories))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(changes) }, modifier = Modifier.testTag("anime.categories.apply")) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = { AnimeCancelButton(onDismiss) },
    )
}

@Composable
internal fun AnimeCancelButton(onDismiss: () -> Unit) {
    TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
}

@Composable
internal fun AnimeConfirmDialog(
    title: String,
    text: String,
    tag: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("$tag.confirm")) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = { AnimeCancelButton(onDismiss) },
    )
}

@Composable
internal fun AnimeEmpty(message: String, action: @Composable () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action()
    }
}
