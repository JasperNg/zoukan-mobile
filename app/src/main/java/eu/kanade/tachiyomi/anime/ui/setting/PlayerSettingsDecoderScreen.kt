package eu.kanade.tachiyomi.anime.ui.setting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.ui.player.DebandSettings
import eu.kanade.tachiyomi.ui.player.Debanding
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import kotlinx.collections.immutable.toImmutableMap
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object PlayerSettingsDecoderScreen : SearchableSettings {
    @Suppress("unused")
    private fun readResolve(): Any = PlayerSettingsDecoderScreen

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = AYMR.strings.pref_player_decoder

    @Composable
    override fun getPreferences(): List<Preference> {
        val decoderPreferences = remember { Injekt.get<DecoderPreferences>() }

        val tryHw = decoderPreferences.tryHWDecoding()
        val useGpuNext = decoderPreferences.gpuNext()
        val debanding = decoderPreferences.debanding()
        val yuv420p = decoderPreferences.useYUV420P()

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = tryHw,
                title = stringResource(AYMR.strings.pref_try_hw),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = useGpuNext,
                title = stringResource(AYMR.strings.pref_gpu_next_title),
                subtitle = stringResource(AYMR.strings.pref_gpu_next_subtitle),
            ),
            Preference.PreferenceItem.ListPreference(
                preference = debanding,
                entries = Debanding.entries.associateWith {
                    stringResource(it.stringRes)
                }.toImmutableMap(),
                title = stringResource(AYMR.strings.pref_debanding_title),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = yuv420p,
                title = stringResource(AYMR.strings.pref_use_yuv420p_title),
                subtitle = stringResource(AYMR.strings.pref_use_yuv420p_subtitle),
            ),
        ) + DebandSettings.entries.map { setting ->
            val preference = setting.preference(decoderPreferences)
            val value by preference.collectAsState()
            Preference.PreferenceItem.SliderPreference(
                value = value,
                title = stringResource(setting.stringRes),
                valueString = value.toString(),
                valueRange = setting.start..setting.end,
                steps = 0,
                onValueChanged = { preference.set(it) },
            )
        }
    }
}
