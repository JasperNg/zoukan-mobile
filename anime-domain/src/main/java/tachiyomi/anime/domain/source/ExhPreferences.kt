package tachiyomi.anime.domain.source

import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.core.common.preference.PreferenceStore

class ExhPreferences(
    private val preferenceStore: PreferenceStore,
) {
    // KMK -->
    fun appShouldAutoUpdate() = preferenceStore.getStringSet(
        "should_auto_update",
        setOf(
            LibraryPreferences.DEVICE_ONLY_ON_WIFI,
        ),
    )
    // KMK <--

    // SY -->

    fun logLevel() = preferenceStore.getInt("eh_log_level", 0)
}
