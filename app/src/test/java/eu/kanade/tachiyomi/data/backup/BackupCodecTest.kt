package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeTracking
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtension
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupFlatMetadata
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.LegacyBackup
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchMetadata
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTag
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTitle
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import exh.source.KAVITA_IDS
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference

class BackupCodecTest {
    private val codec = BackupCodec()
    private val mangaSearch = BackupSavedSearch("Manga search", source = 1)
    private val animeSearch = BackupSavedSearch("Anime search", source = 2)
    private val mangaStore = BackupExtensionStore("manga", "Manga", signingKey = "M", contactWebsite = "")
    private val animeStore = BackupExtensionStore("anime", "Anime", signingKey = "A", contactWebsite = "")
    private val sample = Backup(
        backupManga = listOf(BackupManga(1, "/m"), BackupManga(1, "/n")),
        backupCategories = listOf(BackupCategory("Books")),
        backupSources = listOf(BackupSource("Comics", 1)),
        backupExtensionStores = listOf(mangaStore),
        backupSavedSearches = listOf(mangaSearch),
        backupFeeds = listOf(BackupFeed(1, savedSearch = mangaSearch)),
        backupAnime = listOf(
            BackupAnime(2, "/a", episodes = listOf(BackupEpisode("/e", "Pilot", seen = true))),
        ),
        backupAnimeCategories = listOf(BackupCategory("Shows")),
        backupAnimeSources = listOf(BackupSource("TV", 2)),
        backupAnimeExtensionStores = listOf(animeStore),
        backupExtensions = listOf(BackupExtension("pkg", byteArrayOf(-1, 0, 1))),
        backupCustomButton = listOf(BackupCustomButtons("Skip")),
        backupAnimeSavedSearches = listOf(animeSearch),
        backupAnimeFeeds = listOf(BackupFeed(2, savedSearch = animeSearch)),
    )

    @Test
    fun `each isolated section enables exactly its matching restore bit in the supported scopes`() {
        val shared = BackupPreference("theme", StringPreferenceValue("dark"))
        val login = shared.copy(key = "track_token_1")
        val cases = listOf(
            Backup(backupManga = sample.backupManga) to listOf(0, 0, null),
            Backup(backupAnime = sample.backupAnime) to listOf(0, null, 0),
            Backup(backupCategories = sample.backupCategories) to listOf(1, 1, null),
            Backup(backupAnimeCategories = sample.backupAnimeCategories) to listOf(1, null, 1),
            Backup(backupPreferences = listOf(shared)) to listOf(2, null, null),
            Backup(backupExtensionStores = sample.backupExtensionStores) to listOf(3, 3, null),
            Backup(backupAnimeExtensionStores = sample.backupAnimeExtensionStores) to listOf(3, null, 3),
            Backup(backupSourcePreferences = listOf(BackupSourcePreferences("source_1", listOf(shared)))) to listOf(4, null, null),
            Backup(backupSources = sample.backupSources, backupSavedSearches = listOf(mangaSearch)) to listOf(5, 5, null),
            Backup(backupSources = sample.backupSources, backupFeeds = sample.backupFeeds) to listOf(5, 5, null),
            Backup(backupAnimeSavedSearches = listOf(animeSearch)) to listOf(5, null, 5),
            Backup(backupAnimeFeeds = sample.backupAnimeFeeds) to listOf(5, null, 5),
            Backup(backupCustomButton = sample.backupCustomButton) to listOf(6, null, 6),
            Backup(backupExtensions = sample.backupExtensions) to listOf(null, null, null),
            Backup(backupPreferences = listOf(login)) to listOf(2, 8, 8),
        )
        val scopes = listOf(RestoreScope.UNIFIED, RestoreScope.MANGA_ONLY, RestoreScope.ANIME_ONLY)
        for ((data, expected) in cases) {
            val bytes = codec.encode(data, BackupScope.UNIFIED)
            for ((scope, bit) in scopes.zip(expected)) {
                val available = codec.decode(bytes, scope).availableOptions(scope)
                val bits = available.asBooleanArray()
                bits.indices.filter { bits[it] } shouldBe listOfNotNull(bit)
                available.canRestore() shouldBe (bit != null)
                available.canInstallExtensions() shouldBe (bit == 0 || bit == 3)
            }
        }
    }

