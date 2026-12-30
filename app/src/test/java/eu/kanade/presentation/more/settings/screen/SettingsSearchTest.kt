package eu.kanade.presentation.more.settings.screen

import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.Preference.PreferenceItem.TextPreference
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsAdvancedScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsAudioScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsDecoderScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsGesturesScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsPlayerScreen
import eu.kanade.tachiyomi.anime.ui.setting.PlayerSettingsSubtitleScreen
import io.kotest.matchers.shouldBe
import kotlinx.collections.immutable.persistentListOf
import org.junit.jupiter.api.Test

class SettingsSearchTest {
    @Test
    fun `all six player pages are indexed once`() {
        listOf(
            PlayerSettingsPlayerScreen,
            PlayerSettingsGesturesScreen,
            PlayerSettingsDecoderScreen,
            PlayerSettingsSubtitleScreen,
            PlayerSettingsAudioScreen,
            PlayerSettingsAdvancedScreen,
        ).forEach { page -> settingScreens.count { it == page } shouldBe 1 }
    }

    @Test
    fun `exact match outranks more than ten partial matches`() {
        val rows = List(15) { TextPreference("Panel opacity $it") } +
            TextPreference("Panel opacity") + TextPreference("Disabled panel opacity", enabled = false)
        val index = listOf(SettingsData("Player", PlayerSettingsPlayerScreen, rows))
        val results = searchSettings(index, "PANEL OPACITY", isLtr = true)
        results.size shouldBe 16
        results.first().highlightKey shouldBe "Panel opacity"
        results.first().route shouldBe PlayerSettingsPlayerScreen
    }

    @Test
    fun `localized page and group names match in either direction`() {
        val group = Preference.PreferenceGroup("Gestes", preferenceItems = persistentListOf(TextPreference("Volume")))
        val index = listOf(SettingsData("Lecteur", PlayerSettingsGesturesScreen, listOf(group)))
        searchSettings(index, "lecteur", isLtr = true).single().breadcrumbs shouldBe "Lecteur > Gestes"
        searchSettings(index, "gestes", isLtr = false).single().breadcrumbs shouldBe "Gestes < Lecteur"
    }
}
