package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeHistoryPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeUpdatesPreferences
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import eu.kanade.tachiyomi.data.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.anime.domain.category.model.Category as AnimeCategory
import tachiyomi.anime.domain.source.service.SourceManager as AnimeSourceManager

class FullSettingsBackupTest {
    private val codec = BackupCodec()
    private val store = Store()
    private val anime = AnimePreferenceStore(store)
    private val sources = mapOf("source_17" to Store(), "source_29" to Store())
    private val mangaSource = mockk<ConfigurableSource> { every { id } returns 17L }
    private val animeSource = mockk<ConfigurableAnimeSource> { every { id } returns 29L }
    private val mangaManager = mockk<SourceManager> {
        every { isInitialized } returns MutableStateFlow(true)
        every { getAll() } returns listOf(mangaSource)
    }
    private val animeManager = mockk<AnimeSourceManager> {
        every { isInitialized } returns MutableStateFlow(true)
        every { getAll() } returns listOf(animeSource)
    }
    private val creator = PreferenceBackupCreator(mangaManager, store, { animeManager }) { sources.getValue(it).getAll() }
    private val restorer = PreferenceRestorer(
        context = mockk(),
        getCategories = mockk { coEvery { await() } returns listOf(Category(42, "Shared", 1, 0, false)) },
        preferenceStore = store,
        getAnimeCategories = { mockk { coEvery { await() } returns listOf(AnimeCategory(83, "Shared", 2, 0, false)) } },
        sourceStore = sources::getValue,
        accessible = { it == "content://local" },
    )
    private var scheduled = 0
    private val storage = store.getString(Preference.appStateKey("storage_dir"))

    private fun seed() {
        store.getString("pref_theme_mode_key").set("DARK")
        store.getInt("pref_color_theme").set(123)
        store.getBoolean(Preference.appStateKey("browse_anime")).set(true)
        store.getString("extension_installer").set("SHIZUKU")
        store.getBoolean("pref_reader_flash").set(true)
        store.getInt("pref_library_columns_portrait_key").set(4)
        store.getLong("long").set(12345678901L)
        AnimeLibraryPreferences(anime).portraitColumns().set(5)
        AnimeLibraryPreferences(anime).showUpdatingProgressBanner().set(false)
        AnimeHistoryPreferences(anime).usePanoramaCover().set(true)
        AnimeUpdatesPreferences(anime).filterExcludedScanlators().set(true)
        AnimeDownloadPreferences(anime).downloadNewChapters().set(true)
        AnimeSourcePreferences(anime).enabledLanguages().set(setOf("fr", "ja"))
        PlayerPreferences(store).progressPreference().set(0.7f)
        AudioPreferences(store).audioDelay().set(150)
        SubtitlePreferences(store).preferredSubLanguages().set("fr")
        DecoderPreferences(store).gpuNext().set(true)
        GesturePreferences(store).skipLengthPreference().set(25)
        AdvancedPlayerPreferences(store).mpvConf().set("keep-open=yes")
        TorrentServerPreferences(store).trackers().set("udp://example.invalid")
        sources.forEach { (key, source) -> source.getString("quality").set(key) }
        storage.set("content://other")
    }

    private suspend fun export(options: BackupOptions = BackupOptions(), scope: BackupScope = BackupScope.UNIFIED): Backup {
        val selected = creator.appendTo(Backup(), options.forScope(scope))
        return codec.decode(codec.encode(selected, scope))
    }

    private suspend fun restore(backup: Backup, options: RestoreOptions = RestoreOptions()) {
        restorer.restore(backup, options) { scheduled++ }
    }

    @Test
    fun `unified settings override existing values in all three files and keep inaccessible storage out`() = runTest {
        seed()
        val expected = store.getAll()
        val backup = export()
        backup.backupPreferences.map { it.key }.toSet() shouldBe expected.keys
        store.changeAll()
        sources.values.forEach { it.changeAll() }
        storage.set("content://local")
        store.getString("unrelated").set("keep")

        restore(backup)

        store.getAll() shouldBe expected + (storage.key() to "content://local") + ("unrelated" to "keep")
        sources.forEach { (key, source) -> source.getAll() shouldBe mapOf("quality" to key) }
        scheduled shouldBe 1
        val accessible = export()
        storage.set("content://other")
        restore(accessible)
        storage.get() shouldBe "content://local"
    }

