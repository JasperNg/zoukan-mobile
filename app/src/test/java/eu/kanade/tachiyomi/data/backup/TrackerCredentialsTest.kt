package eu.kanade.tachiyomi.data.backup

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncService
import exh.source.KAVITA_IDS
import exh.source.KOMGA_IDS
import exh.source.SUWAYOMI_IDS
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test

class TrackerCredentialsTest {
    private val codec = BackupCodec()
    private val kavita = "source_${KAVITA_IDS.first()}"
    private val komga = "source_${KOMGA_IDS.first()}"
    private val suwayomi = "source_${SUWAYOMI_IDS.first()}"
    private val sourceCredentials = mapOf(
        kavita to mapOf("APIKEY" to "secret", "APIURL" to "https://example.invalid/api"),
        komga to mapOf("Username" to "me", "Password" to "secret", "Address" to "https://example.invalid"),
        suwayomi to mapOf("Login (Basic Auth)" to "user", "Password (Basic Auth)" to "pass"),
    )

    private fun string(key: String, value: String = "incoming") = BackupPreference(key, StringPreferenceValue(value))

    private fun account(id: Int) = mapOf(
        "__PRIVATE_pref_mangasync_username_$id" to "user$id",
        "__PRIVATE_pref_mangasync_password_$id" to "pass$id",
        "__PRIVATE_track_token_$id" to "token$id",
        "__PRIVATE_pref_tracker_auth_expired_$id" to true,
    )

    private fun restorer(app: BackupTestStore, sources: Map<String, BackupTestStore>) = PreferenceRestorer(
        mockk(),
        mockk(),
        app,
        sourceStore = sources::getValue,
        restoreAuth = { _, write -> write() },
    )

    @Test
    fun `a scoped login cannot clear another account using empty logout credentials`() = runTest {
        val incoming = Backup(
            backupPreferences = listOf(
                string("track_token_1"),
                string("pref_mangasync_username_2", ""),
                string("pref_mangasync_password_2", ""),
            ),
        )
        for (scope in listOf(RestoreScope.MANGA_ONLY, RestoreScope.ANIME_ONLY)) {
            val app = BackupTestStore()
            val local = app.getString("__PRIVATE_pref_mangasync_password_2")
            local.set("local")
            restorer(app, emptyMap()).restore(incoming, RestoreOptions(trackerTokens = true), scope)
            app.getString("__PRIVATE_track_token_1").get() shouldBe "incoming"
            local.get() shouldBe "local"
        }
    }

    @Test
    fun `scoped create and restore gate only owned tracker fields and validate token only archives`() = runTest {
        val app = BackupTestStore()
        val credentials = ((1..9) + 60 + 101).associateWith(::account)
        credentials.values.forEach { account ->
            account.forEach { (key, value) ->
                if (value is Boolean) app.getBoolean(key).set(value) else app.getString(key).set(value as String)
            }
        }
        listOf(
            "theme",
            "anime_player",
            "__PRIVATE_track_token_10",
            "__PRIVATE_track_token_1_extra",
            "__PRIVATE_anime_track_token_1",
            "connection_webdav_password",
            "anilist_score_type",
        ).forEach { app.getString(it).set("other") }
        app.getBoolean("sync_privateSettings").set(true)
        val creator = PreferenceBackupCreator(mockk(), app) { key ->
            sourceCredentials[key].orEmpty() + mapOf("Tracker Delete" to true, "quality" to "HD", "unrelated_token" to "bad")
        }
        for (scope in listOf(BackupScope.MANGA_ONLY, BackupScope.ANIME_ONLY)) {
            val restoreScope = RestoreScope.valueOf(scope.name)
            val manga = scope == BackupScope.MANGA_ONLY
            val expected = credentials.filterKeys { if (manga) it != 101 else it <= 5 || it == 101 }
                .values.flatMap { it.entries }.associate { it.toPair() }
            val options = BackupOptions(privateSettings = true)
            creator.appendTo(Backup(), options, scope) shouldBe Backup()
            val backup = creator.appendTo(Backup(), options.copy(trackerTokens = true), scope)
            codec.encode(backup, scope).isEmpty() shouldBe true
            val bytes = codec.encode(backup, scope, trackerTokens = true)
            val raw = codec.decode(bytes)
            raw.backupPreferences.map { it.key }.toSet() shouldBe expected.keys
            raw.backupSourcePreferences.associate { group ->
                group.sourceKey to group.prefs.associate { it.key to (it.value as StringPreferenceValue).value }
            } shouldBe if (manga) sourceCredentials else emptyMap()
            val decoded = codec.decode(bytes, restoreScope)
            val available = decoded.availableOptions(restoreScope)
            available.trackerTokens shouldBe true
            available.canRestore() shouldBe true
            available.copy(trackerTokens = false).canRestore() shouldBe false
            val target = BackupTestStore()
            val sources = sourceCredentials.keys.associateWith { BackupTestStore() }
            val restorer = restorer(target, sources)
            restorer.restore(decoded, RestoreOptions(), restoreScope)
            target.getAll().isEmpty() shouldBe true
            sources.values.all { it.getAll().isEmpty() } shouldBe true
            restorer.restore(decoded, available, restoreScope)
            target.getAll() shouldBe expected
            sources.forEach { (key, source) ->
                source.getAll() shouldBe if (manga) sourceCredentials.getValue(key) else emptyMap<String, String>()
            }
        }
    }

