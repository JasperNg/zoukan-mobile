package eu.kanade.tachiyomi.di

import eu.kanade.tachiyomi.data.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import uy.kohesive.injekt.api.InjektModule
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get

class AnimePreferenceModule : InjektModule {
    override fun InjektRegistrar.registerInjectables() {
        addSingletonFactory { PlayerPreferences(get()) }
        addSingletonFactory { AudioPreferences(get()) }
        addSingletonFactory { DecoderPreferences(get()) }
        addSingletonFactory { GesturePreferences(get()) }
        addSingletonFactory { SubtitlePreferences(get()) }
        addSingletonFactory { AdvancedPlayerPreferences(get()) }
        addSingletonFactory { TorrentServerPreferences(get()) }
    }
}
