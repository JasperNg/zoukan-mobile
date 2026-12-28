package eu.kanade.tachiyomi.anime.ui.setting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.anime.extension.interactor.RefreshAnimeExtensionStores
import eu.kanade.presentation.anime.setting.textSetting
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionUpdateJob
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.ui.browse.AnimeExtensionStoresScreen
import eu.kanade.tachiyomi.data.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.authenticate
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStoreCountAsFlow
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.ank.ANKMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsAnimeBrowseScreen : SearchableSettings {
    @Suppress("unused")
    private fun readResolve(): Any = SettingsAnimeBrowseScreen

    @Composable
    @ReadOnlyComposable
    override fun getTitleRes() = AYMR.strings.label_anime_sources

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val preferences = remember { Injekt.get<AnimePreferences>() }
        val sourcePreferences = remember { Injekt.get<AnimeSourcePreferences>() }
        val trackers = remember { Injekt.get<TorrentServerPreferences>().trackers() }
        val count by remember { Injekt.get<GetAnimeExtensionStoreCountAsFlow>()() }.collectAsState(0L)
        val scope = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }

        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(AYMR.strings.label_anime_extensions),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.extensionStores),
                        subtitle = pluralStringResource(MR.plurals.num_repos, count.toInt(), count),
                        onClick = { navigator.push(AnimeExtensionStoresScreen()) },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.autoUpdateExtensions(),
                        title = stringResource(MR.strings.channel_ext_updates),
                        subtitle = stringResource(MR.strings.update_12hour),
                        onValueChanged = {
                            AnimeExtensionUpdateJob.setupTask(context, it)
                            true
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.check_for_updates),
                        subtitle = if (checking) stringResource(MR.strings.loading) else null,
                        enabled = !checking && count > 0,
                        onClick = {
                            checking = true
                            scope.launch {
                                try {
                                    val manager = Injekt.get<AnimeExtensionManager>()
                                    Injekt.get<RefreshAnimeExtensionStores>()()
                                    manager.isInitialized.first { it }
                                    val updates = manager.installedExtensionsFlow.value.count { it.hasUpdate }
                                    if (updates == 0) {
                                        context.toast(MR.strings.update_check_no_new_updates)
                                    } else {
                                        context.toast(
                                            context.pluralStringResource(
                                                MR.plurals.update_check_notification_ext_updates,
                                                updates,
                                                updates,
                                            ),
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    context.toast(MR.strings.extension_api_error)
                                } finally {
                                    checking = false
                                }
                            }
                        },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(AYMR.strings.local_anime_source),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.showHiddenLocalFiles(),
                        title = stringResource(SYMR.strings.pref_local_source_hidden_folders),
                        subtitle = stringResource(SYMR.strings.pref_local_source_hidden_folders_summery),
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_category_nsfw_content),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = sourcePreferences.showNsfwSource(),
                        title = stringResource(MR.strings.pref_show_nsfw_source),
                        onValueChanged = {
                            (context as? FragmentActivity)?.authenticate(
                                title = context.stringResource(MR.strings.pref_category_nsfw_content),
                            ) == true
                        },
                    ),
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.parental_controls_info)),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(ANKMR.strings.pref_category_torrentserver),
                preferenceItems = persistentListOf(
                    textSetting(
                        preference = trackers,
                        title = stringResource(ANKMR.strings.pref_torrent_trackers),
                        multiline = true,
                        onSaved = { context.toast(MR.strings.requires_app_restart) },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(ANKMR.strings.pref_reset_torrent_trackers_string),
                        onClick = {
                            trackers.delete()
                            context.toast(MR.strings.requires_app_restart)
                        },
                    ),
                ),
            ),
        )
    }
}
