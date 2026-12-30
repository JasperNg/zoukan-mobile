// KMK -->
package eu.kanade.presentation.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.GetMissingLibraryExtensions
import eu.kanade.domain.extension.interactor.InstallMissingExtensions
import eu.kanade.domain.extension.interactor.MediaType
import eu.kanade.domain.extension.interactor.MissingExtensionsResult
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.more.settings.screen.SettingsAdvancedScreen
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionStoresScreen
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.extension.installer.ShizukuStatus
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun TabContent.withMissingExtensions(type: MediaType): TabContent {
    var open by remember(type) { mutableStateOf(false) }
    val action = AppBar.OverflowAction(stringResource(KMR.strings.missing_extensions_title)) { open = true }
    return copy(actions = (actions + action).toImmutableList()) { padding, snackbar ->
        val resolver = remember { Injekt.get<GetMissingLibraryExtensions>() }
        val results by remember(type) { resolver.observe(type) }.collectAsState(MissingExtensionsResult())
        val count = results.actionableCount
        Column(Modifier.padding(padding)) {
            if (count > 0) {
                val tag = if (type == MediaType.MANGA) "missing_extensions_banner" else "missing_anime_extensions_banner"
                Card(
                    onClick = { open = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (count == 1) {
                                stringResource(KMR.strings.missing_extensions_single)
                            } else {
                                stringResource(KMR.strings.missing_extensions_count, count)
                            },
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        TextButton(onClick = { open = true }) { Text(stringResource(KMR.strings.missing_extensions_review)) }
                    }
                }
            }
            content(PaddingValues(0.dp), snackbar)
        }
        if (open) MissingExtensionsDialog(type, resolver, results) { open = false }
    }
}

@Composable
internal fun MissingExtensionsDialog(
    type: MediaType,
    resolver: GetMissingLibraryExtensions,
    observed: MissingExtensionsResult,
    dismiss: () -> Unit,
) {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    val installer = remember { Injekt.get<InstallMissingExtensions>() }
    val progress by installer.progress.collectAsState()
    val mode = remember { Injekt.get<BasePreferences>().extensionInstaller.get() }
    val ready = mode == BasePreferences.ExtensionInstaller.SHIZUKU && ShizukuStatus.isReady()
    val filter = if (type == MediaType.MANGA) RestoreScope.MANGA_ONLY else RestoreScope.ANIME_ONLY
    var result by remember(observed) { mutableStateOf(observed) }
    var checking by remember { mutableStateOf(true) }
    var checkFailed by remember { mutableStateOf(false) }
    var excluded by remember { mutableStateOf(emptySet<String>()) }
    var job by remember { mutableStateOf<Job?>(null) }
    val selected = result.installable.filterNot { it.pkgName in excluded }
    LaunchedEffect(filter) {
        try {
            installer.refresh(filter)
            result = resolver.await(filter)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            checkFailed = true
        } finally {
            checking = false
        }
    }
    AlertDialog(
        modifier = Modifier.testTag("missing_extensions_dialog"),
        onDismissRequest = { if (job == null) dismiss() },
        title = { Text(stringResource(KMR.strings.missing_extensions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(mode.titleRes), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(
                        when {
                            ready -> KMR.strings.missing_extensions_ready
                            mode == BasePreferences.ExtensionInstaller.SHIZUKU -> KMR.strings.missing_extensions_not_ready
                            else -> KMR.strings.missing_extensions_setup
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (!ready) {
                    TextButton(enabled = job == null, onClick = {
                        dismiss()
                        navigator.push(SettingsAdvancedScreen)
                    }) { Text(stringResource(MR.strings.pref_category_advanced)) }
                }
                if (checking || job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (checkFailed) {
                    Text(stringResource(KMR.strings.missing_extensions_error), color = MaterialTheme.colorScheme.error)
                }
                if (progress.isRunning) {
                    Text(stringResource(KMR.strings.missing_extensions_progress, progress.current, progress.total, progress.currentName))
                }
                if (progress.failedPackages.isNotEmpty()) {
                    Text(
                        stringResource(KMR.strings.missing_extensions_failed, progress.failedPackages.joinToString()),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!checking && !checkFailed && result.actionableCount == 0 && result.unavailable.isEmpty()) {
                        item { Text(stringResource(KMR.strings.missing_extensions_empty)) }
                    }
                    items(result.installable, key = { it.pkgName }) { item ->
                        val checked = item.pkgName !in excluded
                        Row(
                            Modifier.fillMaxWidth().toggleable(checked, enabled = job == null, role = Role.Checkbox) {
                                excluded = if (it) excluded - item.pkgName else excluded + item.pkgName
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall)
                                Text(item.matchedSourceNames.joinToString(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (result.untrusted.isNotEmpty()) {
                        item { Text(stringResource(MR.strings.ext_untrusted), style = MaterialTheme.typography.titleSmall) }
                        items(result.untrusted) { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.name)
                                    Text(item.signatureHash, style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(enabled = job == null && !checking, onClick = {
                                    scope.launch { installer.trustUntrusted(item) }
                                }) { Text(stringResource(MR.strings.ext_trust)) }
                            }
                        }
                    }
                    if (result.unavailable.isNotEmpty()) {
                        item {
                            Text(stringResource(KMR.strings.missing_extensions_unavailable), style = MaterialTheme.typography.titleSmall)
                            TextButton(enabled = job == null, onClick = {
                                dismiss()
                                navigator.push(if (type == MediaType.MANGA) ExtensionStoresScreen() else AnimeExtensionStoresScreen())
                            }) { Text(stringResource(MR.strings.extensionStores)) }
                        }
                        items(result.unavailable) { Text(it.sourceName) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !checking && !checkFailed && job == null && selected.isNotEmpty(),
                onClick = {
                    job = scope.launch {
                        try {
                            installer.install(selected)
                        } finally {
                            job = null
                        }
                    }
                },
            ) { Text(stringResource(KMR.strings.missing_extensions_install)) }
        },
        dismissButton = {
            TextButton(onClick = { job?.cancel() ?: dismiss() }) {
                Text(stringResource(if (job == null) MR.strings.action_close else MR.strings.action_cancel))
            }
        },
    )
}
// KMK <--
