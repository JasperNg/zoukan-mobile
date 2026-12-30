package eu.kanade.tachiyomi.data.backup

import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.bangumi.dto.BGMOAuth
import eu.kanade.tachiyomi.data.track.kavita.Kavita
import eu.kanade.tachiyomi.data.track.kavita.KavitaApi
import eu.kanade.tachiyomi.data.track.kavita.KavitaInterceptor
import eu.kanade.tachiyomi.data.track.kavita.OAuth
import eu.kanade.tachiyomi.data.track.kitsu.dto.KitsuOAuth
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import eu.kanade.tachiyomi.data.track.shikimori.dto.SMOAuth
import exh.source.KAVITA_IDS
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class TrackerAuthReloadTest {
    private fun authorization(interceptor: Interceptor): String? {
        val request = Request.Builder().url("https://example.invalid/api/book").build()
        val chain = mockk<Interceptor.Chain> {
            every { request() } returns request
            every { proceed(any()) } answers {
                Response.Builder().request(firstArg()).protocol(Protocol.HTTP_1_1).message("OK").code(200).build()
            }
        }
        return interceptor.intercept(chain).request.header("Authorization")
    }

    @Test
    fun `existing clients observe restored login then account replacement before their next request`() = runTest {
        val store = object : PreferenceStore by BackupTestStore() {
            val strings = mutableMapOf<String, Preference<String>>()
            override fun getString(key: String, defaultValue: String) = strings.getOrPut(key) {
                object : Preference<String> by InMemoryPreference(key, null, defaultValue) {
                    private val flow = MutableStateFlow(defaultValue)
                    override fun get() = flow.value
                    override fun set(value: String) {
                        flow.value = value
                    }
                    override fun changes() = flow
                }
            }
        }
        val previous = Injekt
        Injekt = InjektScope(DefaultRegistrar())
        try {
            Injekt.addSingleton(TrackPreferences(store))
            Injekt.addSingleton<Json>(Json)
            val manager = TrackerManager()
            Injekt.addSingleton(manager)
            val restorer = PreferenceRestorer(mockk(), mockk(), store)
            val clients = listOf(1L, 2L, 3L, 4L, 5L, 7L, 60L).associateWith { manager.get(it)!!.interceptor!! }
            val loggedIn = manager.loggedInTrackersFlow()
            loggedIn.first() shouldBe emptyList()
            authorization(clients.getValue(60L)) shouldBe null
            for (user in listOf("first", "second")) {
                val now = System.currentTimeMillis() / 1000
                val tokens = mapOf(
                    1L to Json.encodeToString(MALOAuth("Bearer", "refresh", user, 7200)),
                    2L to Json.encodeToString(ALOAuth(user, "Bearer", now + 7200, 7200)),
                    3L to Json.encodeToString(KitsuOAuth(user, "Bearer", now, 7200, "refresh")),
                    4L to Json.encodeToString(SMOAuth(user, "Bearer", now, 7200, "refresh")),
                    5L to Json.encodeToString(BGMOAuth(user, "Bearer", now, 7200, "refresh", 5L)),
                    60L to Json.encodeToString(MALOAuth("Bearer", "refresh", user, 7200)),
                )
                manager.myAnimeList.setAuthExpired()
                val credentials = buildList {
                    for (id in clients.keys) {
                        if (id != 60L) {
                            add(BackupPreference("pref_mangasync_username_$id", StringPreferenceValue(user)))
                            add(BackupPreference("pref_mangasync_password_$id", StringPreferenceValue(user)))
                        }
                        tokens[id]?.let { add(BackupPreference("track_token_$id", StringPreferenceValue(it))) }
                    }
                }
                restorer.restoreApp(credentials, null)
                manager.myAnimeList.getIfAuthExpired() shouldBe false
                manager.loggedInTrackers().map { it.id }.toSet() shouldBe clients.keys
                loggedIn.first().map { it.id }.toSet() shouldBe clients.keys
                for (client in clients.values) authorization(client) shouldBe "Bearer $user"
            }
        } finally {
            Injekt = previous
        }
    }

    @Test
    fun `Kavita discards its cached JWT even when restoring a key for the same URL`() {
        val url = "https://example.invalid/api"
        val source = BackupTestStore()
        val kavita = spyk(Kavita(8))
        val api = mockk<KavitaApi>()
        every { api.getApiFromUrl(any()) } returns url
        every { kavita.api } returns api
        every { kavita.loadOAuth(url) } answers {
            kavita.authentications = OAuth().apply {
                authentications.first().set(url, source.getString("APIKEY").get())
            }
        }
        val client = KavitaInterceptor(kavita)
        val restorer = PreferenceRestorer(
            mockk(),
            mockk(),
            BackupTestStore(),
            sourceStore = { source },
            restoreAuth = { _, write -> client.restoreAuth(write) },
        )
        for (key in listOf("first", "second")) {
            val prefs = listOf(BackupPreference("APIKEY", StringPreferenceValue(key)))
            restorer.restoreSource(listOf(BackupSourcePreferences("source_${KAVITA_IDS.first()}", prefs)))
            authorization(client) shouldBe "Bearer $key"
        }
    }
}
