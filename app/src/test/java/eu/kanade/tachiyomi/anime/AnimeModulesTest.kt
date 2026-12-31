package eu.kanade.tachiyomi.anime

import android.app.Application
import app.cash.sqldelight.db.SqlDriver
import eu.kanade.domain.anime.interactor.SyncEpisodesWithSource
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.anime.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.di.AnimeAppModule
import eu.kanade.tachiyomi.anime.di.AnimeDomainModule
import eu.kanade.tachiyomi.anime.di.AnimeServiceScope
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.source.AndroidAnimeSourceManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseFactory
import tachiyomi.anime.domain.library.service.LibraryPreferences
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.storage.AndroidStorageFolderProvider
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.TypeReference
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.File
import java.lang.reflect.Type

class AnimeModulesTest {
    @Test
    fun `every anime factory is lazy and resolves to one instance with the shared app bindings`(@TempDir dir: File) =
        runTest {
            val app = mockk<Application> { every { getExternalFilesDir(null) } returns dir }
            val mangaDriver = mockk<SqlDriver>()
            val animeDriver = mockk<SqlDriver>()
            val indexState = MutableStateFlow(DownloadIndexState("file:///base", 0))
            val coordinator = mockk<DownloadIndexCoordinator> {
                every { state(DownloadMedia.ANIME) } returns indexState
                every { restore(DownloadMedia.ANIME) } returns mockk()
            }
            val recording = RecordingRegistrar()
            val previous = Injekt
            val scope = InjektScope(recording).apply {
                addSingleton(app)
                addSingleton(coordinator)
                addSingleton(mangaDriver)
                addSingleton<PreferenceStore>(InMemoryPreferenceStore())
                addSingleton(mockk<TrackerManager>())
                addSingleton(mockk<TrackPreferences>())
                addSingleton(mockk<NetworkHelper>())
                addSingleton(mockk<SecurityPreferences>())
                addSingleton(mockk<StorageManager>())
                addSingleton(mockk<AndroidStorageFolderProvider>())
                addSingleton<Json>(Json)
                addSingleton<ProtoBuf>(ProtoBuf)
            }
            Injekt = scope
            try {
                mockkObject(AnimeDatabaseFactory) {
                    every { AnimeDatabaseFactory.createDriver(app, "tachiyomi.anime.db") } returns animeDriver
                    AnimeAppModule(app).registerWith(recording)
                    AnimeDomainModule().registerWith(recording)
                    recording.created shouldBe emptySet()
                    verify(exactly = 0) { AnimeDatabaseFactory.createDriver(any(), any()) }
                    // Run the actual service constructors without scheduling Android callbacks on the test JVM.
                    scope.addSingleton(AnimeServiceScope(backgroundScope))
                    scope.get<LibraryPreferences>().syncOnAdd().key() shouldBe "anime_sync_on_add"
                    scope.get<SyncEpisodesWithSource>()
                    for (heavy in listOf(
                        AnimeExtensionManager::class.java,
                        AnimeDownloadCache::class.java,
                        AnimeDownloadManager::class.java,
                        AnimeCoverCache::class.java,
                    )) {
                        (heavy in recording.created) shouldBe false
                    }
                    for (type in recording.registered) {
                        scope.getInstance<Any>(type) shouldBeSameInstanceAs scope.getInstance<Any>(type)
                    }
                    scope.get<AnimeDownloadManager>().state shouldBeSameInstanceAs indexState
                    verify(exactly = 1) { coordinator.restore(DownloadMedia.ANIME) }
                    scope.get<SqlDriver>() shouldBeSameInstanceAs mangaDriver
                    scope.get<AnimeDatabase>()
                    verify(exactly = 1) { AnimeDatabaseFactory.createDriver(app, "tachiyomi.anime.db") }
                    scope.get<AnimeSourceManager>() shouldBeSameInstanceAs scope.get<AndroidAnimeSourceManager>()
                }
            } finally {
                Injekt = previous
            }
        }

    @Test
    fun `namespacing retains backup exclusions and never doubles an existing anime prefix`() {
        val store = AnimePreferenceStore(InMemoryPreferenceStore())
        store.getBoolean("sync_on_add").key() shouldBe "anime_sync_on_add"
        store.getBoolean("anime_sync_on_add").key() shouldBe "anime_sync_on_add"
        store.getInt(Preference.appStateKey("count")).key() shouldBe Preference.appStateKey("anime_count")
        store.getString(Preference.privateKey("profile")).key() shouldBe Preference.privateKey("anime_profile")
    }

    private class RecordingRegistrar(
        private val delegate: InjektRegistrar = DefaultRegistrar(),
    ) : InjektRegistrar by delegate {
        val registered = mutableSetOf<Type>()
        val created = mutableSetOf<Type>()

        override fun <R : Any> addSingletonFactory(forType: TypeReference<R>, factoryCalledOnce: () -> R) {
            check(registered.add(forType.type)) { "Duplicate binding ${forType.type}" }
            delegate.addSingletonFactory(forType) {
                check(created.add(forType.type)) { "Recursive factory ${forType.type}" }
                factoryCalledOnce()
            }
        }
    }
}