    @Test
    fun `unified manga searches without manga entries never become anime searches`() {
        val data = sample.copy(backupManga = emptyList(), backupAnimeSavedSearches = emptyList(), backupAnimeFeeds = emptyList())
        for (legacy in listOf(true, false)) {
            val bytes = codec.encode(data, BackupScope.UNIFIED, legacy)
            for (scope in RestoreScope.entries) {
                val restored = codec.decode(bytes, scope)
                val manga = scope != RestoreScope.ANIME_ONLY
                restored.backupSavedSearches shouldBe if (manga) data.backupSavedSearches else emptyList()
                restored.backupFeeds shouldBe if (manga) data.backupFeeds else emptyList()
                restored.backupAnimeSavedSearches.isEmpty() shouldBe true
                restored.backupAnimeFeeds.isEmpty() shouldBe true
                restored.availableOptions(scope).savedSearchesFeeds shouldBe manga
            }
        }
    }

    @Test
    fun `validator excludes unusable settings logged out trackers and export only packages`() {
        val state = BackupPreference(Preference.appStateKey("temporary"), BooleanPreferenceValue(true))
        val token = BackupPreference("track_token_1", StringPreferenceValue("secret"))
        val ignored = Backup(
            backupPreferences = listOf(state, state.copy(key = "track_token_1"), state.copy(key = "extension_repos")),
            backupSourcePreferences = listOf(
                BackupSourcePreferences("invalid", listOf(token)),
                BackupSourcePreferences("source_1", listOf(state)),
            ),
            backupExtensions = sample.backupExtensions,
        )
        val loggedOut = Backup(
            backupPreferences = listOf(
                token.copy(value = StringPreferenceValue("")),
                state.copy(key = "pref_tracker_auth_expired_1"),
            ),
        )
        for (scope in RestoreScope.entries) {
            val bytes = codec.encode(ignored, BackupScope.UNIFIED)
            codec.decode(bytes, scope).availableOptions(scope).canRestore() shouldBe false
            if (scope != RestoreScope.UNIFIED) {
                val logout = codec.encode(loggedOut, BackupScope.UNIFIED)
                codec.decode(logout, scope).availableOptions(scope).canRestore() shouldBe false
            }
        }
        val valid = ignored.copy(
            backupPreferences = listOf(token),
            backupSourcePreferences = listOf(BackupSourcePreferences("source_1", listOf(token))),
        ).availableOptions(RestoreScope.UNIFIED)
        valid.sourceSettings shouldBe true
        valid.appSettings shouldBe true
        valid.trackerTokens shouldBe false
        valid.canInstallExtensions() shouldBe false
    }

    @Test
    fun `tracker warnings include both libraries once and respect the decoded scope`() {
        val data = Backup(
            backupManga = listOf(BackupManga(1, "/m", tracking = listOf(BackupTracking(1, 1), BackupTracking(60, 2)))),
            backupAnime = listOf(BackupAnime(2, "/a", tracking = listOf(BackupAnimeTracking(1), BackupAnimeTracking(101)))),
        )
        val bytes = codec.encode(data, BackupScope.UNIFIED)
        codec.decode(bytes).trackerIds() shouldBe setOf(1L, 60L, 101L)
        codec.decode(bytes, RestoreScope.MANGA_ONLY).trackerIds() shouldBe setOf(1L, 60L)
        codec.decode(bytes, RestoreScope.ANIME_ONLY).trackerIds() shouldBe setOf(1L, 101L)
    }

    @Test
    fun `Komikku export has no modern marker or anime fields`() {
        val bytes = codec.encode(sample, BackupScope.MANGA_ONLY)
        ProtoBuf.decodeFromByteArray<Marker>(bytes).legacy shouldBe true
        val raw = ProtoBuf.decodeFromByteArray<Backup>(bytes)
        raw.backupManga.map { it.url } shouldBe listOf("/m", "/n")
        raw.backupCategories.single().name shouldBe "Books"
        raw.backupSources.single().sourceId shouldBe 1L
        raw.backupExtensionStores shouldBe listOf(mangaStore)
        raw.backupSavedSearches shouldBe listOf(mangaSearch)
        raw.backupFeeds.single().savedSearch shouldBe mangaSearch
        raw.assertNoAnime()
        codec.decode(bytes, RestoreScope.ANIME_ONLY) shouldBe Backup()
    }

