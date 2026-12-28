package eu.kanade.tachiyomi.anime.preferences

import tachiyomi.core.common.preference.Preference
import java.util.Locale

typealias AnimeLibraryPreferences = tachiyomi.anime.domain.library.service.LibraryPreferences
typealias AnimeDownloadPreferences = tachiyomi.anime.domain.download.service.DownloadPreferences
typealias AnimeHistoryPreferences = tachiyomi.anime.domain.history.service.HistoryPreferences
typealias AnimeUpdatesPreferences = tachiyomi.anime.domain.updates.service.UpdatesPreferences

class AnimePreferences(private val store: AnimePreferenceStore) {
    fun showHiddenLocalFiles() = store.getBoolean("show_hidden_local_files")

    fun autoUpdateExtensions() = store.getBoolean("auto_update_extensions", true)

    fun trackEpisodes() = store.getBoolean("track_episodes", true)
}

class AnimeSourcePreferences(private val store: AnimePreferenceStore) {
    fun enabledLanguages() = store.getStringSet("source_languages", setOf("all", "other", "en", Locale.getDefault().language))

    fun disabledAnimeSources() = store.getStringSet("hidden_catalogues")

    fun pinnedSources() = store.getStringSet("pinned_sources")

    fun showNsfwSource() = store.getBoolean("show_nsfw_source", true)

    fun trustedExtensions() = store.getStringSet(Preference.appStateKey("trusted_extensions"))

    fun animeExtensionUpdatesCount() = store.getInt(Preference.appStateKey("ext_updates_count"))
}
