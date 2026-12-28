package eu.kanade.tachiyomi.anime.ui.setting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import eu.kanade.presentation.anime.setting.textSetting
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import tachiyomi.i18n.animiru.AMMR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object PlayerSettingsSubtitleScreen : SearchableSettings {
    @Suppress("unused")
    private fun readResolve(): Any = PlayerSettingsSubtitleScreen

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.pref_player_subtitle

    @Composable
    override fun getPreferences(): List<Preference> {
        val subtitlePreferences = remember { Injekt.get<SubtitlePreferences>() }

        val langPref = subtitlePreferences.preferredSubLanguages()
        val whitelist = subtitlePreferences.subtitleWhitelist()
        val blacklist = subtitlePreferences.subtitleBlacklist()
        val blackBars = subtitlePreferences.subtitleBlackBars()
        val systemFonts = subtitlePreferences.subtitleSystemFonts

        return listOf(
            textSetting(
                preference = langPref,
                title = stringResource(AYMR.strings.pref_player_subtitle_lang),
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_lang_info),
                language = true,
            ),
            textSetting(
                preference = whitelist,
                title = stringResource(AYMR.strings.pref_player_subtitle_whitelist),
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_whitelist_info),
            ),
            textSetting(
                preference = blacklist,
                title = stringResource(AYMR.strings.pref_player_subtitle_blacklist),
                dialogSubtitle = stringResource(AYMR.strings.pref_player_subtitle_blacklist_info),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = blackBars,
                title = stringResource(AMMR.strings.player_pref_subtitle_black_bars),
                subtitle = stringResource(AMMR.strings.player_pref_subtitle_black_bars_summary),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = systemFonts,
                title = stringResource(AMMR.strings.player_pref_subtitle_system_fonts),
            ),
        )
    }
}