    @Test
    fun `Anikku export requires the false marker and puts anime searches and feeds at 600 and 610`() {
        val bytes = codec.encode(sample, BackupScope.ANIME_ONLY)
        val raw = ProtoBuf.decodeFromByteArray<Backup>(bytes)
        val anikku = ProtoBuf.decodeFromByteArray<Anikku>(bytes)
        anikku.legacy shouldBe false
        anikku.entries.single().episodes.single().seen shouldBe true
        anikku.stores.single().baseUrl shouldBe "anime"
        anikku.buttons.single().name shouldBe "Skip"
        anikku.searches.single() shouldBe animeSearch
        anikku.feeds.single().savedSearch shouldBe animeSearch
        raw.backupManga.isEmpty() shouldBe true
        raw.backupCategories.isEmpty() shouldBe true
        raw.backupSources.isEmpty() shouldBe true
        raw.backupExtensionStores.isEmpty() shouldBe true
        raw.backupAnimeSavedSearches.isEmpty() shouldBe true
        raw.backupAnimeFeeds.isEmpty() shouldBe true
        codec.decode(bytes, RestoreScope.MANGA_ONLY) shouldBe Backup()
        listOf(RestoreScope.UNIFIED, RestoreScope.ANIME_ONLY).forEach {
            codec.decode(bytes, it).backupAnimeSavedSearches shouldBe listOf(animeSearch)
            codec.decode(bytes, it).backupAnimeFeeds.single().savedSearch shouldBe animeSearch
        }
    }

    @Test
    fun `legacy 106 carries opaque APK bytes and 108 holds the manga repository`() {
        val bytes = codec.encode(sample, BackupScope.UNIFIED, legacy = true)
        val legacy = ProtoBuf.decodeFromByteArray<LegacyBackup>(bytes)
        legacy.backupMangaExtensionRepo.single().name shouldBe "Manga"
        legacy.backupExtensions.single().apk.toList() shouldBe listOf<Byte>(-1, 0, 1)
        codec.decode(bytes).backupExtensions.single().pkgName shouldBe "pkg"
        val manga = codec.decode(bytes, RestoreScope.MANGA_ONLY)
        manga.backupExtensionStores shouldBe listOf(mangaStore)
        manga.assertNoAnime()
        val anime = codec.decode(bytes, RestoreScope.ANIME_ONLY)
        anime.backupAnime.single().url shouldBe "/a"
        anime.backupAnimeExtensionStores shouldBe listOf(animeStore)
        anime.backupExtensions.isEmpty() shouldBe true
        anime.backupExtensionStores.isEmpty() shouldBe true
        anime.backupAnimeSavedSearches shouldBe listOf(animeSearch)
    }

    @Test
    fun `legacy anime cannot shadow a manga store at 106 and anime-only skips even malformed 106`() {
        val legacy = ProtoBuf.encodeToByteArray(LegacyBackup(backupAnime = sample.backupAnime))
        val combined = legacy + codec.encode(sample, BackupScope.MANGA_ONLY)
        codec.decode(combined, RestoreScope.MANGA_ONLY).backupExtensionStores shouldBe listOf(mangaStore)
        codec.decode(combined).backupExtensionStores shouldBe listOf(mangaStore)
        codec.decode(combined).backupExtensions.isEmpty() shouldBe true
        val broken = legacy + ProtoBuf.encodeToByteArray(InvalidStore(byteArrayOf(0x0a, 0x7f)))
        val anime = codec.decode(broken, RestoreScope.ANIME_ONLY)
        anime.backupAnime.single().url shouldBe "/a"
        anime.backupExtensionStores.isEmpty() shouldBe true
        anime.backupExtensions.isEmpty() shouldBe true
    }

    @Test
    fun `explicit 620 and 630 take priority even in the absence of manga`() {
        val bytes = ProtoBuf.encodeToByteArray(sample.copy(backupManga = emptyList()))
        val result = codec.decode(bytes, RestoreScope.ANIME_ONLY)
        result.backupAnimeSavedSearches shouldBe listOf(animeSearch)
        result.backupAnimeFeeds.single().savedSearch shouldBe animeSearch
    }

    @Test
    fun `nested fields outside the requested scope are never parsed`() {
        val malformed = byteArrayOf(0x0a, 0x7f)
        val manga = ProtoBuf.encodeToByteArray(sample.copy(backupAnime = emptyList())) +
            ProtoBuf.encodeToByteArray(InvalidAnime(malformed))
        codec.decode(manga, RestoreScope.MANGA_ONLY).backupManga.size shouldBe 2
        val anime = ProtoBuf.encodeToByteArray(sample.copy(backupManga = emptyList())) +
            ProtoBuf.encodeToByteArray(InvalidManga(malformed))
        codec.decode(anime, RestoreScope.ANIME_ONLY).backupAnime.single().url shouldBe "/a"
    }

