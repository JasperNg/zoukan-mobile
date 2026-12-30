package eu.kanade.tachiyomi.data.backup

import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore

// Persist primitive writes between calls, just as AndroidPreferenceStore does.
internal class BackupTestStore : PreferenceStore by InMemoryPreferenceStore() {
    private val values = mutableMapOf<String, InMemoryPreference<*>>()

    @Suppress("UNCHECKED_CAST")
    private fun <T> pref(key: String, default: T) =
        values.getOrPut(key) { InMemoryPreference(key, null, default) } as InMemoryPreference<T>

    override fun getInt(key: String, defaultValue: Int) = pref(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long) = pref(key, defaultValue)
    override fun getFloat(key: String, defaultValue: Float) = pref(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean) = pref(key, defaultValue)
    override fun getString(key: String, defaultValue: String) = pref(key, defaultValue)
    override fun getStringSet(key: String, defaultValue: Set<String>) = pref(key, defaultValue)
    override fun getAll() = values.filterValues { it.isSet() }.mapValues { it.value.get() }

    fun changeAll() {
        getAll().forEach { (key, old) ->
            when (old) {
                is String -> getString(key).set("changed")
                is Boolean -> getBoolean(key).set(!old)
                is Int -> getInt(key).set(999)
                is Long -> getLong(key).set(999L)
                is Float -> getFloat(key).set(0.1f)
                is Set<*> -> getStringSet(key).set(setOf("999"))
            }
        }
    }
}
