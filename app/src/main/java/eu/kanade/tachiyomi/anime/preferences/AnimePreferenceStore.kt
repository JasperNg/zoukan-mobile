package eu.kanade.tachiyomi.anime.preferences

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/** Share the app's backed-up store while keeping manga settings and state completely separate. */
class AnimePreferenceStore(private val store: PreferenceStore) : PreferenceStore {

    override fun getString(key: String, defaultValue: String) = store.getString(key.scoped(), defaultValue)

    override fun getLong(key: String, defaultValue: Long) = store.getLong(key.scoped(), defaultValue)

    override fun getInt(key: String, defaultValue: Int) = store.getInt(key.scoped(), defaultValue)

    override fun getFloat(key: String, defaultValue: Float) = store.getFloat(key.scoped(), defaultValue)

    override fun getBoolean(key: String, defaultValue: Boolean) = store.getBoolean(key.scoped(), defaultValue)

    override fun getStringSet(key: String, defaultValue: Set<String>) = store.getStringSet(key.scoped(), defaultValue)

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ) = store.getObjectFromString(key.scoped(), defaultValue, serializer, deserializer)

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ) = store.getObjectFromInt(key.scoped(), defaultValue, serializer, deserializer)

    override fun getAll() = store.getAll().filterKeys { it == it.scoped() }

    internal companion object {
        private const val PREFIX = "anime_"

        fun key(key: String) = key.scoped()

        private fun String.scoped(): String = when {
            Preference.isAppState(this) -> Preference.appStateKey(removePrefix(Preference.appStateKey("")).scoped())
            Preference.isPrivate(this) -> Preference.privateKey(removePrefix(Preference.privateKey("")).scoped())
            startsWith(PREFIX) -> this
            else -> PREFIX + this
        }
    }
}
