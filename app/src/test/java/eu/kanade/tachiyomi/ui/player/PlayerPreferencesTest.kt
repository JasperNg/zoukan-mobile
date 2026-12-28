package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.data.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.di.AnimePreferenceModule
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioChannels
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitleAssOverride
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class PlayerPreferencesTest {
    private val scope = InjektScope(DefaultRegistrar()).apply {
        addSingleton<PreferenceStore>(InMemoryPreferenceStore())
        importModule(AnimePreferenceModule())
    }

    @Test
    fun `playback defaults to the internal fullscreen player at normal speed`() {
        with(scope.get<PlayerPreferences>()) {
            playerSpeed().get() shouldBe 1f
            progressPreference().get() shouldBe 0.85f
            preserveWatchingPosition().get() shouldBe false
            switchOnFailure().get() shouldBe true
            playerFullscreen().get() shouldBe true
            defaultPlayerOrientationType().get() shouldBe PlayerOrientation.SensorLandscape
            aspectState().get() shouldBe VideoAspect.Fit
            enablePip().get() shouldBe true
            pipOnExit().get() shouldBe false
            alwaysUseExternalPlayer().get() shouldBe false
            externalPlayerPreference().get() shouldBe ""
            autoplayEnabled().get() shouldBe false
            enableSkipIntro().get() shouldBe true
            autoSkipIntro().get() shouldBe false
            aniSkipEnabled().get() shouldBe false
        }
    }

    @Test
    fun `existing reader choices do not override playback defaults`() {
        val store = InMemoryPreferenceStore(
            sequenceOf(
                InMemoryPreference("skip_filtered", false, true),
                InMemoryPreference("skip_dupe", true, false),
                InMemoryPreference("pref_player_speed", 1.5f, 1f),
            ),
        )
        with(PlayerPreferences(store)) {
            skipFiltered().get() shouldBe true
            skipDupe().get() shouldBe false
            playerSpeed().get() shouldBe 1.5f
        }
    }

    @Test
    fun `player preference groups resolve without initializing a player or server`() {
        with(scope.get<DecoderPreferences>()) {
            tryHWDecoding().get() shouldBe true
            gpuNext().get() shouldBe false
            debanding().get() shouldBe Debanding.None
        }
        with(scope.get<AudioPreferences>()) {
            audioChannels().get() shouldBe AudioChannels.AutoSafe
            audioChannels().get().value shouldBe "auto-safe"
            enablePitchCorrection().get() shouldBe true
            audioDelay().get() shouldBe 0
        }
        with(scope.get<GesturePreferences>()) {
            leftDoubleTapGesture().get() shouldBe SingleActionGesture.Seek
            centerDoubleTapGesture().get() shouldBe SingleActionGesture.PlayPause
            skipLengthPreference().get() shouldBe 10
        }
        with(scope.get<SubtitlePreferences>()) {
            subtitleFontSize().get() shouldBe 55
            subtitlesDelay().get() shouldBe 0
            overrideSubsASS().get() shouldBe SubtitleAssOverride.No
        }
        with(scope.get<AdvancedPlayerPreferences>()) {
            mpvConf().get() shouldBe ""
            mpvInput().get() shouldBe ""
            mpvUserFiles().get() shouldBe false
        }
        scope.get<TorrentServerPreferences>().trackers().get().isNotBlank() shouldBe true
    }
}
