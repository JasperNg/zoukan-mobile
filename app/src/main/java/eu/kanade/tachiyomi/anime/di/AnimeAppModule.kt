package eu.kanade.tachiyomi.anime.di

import android.app.Application
import androidx.core.net.toUri
import app.cash.sqldelight.db.SqlDriver
import com.hippo.unifile.UniFile
import eu.kanade.domain.anime.track.AnimeTrackSync
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.anime.data.cache.AnimeBackgroundCache
import eu.kanade.tachiyomi.anime.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadCache
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadManager
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadProvider
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloadStore
import eu.kanade.tachiyomi.anime.data.download.AnimeDownloader
import eu.kanade.tachiyomi.anime.data.download.AnimeTorrentResolver
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateNotifier
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdater
import eu.kanade.tachiyomi.anime.data.storage.AnimeStorageManager
import eu.kanade.tachiyomi.anime.data.track.AnimeTrackApi
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionInstallNotifier
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionInstaller
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionLoader
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeDownloadPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeHistoryPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.anime.preferences.AnimePreferenceStore
import eu.kanade.tachiyomi.anime.preferences.AnimePreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.anime.preferences.AnimeUpdatesPreferences
import eu.kanade.tachiyomi.anime.source.AndroidAnimeSourceManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.data.download.index.DownloadIndexCoordinator
import eu.kanade.tachiyomi.data.download.index.DownloadMedia
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.ui.player.AnimePlayerDownloads
import eu.kanade.tachiyomi.ui.player.PlayerDownloadBridge
import eu.kanade.tachiyomi.ui.player.PlayerTrackBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseFactory
import tachiyomi.anime.domain.backup.service.BackupPreferences
import tachiyomi.anime.domain.source.ExhPreferences
import tachiyomi.anime.domain.storage.service.StoragePreferences
import tachiyomi.core.common.storage.AndroidStorageFolderProvider
import tachiyomi.source.local.entries.anime.LocalAnimeFetchTypeManager
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import tachiyomi.source.local.image.anime.LocalAnimeBackgroundManager
import tachiyomi.source.local.image.anime.LocalAnimeCoverManager
import tachiyomi.source.local.image.anime.LocalEpisodeThumbnailManager
import tachiyomi.source.local.io.anime.LocalAnimeSourceFileSystem
import uy.kohesive.injekt.api.InjektModule
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get

/** SqlDriver itself is already bound by the manga module. Both anime consumers need this same driver. */
internal class AnimeDatabaseDriver(val driver: SqlDriver)

/** All observers have application lifetime, and none start until their owning service is requested. */
internal class AnimeServiceScope(
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : CoroutineScope by scope

class AnimeAppModule(val app: Application) : InjektModule {
    override fun InjektRegistrar.registerInjectables() {
        addSingletonFactory { AnimeServiceScope() }
        addSingletonFactory { AnimeDatabaseDriver(AnimeDatabaseFactory.createDriver(app, "tachiyomi.anime.db")) }
        addSingletonFactory<AnimeDatabase> { AnimeDatabaseFactory.create(get<AnimeDatabaseDriver>().driver) }

        addSingletonFactory { AnimePreferenceStore(get()) }
        addSingletonFactory { AnimePreferences(get()) }
        addSingletonFactory { AnimeSourcePreferences(get()) }
        addSingletonFactory { AnimeLibraryPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { AnimeDownloadPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { AnimeHistoryPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { AnimeUpdatesPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { BackupPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { ExhPreferences(get<AnimePreferenceStore>()) }
        addSingletonFactory { StoragePreferences(get<AndroidStorageFolderProvider>(), get<AnimePreferenceStore>()) }

        addSingletonFactory {
            val state = get<DownloadIndexCoordinator>().state(DownloadMedia.ANIME)
            AnimeStorageManager { UniFile.fromUri(app, state.value.rootUri.toUri()) }
        }
        addSingletonFactory { LocalAnimeSourceFileSystem(get()) }
        addSingletonFactory { LocalAnimeCoverManager(app, get()) }
        addSingletonFactory { LocalAnimeBackgroundManager(app, get()) }
        addSingletonFactory { LocalEpisodeThumbnailManager(app, get()) }
        addSingletonFactory { LocalAnimeFetchTypeManager(app, get()) }
        addSingletonFactory {
            val preferences = get<AnimePreferences>()
            LocalAnimeSource(app, get(), get(), get(), get(), get()) { preferences.showHiddenLocalFiles().get() }
        }

        addSingletonFactory { AnimeExtensionLoader(app, get(), get()) }
        // KMK -->
        addSingletonFactory {
            AnimeExtensionInstaller(
                app,
                get(),
                get(),
                get(),
                installerMode = { get<BasePreferences>().extensionInstaller.get() },
                installSystem = { apk, mode -> get<ExtensionManager>().installDownloadedApk(apk, mode) },
            )
        }
        // KMK <--
        addSingletonFactory { AnimeExtensionInstallNotifier(app, get()) }
        addSingletonFactory {
            AnimeExtensionManager(
                loader = get(),
                installer = get(),
                repository = get(),
                preferences = get(),
                trustExtension = get(),
                scope = get<AnimeServiceScope>(),
            )
        }
        addSingletonFactory {
            AndroidAnimeSourceManager(
                local = get(),
                extensions = get(),
                repository = get(),
                preferences = get(),
                mergedReferences = get(),
                renameSource = { old, new -> get<AnimeDownloadManager>().renameSource(old, new) },
                scope = get<AnimeServiceScope>(),
            )
        }
        addSingletonFactory<AnimeSourceManager> { get<AndroidAnimeSourceManager>() }

        addSingletonFactory { AnimeLibraryUpdateNotifier(app, get()) }
        addSingletonFactory {
            AnimeLibraryUpdater(
                preferences = get(),
                sources = get(),
                repository = get(),
                merges = get(),
                fetchInterval = get(),
                updateAnime = get(),
                episodes = get(),
                seasons = get(),
                filterDownloads = get(),
                errors = get(),
                messages = get(),
                torrents = get(),
                downloads = { get() },
            )
        }
        addSingletonFactory { AnimeTrackApi(get(), get()) }
        addSingletonFactory { AnimeCoverCache(app) }
        addSingletonFactory { AnimeBackgroundCache(app) }
        addSingletonFactory { AnimeDownloadProvider(app, get()) }
        addSingletonFactory { AnimeDownloadCache(get(), get(), get()) }
        addSingletonFactory { AnimeDownloadStore(get(), get(), get(), get()) }
        addSingletonFactory { AnimeTorrentResolver(app, get()) }
        addSingletonFactory { AnimeDownloader(app, get(), get(), get()) }
        addSingletonFactory {
            AnimeDownloadManager(
                context = app,
                provider = get(),
                cache = get(),
                store = get(),
                downloader = get(),
                sources = get(),
                preferences = get(),
                categories = get(),
                local = get(),
                scope = get<AnimeServiceScope>(),
            )
        }
        addSingletonFactory<PlayerDownloadBridge> {
            AnimePlayerDownloads(lazy { get() }, lazy { get() }, get())
        }
        addSingletonFactory<PlayerTrackBridge> {
            PlayerTrackBridge { track, number -> get<AnimeTrackSync>().sync(track, number) }
        }
    }
}
