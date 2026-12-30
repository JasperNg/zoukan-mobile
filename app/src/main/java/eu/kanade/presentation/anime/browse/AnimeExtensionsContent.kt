package eu.kanade.presentation.anime.browse

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionsScreenModel
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import android.provider.Settings as AndroidSettings

@Composable
internal fun AnimeExtensionsContent(
    state: AnimeExtensionsScreenModel.State,
    contentPadding: PaddingValues,
    onStores: () -> Unit,
    onInstall: (AnimeExtension) -> Unit,
    onUninstall: (AnimeExtension) -> Unit,
    onTrust: (AnimeExtension.Untrusted) -> Unit,
    onCancel: (AnimeExtension) -> Unit,
) {
    val extensions = state.extensions
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = query.isNotEmpty()) { query = "" }
    var uninstall by remember { mutableStateOf<AnimeExtension?>(null) }
    var trust by remember { mutableStateOf<AnimeExtension.Untrusted?>(null) }
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (extensions == null) {
            if (state.error == null) LoadingScreen() else EmptyScreen(state.error)
            return@Column
        }
        val groups = remember(extensions, query) {
            listOf(
                MR.strings.ext_updates_pending to extensions.updates,
                MR.strings.ext_installed to extensions.installed,
                MR.strings.ext_untrusted to extensions.untrusted,
                MR.strings.migrationConfigScreen_availableHeader to extensions.available,
            ).mapNotNull { (title, list) ->
                val matches = list.filter {
                    it.name.contains(query.trim(), ignoreCase = true) || it.pkgName.contains(query.trim(), ignoreCase = true)
                }
                if (matches.isEmpty()) null else title to matches
            }
        }
        if (query.isNotEmpty() || groups.isNotEmpty()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text(stringResource(MR.strings.action_search_hint)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close, stringResource(MR.strings.action_cancel))
                        }
                    }
                },
                singleLine = true,
            )
        }
        if (groups.isEmpty()) {
            EmptyScreen(
                stringRes = MR.strings.no_results_found,
                help = {
                    FilledTonalButton(
                        modifier = Modifier.testTag("anime_extensions_open_stores"),
                        onClick = onStores,
                    ) { Text(stringResource(MR.strings.extensionStores)) }
                },
            )
        } else {
            LazyColumn {
                groups.forEach { (title, extensions) ->
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            ListGroupHeader(stringResource(title), count = extensions.size, modifier = Modifier.weight(1f))
                            if (title == MR.strings.ext_updates_pending) {
                                val pending = extensions.filterNot { it.pkgName in state.installs }
                                TextButton(
                                    modifier = Modifier.padding(end = 8.dp),
                                    enabled = pending.isNotEmpty(),
                                    onClick = { pending.forEach(onInstall) },
                                ) { Text(stringResource(MR.strings.ext_update_all)) }
                            }
                        }
                    }
                    items(extensions) { extension ->
                        ExtensionItem(
                            extension = extension,
                            step = state.installs[extension.pkgName],
                            onInstall = { onInstall(extension) },
                            onCancel = { onCancel(extension) },
                            onTrust = { trust = it },
                            onUninstall = { uninstall = extension },
                        )
                    }
                }
            }
        }
    }

    uninstall?.let { selected ->
        AlertDialog(
            title = { Text(stringResource(MR.strings.ext_confirm_remove)) },
            text = { Text(selected.name) },
            onDismissRequest = { uninstall = null },
            confirmButton = {
                TextButton(onClick = {
                    uninstall = null
                    onUninstall(selected)
                }) { Text(stringResource(MR.strings.ext_uninstall)) }
            },
            dismissButton = {
                TextButton(onClick = { uninstall = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
    trust?.let { selected ->
        AlertDialog(
            title = { Text(stringResource(MR.strings.untrusted_extension)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium)
                    Text(selected.pkgName + "\n" + selected.signatureHash, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(MR.strings.untrusted_extension_message))
                }
            },
            onDismissRequest = { trust = null },
            confirmButton = {
                TextButton(onClick = {
                    trust = null
                    onTrust(selected)
                }) { Text(stringResource(MR.strings.ext_trust)) }
            },
            dismissButton = {
                TextButton(onClick = { trust = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

@Composable
private fun ExtensionItem(
    extension: AnimeExtension,
    step: InstallStep?,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onTrust: (AnimeExtension.Untrusted) -> Unit,
    onUninstall: () -> Unit,
) {
    val context = LocalContext.current
    val language = LocaleHelper.getSourceDisplayName(extension.lang, LocalContext.current)
    val store = when (extension) {
        is AnimeExtension.Installed -> extension.store
        is AnimeExtension.Available -> extension.store
        is AnimeExtension.Untrusted -> null
    }
    ListItem(
        modifier = Modifier.testTag("anime_extension_item"),
        leadingContent = {
            if (extension is AnimeExtension.Untrusted) {
                Icon(Icons.Outlined.Warning, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
            } else {
                AsyncImage(
                    model = when (extension) {
                        is AnimeExtension.Installed -> extension.icon ?: R.mipmap.ic_default_source
                        is AnimeExtension.Available -> extension.iconUrl
                    },
                    contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.extraSmall),
                )
            }
        },
        content = { Text(extension.name) },
        supportingContent = {
            Column {
                Text(
                    listOfNotNull(language.takeIf(String::isNotEmpty), extension.versionName, store?.label)
                        .joinToString(" · "),
                )
                if (extension.isNsfw) {
                    Badge(containerColor = MaterialTheme.colorScheme.errorContainer) {
                        Text(stringResource(MR.strings.ext_nsfw_short), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
                if (extension is AnimeExtension.Installed && extension.isObsolete) {
                    Text(stringResource(MR.strings.ext_obsolete), color = MaterialTheme.colorScheme.error)
                }
                val status = when (step) {
                    InstallStep.Downloading -> MR.strings.ext_downloading
                    InstallStep.Pending -> MR.strings.ext_pending
                    InstallStep.Installing -> MR.strings.ext_installing
                    else -> null
                }
                if (status != null) Text(stringResource(status), color = MaterialTheme.colorScheme.primary)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step != null) {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Outlined.Close, stringResource(MR.strings.action_cancel))
                    }
                } else {
                    when (extension) {
                        is AnimeExtension.Available -> TextButton(
                            modifier = Modifier.testTag("anime_extension_install"),
                            onClick = onInstall,
                        ) { Text(stringResource(MR.strings.ext_install)) }
                        is AnimeExtension.Untrusted -> TextButton(
                            modifier = Modifier.testTag("anime_extension_trust"),
                            onClick = { onTrust(extension) },
                        ) { Text(stringResource(MR.strings.ext_trust)) }
                        is AnimeExtension.Installed -> if (extension.hasUpdate) {
                            TextButton(
                                modifier = Modifier.testTag("anime_extension_update"),
                                onClick = onInstall,
                            ) { Text(stringResource(MR.strings.ext_update)) }
                        }
                    }
                    if (extension is AnimeExtension.Installed && !extension.hasUpdate) {
                        IconButton(onClick = {
                            val uri = Uri.fromParts("package", extension.pkgName, null)
                            context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                        }) {
                            Icon(Icons.Outlined.Settings, stringResource(MR.strings.action_settings))
                        }
                    }
                    if (extension !is AnimeExtension.Available) {
                        IconButton(
                            modifier = Modifier.testTag("anime_extension_uninstall"),
                            onClick = onUninstall,
                        ) {
                            Icon(Icons.Outlined.Delete, stringResource(MR.strings.ext_uninstall))
                        }
                    }
                }
            }
        },
    )
}
