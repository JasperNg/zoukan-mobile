package eu.kanade.tachiyomi.anime.ui.setting

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource

object SettingsPlayerScreen : SearchableSettings {
    @Suppress("unused")
    private fun readResolve(): Any = SettingsPlayerScreen

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.label_player_settings

    @Composable
    override fun getPreferences(): List<Preference> {
        val navigator = LocalNavigator.currentOrThrow

        fun section(title: String, summary: String, icon: ImageVector, screen: () -> Screen) =
            Preference.PreferenceItem.CustomPreference(title) {
                TextPreferenceWidget(
                    title = title,
                    subtitle = summary,
                    icon = icon,
                    onPreferenceClick = { navigator.push(screen()) },
                )
            }

        return listOf(
            section(
                title = stringResource(AYMR.strings.pref_player_internal),
                summary = stringResource(AYMR.strings.pref_player_internal_summary),
                icon = Icons.Outlined.PlayCircleOutline,
            ) { PlayerSettingsPlayerScreen },
            section(
                title = stringResource(AYMR.strings.pref_player_gestures),
                summary = stringResource(AYMR.strings.pref_player_gestures_summary),
                icon = Icons.Outlined.Gesture,
            ) { PlayerSettingsGesturesScreen },
            section(
                title = stringResource(AYMR.strings.pref_player_decoder),
                summary = stringResource(AYMR.strings.pref_player_decoder_summary),
                icon = Icons.Outlined.Memory,
            ) { PlayerSettingsDecoderScreen },
            section(
                title = stringResource(AYMR.strings.pref_player_subtitle),
                summary = stringResource(AYMR.strings.pref_player_subtitle_summary),
                icon = Icons.Outlined.Subtitles,
            ) { PlayerSettingsSubtitleScreen },
            section(
                title = stringResource(AYMR.strings.pref_player_audio),
                summary = stringResource(AYMR.strings.pref_player_audio_summary),
                icon = Icons.Outlined.Audiotrack,
            ) { PlayerSettingsAudioScreen },
            section(
                title = stringResource(AYMR.strings.pref_player_custom_button),
                summary = stringResource(AYMR.strings.pref_player_custom_button_summary),
                icon = Icons.Outlined.Terminal,
            ) { CustomButtonsScreen() },
            section(
                title = stringResource(AYMR.strings.pref_player_advanced),
                summary = stringResource(AYMR.strings.pref_player_advanced_summary),
                icon = Icons.Outlined.Code,
            ) { PlayerSettingsAdvancedScreen },
        )
    }
}
