package eu.kanade.presentation.anime.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionStoresScreenModel
import mihon.domain.extension.anime.model.AnimeExtensionStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

@Composable
internal fun AnimeExtensionStoresContent(
    state: AnimeExtensionStoresScreenModel.State,
    navigateUp: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: (String) -> Unit,
    onAdd: () -> Unit,
    onDelete: (AnimeExtensionStore) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
    onCopy: (AnimeExtensionStore) -> Unit,
    onOpen: (String) -> Unit,
) {
    Scaffold(
        modifier = Modifier.testTag("anime_extension_stores"),
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.extensionStores),
                navigateUp = navigateUp,
                scrollBehavior = scrollBehavior,
                actions = {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !state.processing,
                        modifier = Modifier.testTag("anime_extension_stores_refresh_button"),
                    ) {
                        Icon(Icons.Outlined.Refresh, stringResource(MR.strings.action_webview_refresh))
                    }
                },
            )
        },
        floatingActionButton = {
            if (!state.processing) {
                ExtendedFloatingActionButton(
                    modifier = Modifier.testTag("anime_extension_stores_add_button"),
                    onClick = { onEdit("") },
                    icon = { Icon(Icons.Outlined.Add, null) },
                    text = { Text(stringResource(MR.strings.action_add)) },
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            if (state.processing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.error != null && state.input == null) {
                Text(state.error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            }
            when {
                state.stores == null -> LoadingScreen()
                state.stores.isEmpty() -> EmptyScreen(MR.strings.extensionStoresScreen_emptyLabel)
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                    items(state.stores, key = { it.indexUrl }) { store ->
                        ListItem(
                            modifier = Modifier.testTag("anime_extension_store_item"),
                            content = { Text(store.name) },
                            supportingContent = {
                                Column {
                                    Text(store.indexUrl, modifier = Modifier.testTag("anime_extension_store_url"))
                                    Row {
                                        if (store.contact.website.isNotBlank()) {
                                            TextButton(onClick = { onOpen(store.contact.website) }) {
                                                Text(stringResource(MR.strings.website))
                                            }
                                        }
                                        store.contact.discord?.takeIf { it.isNotBlank() }?.let { discord ->
                                            TextButton(onClick = { onOpen(discord) }) { Text("Discord") }
                                        }
                                    }
                                }
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { onCopy(store) }) {
                                        Icon(Icons.Outlined.ContentCopy, stringResource(MR.strings.action_copy_link))
                                    }
                                    IconButton(
                                        onClick = { onDelete(store) },
                                        enabled = !state.processing,
                                        modifier = Modifier.testTag("anime_extension_store_delete_button"),
                                    ) {
                                        Icon(Icons.Outlined.Delete, stringResource(MR.strings.action_delete))
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    if (state.input != null) {
        AlertDialog(
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            onDismissRequest = onDismiss,
            title = { Text(stringResource(MR.strings.extensionStoresScreen_addStore_title)) },
            text = {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth().testTag("anime_extension_store_url_input"),
                    value = state.input,
                    onValueChange = onEdit,
                    enabled = !state.processing,
                    label = { Text(stringResource(MR.strings.extensionStoresScreen_addStoreInput_inputLabel)) },
                    supportingText = {
                        Text(
                            when {
                                state.alreadyExists -> stringResource(MR.strings.extensionStoresScreen_addStore_alreadyExists)
                                state.error != null -> state.error
                                else -> "https://…/index.pb  ·  https://…/index.min.json"
                            },
                        )
                    },
                    isError = state.error != null || state.alreadyExists ||
                        (state.input.isNotBlank() && state.indexUrl == null),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("anime_extension_store_confirm_button"),
                    onClick = onAdd,
                    enabled = state.canAdd,
                ) {
                    Text(
                        stringResource(
                            if (state.processing) {
                                MR.strings.extensionStoresScreen_addStore_processing
                            } else {
                                MR.strings.action_add
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !state.processing) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
        )
    }
    state.deleting?.let { store ->
        AlertDialog(
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            onDismissRequest = onDismiss,
            title = { Text(stringResource(MR.strings.extensionStoresScreen_deleteStore_title)) },
            text = { Text(stringResource(MR.strings.extensionStoresScreen_deleteStore_body, store.name, store.indexUrl)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("anime_extension_store_confirm_delete_button"),
                    onClick = onConfirmDelete,
                    enabled = !state.processing,
                ) { Text(stringResource(MR.strings.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !state.processing) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
        )
    }
}
