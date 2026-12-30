package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import tachiyomi.core.common.preference.Preference

internal val storageDirectoryKeys = setOf(
    Preference.appStateKey("storage_dir"),
    Preference.appStateKey("anime_storage_dir"),
)

// These user choices predate the distinction between portable settings and transient state.
// Keep their on-device keys so existing installations and observers continue to work.
private val portableState = storageDirectoryKeys + listOf(
    "pref_downloaded_only",
    "incognito_mode",
    "updates_anime",
    "history_anime",
    "browse_anime",
    "has_filters_toggle_state",
    "global_search_pinned_toggle_state",
    "pref_show_updating_progress_banner_key",
    "anime_pref_show_updating_progress_banner_key",
    "pref_show_restoring_progress_banner_key",
    "anime_pref_show_restoring_progress_banner_key",
    "pref_show_syncing_progress_banner_key",
).map { Preference.appStateKey(it) }

internal fun isAppSetting(key: String) = if (Preference.isAppState(key)) {
    key in portableState
} else {
    key != "sync_privateSettings" && key != "privateSettings" && key != "sync_etag" &&
        key != "ext_updates_count" && key != "extension_repos"
}

private val sourceKeyPattern = Regex("source_-?[0-9]+")

// Validation and restore must agree on which preference files an archive may address.
internal fun BackupSourcePreferences.restorablePreferences() =
    if (sourceKeyPattern.matches(sourceKey)) prefs.filterNot { Preference.isAppState(it.key) } else emptyList()

// SyncYomi, WebDAV, connection services and extensions (e.g. Kavita's APIKEY) also
// use unprefixed credentials. Keep their actual keys intact for older installations.
private val syncEndpoints = setOf("connection_sync_client_host", "connection_webdav_url", "sync_client_host", "webdav_url")
private val credentialKey = Regex(
    "api[ _-]?key|token|password|passwd|user[ _-]?name|secret|cookie|credential|authorization|session[ _-]?id|pass[ _-]?hash",
    RegexOption.IGNORE_CASE,
)

internal fun isPrivateSetting(key: String) =
    Preference.isPrivate(key) || key in syncEndpoints || credentialKey.containsMatchIn(key) ||
        trackerId(key) != null || key == "Login (Basic Auth)" || key == "Custom HTTP headers"