    @Test
    fun `same category ids map by name within each library and replace stale sets`() = runTest {
        val manga = LibraryPreferences.categoryPreferenceKeys + DownloadPreferences.categoryPreferenceKeys +
            "discord_rpc_incognito_categories" - LibraryPreferences.DEFAULT_CATEGORY_PREF_KEY
        val library = AnimeLibraryPreferences(anime)
        val downloads = AnimeDownloadPreferences(anime)
        val animeSets = listOf(
            library.updateCategories(),
            library.updateCategoriesExclude(),
            library.filterCategoriesInclude(),
            library.filterCategoriesExclude(),
            downloads.removeExcludeCategories(),
            downloads.downloadNewChapterCategories(),
            downloads.downloadNewChapterCategoriesExclude(),
        )
        val default = store.getInt(LibraryPreferences.DEFAULT_CATEGORY_PREF_KEY)
        default.set(7)
        library.defaultCategory().set(7)
        manga.forEach { store.getStringSet(it).set(setOf("7", "0")) }
        animeSets.forEach { it.set(setOf("7", "0")) }
        val categories = listOf(BackupCategory("Shared", id = 7))
        val backup = export().copy(backupCategories = categories, backupAnimeCategories = categories)
        store.changeAll()
        restore(backup)
        default.get() shouldBe 42
        library.defaultCategory().get() shouldBe 83
        manga.forEach { store.getStringSet(it).get() shouldBe setOf("42", "0") }
        animeSets.forEach { it.get() shouldBe setOf("83", "0") }

        default.set(-1)
        library.defaultCategory().set(0)
        library.updateCategories().set(emptySet())
        val cleared = export()
        store.changeAll()
        restore(cleared)
        default.get() shouldBe -1
        library.defaultCategory().get() shouldBe 0
        library.updateCategories().get() shouldBe emptySet()
    }

    @Test
    fun `private settings require opt in including unprefixed credentials and source api keys`() = runTest {
        val privateKeys = setOf(
            "connection_sync_client_api_key",
            "connection_sync_client_host",
            "connection_webdav_url",
            "connection_webdav_username",
            "connection_webdav_password",
            "pref_connections_password_201",
            Preference.privateKey("track_token_1"),
            Preference.privateKey("anime_user"),
        )
        privateKeys.forEach { store.getString(it).set("secret") }
        store.getString(Preference.appStateKey("sql_password")).set("local")
        store.getString(Preference.appStateKey("installation_id")).set("local")
        sources.values.forEach { it.getString("APIKEY").set("secret") }
        val public = export()
        public.backupPreferences.isEmpty() shouldBe true
        public.backupSourcePreferences.isEmpty() shouldBe true
        val full = export(BackupOptions(privateSettings = true))
        full.backupPreferences.map { it.key }.toSet() shouldBe privateKeys
        full.backupSourcePreferences.map { it.sourceKey }.toSet() shouldBe sources.keys
        store.changeAll()
        sources.values.forEach { it.changeAll() }
        restore(full)
        privateKeys.forEach { store.getString(it).get() shouldBe "secret" }
        sources.values.forEach { it.getString("APIKEY").get() shouldBe "secret" }
    }

    @Test
    fun `single library exports and restores exclude both preference sections even for force enabled callers`() = runTest {
        seed()
        val forced = BackupOptions(appSettings = true, sourceSettings = true, privateSettings = true)
        val full = export(forced)
        store.changeAll()
        sources.values.forEach { it.changeAll() }
        val before = store.getAll()
        val sourceBefore = sources.mapValues { it.value.getAll() }
        for (scope in listOf(BackupScope.MANGA_ONLY, BackupScope.ANIME_ONLY)) {
            val options = forced.forScope(scope)
            (options.privateSettings || options.appSettings || options.sourceSettings) shouldBe false
            val exported = export(forced, scope)
            exported.backupPreferences.isEmpty() shouldBe true
            exported.backupSourcePreferences.isEmpty() shouldBe true
            val restoreScope = RestoreScope.valueOf(scope.name)
            val selected = RestoreOptions().forScope(restoreScope)
            restore(full, selected)
            for (legacy in listOf(false, true)) {
                val decoded = codec.decode(codec.encode(full, BackupScope.UNIFIED, legacy), restoreScope)
                decoded.backupPreferences.isEmpty() shouldBe true
                decoded.backupSourcePreferences.isEmpty() shouldBe true
                restore(decoded)
            }
            store.getAll() shouldBe before
            sources.mapValues { it.value.getAll() } shouldBe sourceBefore
            scheduled shouldBe 0
        }
    }

    @Test
    fun `source only restore cannot write app preferences and app only cannot change sources`() = runTest {
        seed()
        val backup = export()
        val diverted = BackupSourcePreferences("default", listOf(BackupPreference("theme", StringPreferenceValue("bad"))))
        store.changeAll()
        sources.values.forEach { it.changeAll() }
        val before = store.getAll()
        restore(backup.copy(backupSourcePreferences = backup.backupSourcePreferences + diverted), RestoreOptions(appSettings = false))
        store.getAll() shouldBe before
        sources.forEach { (key, source) -> source.getString("quality").get() shouldBe key }
        sources.values.forEach { it.changeAll() }
        restore(backup, RestoreOptions(sourceSettings = false))
        store.getString("pref_theme_mode_key").get() shouldBe "DARK"
        sources.values.forEach { it.getString("quality").get() shouldBe "changed" }
        scheduled shouldBe 2
    }

    // Persist primitive writes between calls, just as AndroidPreferenceStore does.
    private class Store : PreferenceStore by InMemoryPreferenceStore() {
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
}