    @Test
    fun `repository readers get a base URL and store readers recover the complete legacy URL`() {
        val store = BackupExtensionStore(
            indexUrl = "https://extensions.test/repo.json",
            name = "Catalog",
            badgeLabel = null,
            signingKey = "fingerprint",
            contactWebsite = "https://extensions.test",
            isLegacy = true,
        )
        val data = sample.copy(backupExtensionStores = listOf(store), backupAnimeExtensionStores = listOf(store))
        val anime = codec.encode(data, BackupScope.ANIME_ONLY)
        ProtoBuf.decodeFromByteArray<Anikku>(anime).stores.single().baseUrl shouldBe "https://extensions.test"
        codec.decode(anime).backupAnimeExtensionStores.single().storeUrl shouldBe store.indexUrl
        val dual = codec.encode(data, BackupScope.UNIFIED)
        val raw = ProtoBuf.decodeFromByteArray<Backup>(dual)
        raw.backupExtensionStores.single().indexUrl shouldBe "https://extensions.test"
        raw.backupAnimeExtensionStores.single().indexUrl shouldBe store.indexUrl
        codec.decode(dual).backupExtensionStores.single().storeUrl shouldBe store.indexUrl
        val books = codec.encode(data, BackupScope.MANGA_ONLY)
        codec.decode(books).backupExtensionStores.single() shouldBe store
    }

    @Test
    fun `source-only archives disambiguate searches and feeds even with no library entries`() {
        val noEntries = sample.copy(backupManga = emptyList(), backupAnime = emptyList())
        val manga = codec.encode(noEntries, BackupScope.MANGA_ONLY)
        val anime = codec.encode(noEntries, BackupScope.ANIME_ONLY)
        codec.decode(manga).backupSavedSearches shouldBe listOf(mangaSearch)
        codec.decode(manga, RestoreScope.ANIME_ONLY) shouldBe Backup()
        codec.decode(anime).backupAnimeSavedSearches shouldBe listOf(animeSearch)
        codec.decode(anime, RestoreScope.MANGA_ONLY) shouldBe Backup()
        val dual = codec.decode(codec.encode(noEntries, BackupScope.UNIFIED))
        dual.backupSavedSearches shouldBe listOf(mangaSearch)
        dual.backupAnimeSavedSearches shouldBe listOf(animeSearch)
        dual.backupFeeds.single().source shouldBe 1L
        dual.backupAnimeFeeds.single().source shouldBe 2L
        val ambiguous = ProtoBuf.encodeToByteArray(Backup(backupSavedSearches = listOf(animeSearch)))
        codec.decode(ambiguous, RestoreScope.MANGA_ONLY).backupSavedSearches.isEmpty() shouldBe true
        codec.decode(ambiguous, RestoreScope.ANIME_ONLY).backupAnimeSavedSearches.isEmpty() shouldBe true
    }

    @Test
    fun `independent legacy Anikku schema without tag 103 supports tag 15 filler and old repositories`() {
        val legacy = OldAnikku(
            entries = listOf(OldSeries(4, "/old", listOf(OldEpisode("/1", "Pilot", true)), "My title")),
            stores = listOf(Repo("https://old.example", "Old", null, "https://home.example", "key")),
            searches = listOf(animeSearch),
            feeds = listOf(BackupFeed(2, savedSearch = animeSearch)),
        )
        val bytes = ProtoBuf.encodeToByteArray(legacy)
        val restored = codec.decode(bytes, RestoreScope.ANIME_ONLY)
        val entry = restored.backupAnime.single()
        entry.customTitle shouldBe "My title"
        entry.episodes.single().fillermark shouldBe true
        restored.backupAnimeExtensionStores.single().storeUrl shouldBe "https://old.example/repo.json"
        restored.backupAnimeSavedSearches shouldBe listOf(animeSearch)
        restored.backupAnimeFeeds.single().savedSearch shouldBe animeSearch
        codec.decode(bytes, RestoreScope.MANGA_ONLY) shouldBe Backup()
    }

    @Test
    fun `Komikku flat metadata tags and titles survive a unified round trip`() {
        val flat = BackupFlatMetadata(
            BackupSearchMetadata("Uploader", "{}", null, 1),
            listOf(BackupSearchTag("Genre", "Drama", 2)),
            listOf(BackupSearchTitle("Alternate", 3)),
        )
        val data = sample.copy(backupManga = listOf(BackupManga(7, "/flat", flatMetadata = flat)))
        val bytes = codec.encode(data, BackupScope.UNIFIED)
        codec.decode(bytes, RestoreScope.MANGA_ONLY).backupManga.single().flatMetadata shouldBe flat
    }

