package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import exh.source.KAVITA_IDS
import exh.source.KOMGA_IDS
import exh.source.SUWAYOMI_IDS
import tachiyomi.core.common.preference.Preference

// Exact names only. In particular, never match app state, anime_ aliases or a suffix on a valid ID.
private val trackerKey = Regex(
    "(?:__PRIVATE_)?(?:pref_mangasync_username|pref_mangasync_password|track_token|pref_tracker_auth_expired)_([1-9]|60|101)",
)

internal fun trackerId(key: String) = trackerKey.matchEntire(key)?.groupValues?.get(1)?.toLong()

private fun expiryKey(id: Long) = Preference.privateKey("pref_tracker_auth_expired_$id")

/** Prefer a typed canonical key over its legacy spelling regardless of archive order. */
internal fun List<BackupPreference>.normalizeTrackers(
    scope: RestoreScope = RestoreScope.UNIFIED,
    resetExpiry: Boolean = false,
): List<BackupPreference> {
    val settings = linkedMapOf<String, BackupPreference>()
    val ids = mutableSetOf<Long>()
    for (pref in this) {
        val id = trackerId(pref.key)
        if (id == null) {
            if (scope == RestoreScope.UNIFIED) settings[pref.key] = pref
            continue
        }
        if (scope == RestoreScope.MANGA_ONLY && id == 101L) continue
        if (scope == RestoreScope.ANIME_ONLY && id > 5 && id != 101L) continue
        val private = Preference.isPrivate(pref.key)
        val key = if (private) pref.key else Preference.privateKey(pref.key)
        if (key == expiryKey(id)) {
            if (pref.value !is BooleanPreferenceValue) continue
        } else {
            if (pref.value !is StringPreferenceValue) continue
            ids += id
        }
        if (private || key !in settings) settings[key] = pref.copy(key = key)
    }
    if (resetExpiry) {
        for (id in ids) {
            val key = expiryKey(id)
            settings.putIfAbsent(key, BackupPreference(key, BooleanPreferenceValue(false)))
        }
    }
    return settings.values.toList()
}

// Extension-owned authentication fields, indexed by the exact preference file (never by display name).
internal val trackerSources = buildMap {
    KAVITA_IDS.forEach { put("source_$it", 8L) }
    KOMGA_IDS.forEach { put("source_$it", 6L) }
    SUWAYOMI_IDS.forEach { put("source_$it", 9L) }
}

private val sourceAuthKeys = mapOf(
    8L to setOf("APIURL", "APIKEY"),
    6L to setOf("Address", "Username", "Password", "API key"),
    9L to setOf("Server URL Address", "Login Mode", "Login (Basic Auth)", "Password (Basic Auth)"),
)

private val sourceSecrets = setOf("APIKEY", "Password", "API key", "Password (Basic Auth)")

private fun BackupSourcePreferences.trackerAuth(): BackupSourcePreferences? {
    val keys = sourceAuthKeys[trackerSources[sourceKey]] ?: return null
    val auth = prefs.filter { it.key in keys && it.value is StringPreferenceValue }
    // Public backups may contain only server addresses. Never point a local login at another
    // server just because a public URL or a login mode was present.
    val configured = auth.any { (key, value) ->
        key in sourceSecrets && (value as StringPreferenceValue).value.isNotBlank()
    }
    return if (configured) copy(prefs = auth) else null
}

internal fun Backup.scopedPreferences(scope: RestoreScope): Backup = when (scope) {
    RestoreScope.UNIFIED -> this
    else -> copy(
        // A logout can leave only empty credentials or expiry flags. Neither represents a login.
        backupPreferences = backupPreferences.normalizeTrackers(scope).filterNot {
            it.value is StringPreferenceValue && it.value.value.isBlank()
        }.takeIf { settings ->
            settings.any { (key, value) ->
                value is StringPreferenceValue && ("track_token_" in key || "pref_mangasync_password_" in key)
            }
        }.orEmpty(),
        backupSourcePreferences = if (scope == RestoreScope.MANGA_ONLY) {
            backupSourcePreferences.mapNotNull { it.trackerAuth() }
        } else {
            emptyList()
        },
    )
}
