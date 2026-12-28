package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.util.system.WebViewUtil
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class NetworkPreferences(
    preferenceStore: PreferenceStore,
) {

    /* KMK --> fun verboseLogging(): Preference<Boolean> {
        return preferenceStore.getBoolean("verbose_logging", verboseLogging)
    } KMK <-- */

    val dohProvider: Preference<Int> = preferenceStore.getObjectFromInt(
        key = "doh_provider",
        defaultValue = -1,
        serializer = { it },
        // ID 2 was retired. Preserve all other provider IDs in existing backups.
        deserializer = { if (it == 2) -1 else it },
    )

    val defaultUserAgent: Preference<String> = preferenceStore.getString(
        "default_user_agent",
        WebViewUtil.getDefaultUserAgent(),
    )
}