    @Test
    fun `public server addresses do not offer a tracker login or overwrite a local endpoint`() {
        val address = BackupPreference("APIURL", StringPreferenceValue("https://example.invalid/api"))
        val source = BackupSourcePreferences("source_${KAVITA_IDS.first()}", listOf(address))
        val bytes = codec.encode(Backup(backupSourcePreferences = listOf(source)), BackupScope.UNIFIED)
        codec.decode(bytes).backupSourcePreferences shouldBe listOf(source)
        for (scope in listOf(RestoreScope.MANGA_ONLY, RestoreScope.ANIME_ONLY)) {
            val scoped = codec.decode(bytes, scope)
            scoped.backupSourcePreferences.isEmpty() shouldBe true
            scoped.availableOptions(scope).canRestore() shouldBe false
        }
    }

    @Test
    fun `scoped decode skips unsupported preference entries alongside a valid tracker`() {
        val token = BackupPreference("__PRIVATE_track_token_1", StringPreferenceValue("token"))
        val broken = byteArrayOf(0x0a, 0x7f)
        val apiKey = BackupPreference("APIKEY", StringPreferenceValue("key"))
        val source = "source_${KAVITA_IDS.first()}"
        val mixed = MixedSource(source, listOf(broken, ProtoBuf.encodeToByteArray(apiKey)))
        val bytes = ProtoBuf.encodeToByteArray(InvalidPreference(broken, mixed)) +
            ProtoBuf.encodeToByteArray(Backup(backupPreferences = listOf(token)))
        val manga = codec.decode(bytes, RestoreScope.MANGA_ONLY)
        manga.backupPreferences shouldBe listOf(token)
        manga.backupSourcePreferences shouldBe listOf(BackupSourcePreferences(source, listOf(apiKey)))
        codec.decode(bytes, RestoreScope.ANIME_ONLY).backupPreferences shouldBe listOf(token)
    }

    @Serializable
    private class InvalidPreference(@ProtoNumber(104) val bytes: ByteArray, @ProtoNumber(105) val source: MixedSource)

    @Serializable
    private class MixedSource(@ProtoNumber(1) val key: String, @ProtoNumber(2) val prefs: List<ByteArray>)

    private fun Backup.assertNoAnime() {
        backupAnime.isEmpty() shouldBe true
        backupAnimeCategories.isEmpty() shouldBe true
        backupAnimeSources.isEmpty() shouldBe true
        backupExtensions.isEmpty() shouldBe true
        backupAnimeExtensionStores.isEmpty() shouldBe true
        backupCustomButton.isEmpty() shouldBe true
        backupAnimeSavedSearches.isEmpty() shouldBe true
        backupAnimeFeeds.isEmpty() shouldBe true
    }

    @Serializable
    private class Marker(@ProtoNumber(500) val legacy: Boolean = true)

    @Serializable
    private class InvalidManga(@ProtoNumber(1) val bytes: ByteArray)

    @Serializable
    private class InvalidAnime(@ProtoNumber(501) val bytes: ByteArray)

    @Serializable
    private class InvalidStore(@ProtoNumber(106) val bytes: ByteArray)

    @Serializable
    private class OldAnikku(
        @ProtoNumber(3) val entries: List<OldSeries>,
        @ProtoNumber(107) val stores: List<Repo>,
        @ProtoNumber(600) val searches: List<BackupSavedSearch>,
        @ProtoNumber(610) val feeds: List<BackupFeed>,
    )

    @Serializable
    private class OldSeries(
        @ProtoNumber(1) val source: Long,
        @ProtoNumber(2) val url: String,
        @ProtoNumber(16) val episodes: List<OldEpisode>,
        @ProtoNumber(800) val customTitle: String,
    )

    @Serializable
    private class OldEpisode(
        @ProtoNumber(1) val url: String,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(15) val filler: Boolean,
    )

    @Serializable
    private class Anikku(
        @Required @ProtoNumber(500) val legacy: Boolean = false,
        @ProtoNumber(501) val entries: List<BackupAnime>,
        @ProtoNumber(505) val stores: List<Repo>,
        @ProtoNumber(506) val buttons: List<Button>,
        @ProtoNumber(600) val searches: List<BackupSavedSearch>,
        @ProtoNumber(610) val feeds: List<BackupFeed>,
    )

    @Serializable
    private class Repo(
        @ProtoNumber(1) val baseUrl: String,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val shortName: String?,
        @ProtoNumber(4) val website: String,
        @ProtoNumber(5) val signingKeyFingerprint: String,
    )

    @Serializable
    private class Button(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val favorite: Boolean,
        @ProtoNumber(3) val sort: Long,
        @ProtoNumber(4) val content: String,
        @ProtoNumber(5) val longPressContent: String,
        @ProtoNumber(6) val onStartup: String,
    )
}