    @Test
    fun `Komikku Anikku and dual modern and legacy archives isolate credentials and respect consent`() = runTest {
        val incoming = Backup(
            backupPreferences = listOf(
                string("theme"), string("anime_player"), string("track_token_60"), string("pref_mangasync_password_101"),
                string("pref_mangasync_password_7"), string("pref_mangasync_username_1"), string("pref_mangasync_password_1"),
                string("__PRIVATE_track_token_1", "canonical"), string("track_token_1", "legacy"),
                BackupPreference("pref_tracker_auth_expired_2", BooleanPreferenceValue(true)),
                BackupPreference("sync_privateSettings", BooleanPreferenceValue(true)),
                BackupPreference("__PRIVATE_track_token_3", BooleanPreferenceValue(true)),
            ),
            backupSourcePreferences = listOf(
                BackupSourcePreferences(kavita, listOf(string("APIKEY"), string("layout"))),
                BackupSourcePreferences("source_17", listOf(string("APIKEY"))),
            ),
        )
        val manga = listOf(BackupManga(1, "/m"))
        val anime = listOf(BackupAnime(2, "/a"))
        val archives = listOf(ProtoBuf.encodeToByteArray(incoming.copy(backupManga = manga))) +
            listOf(false, true).flatMap { legacy ->
                listOf(emptyList(), manga).map {
                    codec.encode(incoming.copy(backupManga = it, backupAnime = anime), BackupScope.UNIFIED, legacy)
                }
            }
        for (bytes in archives) {
            for (scope in RestoreScope.entries) {
                val app = BackupTestStore()
                app.getBoolean("__PRIVATE_pref_tracker_auth_expired_1").set(true)
                app.getBoolean("sync_privateSettings").set(false)
                val sources = listOf(kavita, "source_17").associateWith { BackupTestStore() }
                val decoded = codec.decode(bytes, scope)
                val unified = scope == RestoreScope.UNIFIED
                val mangaAllowed = scope != RestoreScope.ANIME_ONLY
                val animeAllowed = scope != RestoreScope.MANGA_ONLY
                val available = decoded.availableOptions(scope)
                available.trackerTokens shouldBe !unified
                restorer(app, sources).restore(decoded, available, scope) {}
                val values = app.getAll()
                values["__PRIVATE_track_token_1"] shouldBe "canonical"
                values["__PRIVATE_pref_mangasync_username_1"] shouldBe "incoming"
                values["__PRIVATE_pref_mangasync_password_1"] shouldBe "incoming"
                values["__PRIVATE_pref_tracker_auth_expired_1"] shouldBe false
                values["__PRIVATE_pref_tracker_auth_expired_2"] shouldBe true
                values["__PRIVATE_track_token_3"] shouldBe null
                values["sync_privateSettings"] shouldBe false
                values.containsKey("track_token_1") shouldBe false
                values.containsKey("__PRIVATE_track_token_60") shouldBe mangaAllowed
                values.containsKey("__PRIVATE_pref_mangasync_password_7") shouldBe mangaAllowed
                values.containsKey("__PRIVATE_pref_mangasync_password_101") shouldBe animeAllowed
                values.containsKey("theme") shouldBe unified
                values.containsKey("anime_player") shouldBe unified
                sources.getValue(kavita).getAll().containsKey("APIKEY") shouldBe mangaAllowed
                sources.getValue(kavita).getAll().containsKey("layout") shouldBe unified
                sources.getValue("source_17").getAll().containsKey("APIKEY") shouldBe unified
            }
        }
    }

    @Test
    fun `sync preserves equal keys resolves conflicts and filters both sides before upload`() {
        val store = BackupTestStore()
        val sync = SyncPreferences(store)
        sync.getSyncSettings().privateSettings shouldBe false
        val service = object : SyncService(mockk(), Json, sync) {
            override suspend fun doSync(syncData: SyncData): Backup? = null
            fun merge(local: Backup, remote: Backup) =
                mergeSyncData(SyncData(backup = local), SyncData(backup = remote)).backup!!
        }
        val token = string("__PRIVATE_track_token_60")
        val expired = BackupPreference("__PRIVATE_pref_tracker_auth_expired_60", BooleanPreferenceValue(true))
        val local = Backup(backupPreferences = listOf(token, expired, string("theme", "old"), string("same"), string("local_password")))
        val remote = Backup(
            backupPreferences = listOf(
                token,
                string("theme"),
                string("same"),
                string("pref_mangasync_password_101"),
                BackupPreference("sync_privateSettings", BooleanPreferenceValue(true)),
            ),
            backupSourcePreferences = listOf(BackupSourcePreferences(kavita, listOf(string("APIKEY"), string("quality")))),
        )
        val filtered = service.merge(local, remote)
        filtered.backupPreferences shouldBe listOf(string("theme"), string("same"))
        filtered.backupSourcePreferences.single().prefs shouldBe listOf(string("quality"))
        sync.setSyncSettings(sync.getSyncSettings().copy(privateSettings = true))
        val full = service.merge(local, remote)
        full.backupPreferences shouldBe listOf(
            token,
            string("theme"),
            string("same"),
            string("local_password"),
            string("__PRIVATE_pref_mangasync_password_101"),
        )
        full.backupSourcePreferences shouldBe remote.backupSourcePreferences
    }
}
