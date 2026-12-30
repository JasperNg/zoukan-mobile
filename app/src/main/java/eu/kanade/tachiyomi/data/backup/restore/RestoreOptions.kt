package eu.kanade.tachiyomi.data.backup.restore

import dev.icerock.moko.resources.StringResource
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR

data class RestoreOptions(
    val libraryEntries: Boolean = true,
    val categories: Boolean = true,
    val appSettings: Boolean = true,
    val extensionStores: Boolean = true,
    val sourceSettings: Boolean = true,
    // SY -->
    val savedSearchesFeeds: Boolean = true,
    // SY <--
    val customButtons: Boolean = true,
    // KMK -->
    val installMissingExtensions: Boolean = false,
    // KMK <--
    val trackerTokens: Boolean = false,
) {

    fun asBooleanArray() = booleanArrayOf(
        libraryEntries,
        categories,
        appSettings,
        extensionStores,
        sourceSettings,
        // SY -->
        savedSearchesFeeds,
        // SY <--
        customButtons,
        // KMK -->
        installMissingExtensions,
        // KMK <--
        trackerTokens,
    )

    fun canInstallExtensions() = libraryEntries || extensionStores

    fun forScope(scope: RestoreScope) = copy(
        trackerTokens = scope != RestoreScope.UNIFIED && trackerTokens,
        appSettings = scope == RestoreScope.UNIFIED && appSettings,
        sourceSettings = scope == RestoreScope.UNIFIED && sourceSettings,
        customButtons = scope != RestoreScope.MANGA_ONLY && customButtons,
        installMissingExtensions = canInstallExtensions() && installMissingExtensions,
    )

    fun canRestore() =
        libraryEntries ||
            categories ||
            appSettings ||
            extensionStores ||
            sourceSettings /* SY --> */ ||
            savedSearchesFeeds || customButtons || trackerTokens

    companion object {
        val options = persistentListOf(
            Entry(
                label = KMR.strings.backup_tracker_tokens,
                getter = RestoreOptions::trackerTokens,
                setter = { options, enabled -> options.copy(trackerTokens = enabled) },
            ),
            Entry(
                label = MR.strings.label_library,
                getter = RestoreOptions::libraryEntries,
                setter = { options, enabled -> options.copy(libraryEntries = enabled) },
            ),
            Entry(
                label = MR.strings.categories,
                getter = RestoreOptions::categories,
                setter = { options, enabled -> options.copy(categories = enabled) },
            ),
            Entry(
                label = MR.strings.app_settings,
                getter = RestoreOptions::appSettings,
                setter = { options, enabled -> options.copy(appSettings = enabled) },
            ),
            Entry(
                label = MR.strings.extensionStores,
                getter = RestoreOptions::extensionStores,
                setter = { options, enabled -> options.copy(extensionStores = enabled) },
            ),
            Entry(
                label = MR.strings.source_settings,
                getter = RestoreOptions::sourceSettings,
                setter = { options, enabled -> options.copy(sourceSettings = enabled) },
            ),
            Entry(
                label = KMR.strings.backup_custom_buttons,
                getter = RestoreOptions::customButtons,
                setter = { options, enabled -> options.copy(customButtons = enabled) },
            ),
            // SY -->
            Entry(
                // KMK-->
                label = KMR.strings.saved_searches_feeds,
                // KMK <--
                getter = RestoreOptions::savedSearchesFeeds,
                setter = { options, enabled -> options.copy(savedSearchesFeeds = enabled) },
            ),
            // SY <--
        )

        fun fromBooleanArray(array: BooleanArray) = RestoreOptions(
            libraryEntries = array[0],
            categories = array[1],
            appSettings = array[2],
            extensionStores = array[3],
            sourceSettings = array[4],
            // SY -->
            savedSearchesFeeds = array[5],
            // SY <--
            customButtons = array.getOrElse(6) { true },
            // KMK -->
            installMissingExtensions = array.getOrElse(7) { false },
            // KMK <--
            trackerTokens = array.getOrElse(8) { false },
        )
    }

    data class Entry(
        val label: StringResource,
        val getter: (RestoreOptions) -> Boolean,
        val setter: (RestoreOptions, Boolean) -> RestoreOptions,
    )
}
