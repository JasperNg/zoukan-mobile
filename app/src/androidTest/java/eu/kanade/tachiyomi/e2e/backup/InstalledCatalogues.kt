package eu.kanade.tachiyomi.e2e.backup

import android.util.Log
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_PACKAGE
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_SOURCE
import eu.kanade.tachiyomi.e2e.stores.MANGAFIRE_PACKAGE
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.WebViewInterceptor
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicBoolean

internal data class Series(val url: String, val title: String, val cover: String? = null)
internal data class CatalogueSelection(val source: Long, val titles: List<Series>)

private const val TAG = "ZoukanBackupE2E"
private const val TIMEOUT = 30_000L

// Wait for both lazily shared manager flows. An empty initial value is not the package scan result.
private suspend fun mangaFire(): CatalogueSource = withTimeoutOrNull(TIMEOUT) {
    val manager = Injekt.get<ExtensionManager>()
    manager.isInitialized.first { it }
    val (_, pending) = combine(manager.installedExtensionsFlow, manager.untrustedExtensionsFlow) { loaded, untrusted ->
        loaded.any { it.pkgName == MANGAFIRE_PACKAGE } to untrusted.find { it.pkgName == MANGAFIRE_PACKAGE }
    }.first { (loaded, untrusted) -> loaded || untrusted != null }
    // The manager invokes TrustExtension for this version and signing hash, then reloads the APK.
    if (pending != null) manager.trust(pending)
    val installed = manager.installedExtensionsFlow.first { list -> list.any { it.pkgName == MANGAFIRE_PACKAGE } }
        .single { it.pkgName == MANGAFIRE_PACKAGE }
    val sources = installed.sources.filterIsInstance<CatalogueSource>().filter { it.name == "MangaFire" }
    val id = (sources.find { it.lang == "en" } ?: sources.first()).id
    check(id > 0 && manager.getExtensionPackage(id) == MANGAFIRE_PACKAGE)
    Injekt.get<SourceManager>().sources.first { list -> list.any { it.id == id && it is CatalogueSource } }
        .single { it.id == id } as CatalogueSource
} ?: error("Install $MANGAFIRE_PACKAGE and check MangaFire registration before this test")

private suspend fun animePahe(): AnimeCatalogueSource = withTimeoutOrNull(TIMEOUT) {
    val manager = Injekt.get<AnimeExtensionManager>()
    manager.isInitialized.first { it }
    // TrustAnimeExtension is called by trust(), which also reloads and publishes the installed sources.
    manager.untrustedExtensionsFlow.value.find { it.pkgName == ANIMEPAHE_PACKAGE }?.let { manager.trust(it) }
    manager.installedExtensionsFlow.first { list -> list.any { it.pkgName == ANIMEPAHE_PACKAGE } }
    check(manager.getExtensionPackage(ANIMEPAHE_SOURCE) == ANIMEPAHE_PACKAGE)
    Injekt.get<AnimeSourceManager>().catalogueSources.first { list -> list.any { it.id == ANIMEPAHE_SOURCE } }
        .single { it.id == ANIMEPAHE_SOURCE && it.name == "AnimePahe" }
} ?: error("Install $ANIMEPAHE_PACKAGE and check AnimePahe registration before this test")

internal suspend fun mangaFireTitles(): CatalogueSelection {
    val source = mangaFire()
    check(source is HttpSource)
    return popular(
        name = source.name,
        id = source.id,
        client = { source.client },
        fallback = listOf(
            Series("/manga/one-piece.e2e01", "One Piece"),
            Series("/manga/fullmetal-alchemist.e2e02", "Fullmetal Alchemist"),
        ),
    ) {
        source.getPopularManga(1).mangas.map { Series(it.url, it.title, it.thumbnail_url) }
    }
}

internal suspend fun animePaheTitles(): CatalogueSelection {
    val source = animePahe()
    check(source is AnimeHttpSource)
    return popular(
        name = source.name,
        id = source.id,
        client = { source.client },
        fallback = listOf(
            Series("/anime/b72a9eb4-316d-44b9-831a-4b7d635e2001", "Cowboy Bebop"),
            Series("/anime/2539d801-4e10-4788-9d06-f9fb50ce2002", "Samurai Champloo"),
        ),
    ) {
        source.getPopularAnime(1).animes.map { Series(it.url, it.title, it.thumbnail_url) }
    }
}

private suspend fun popular(
    name: String,
    id: Long,
    client: () -> OkHttpClient,
    fallback: List<Series>,
    fetch: suspend () -> List<Series>,
): CatalogueSelection = withContext(Dispatchers.IO) {
    val started = AtomicBoolean()
    val live = withoutChallenges(client, started) {
        try {
            withTimeoutOrNull(TIMEOUT) { fetch() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Registration, linkage and client setup errors must not look like site outages.
            if (!started.get()) throw e
            Log.w(TAG, "$name source=$id popular request failed (${e.javaClass.simpleName})")
            emptyList()
        }
    }.filter { it.url.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.url }.take(2)
    val titles = (live + fallback).distinctBy { it.url }.take(2)
    Log.i(TAG, "$name source=$id live=${live.size} source-bound fallback=${2 - live.size}")
    CatalogueSelection(id, titles)
}

/**
 * The installed source owns its client and the catalogue API has no client parameter. Some sources
 * keep a client and others clone NetworkHelper's client on each access. Temporarily remove automatic
 * WebView handlers from the applicable chain and verify the actual source sees the guard before I/O.
 */
private suspend fun <T> withoutChallenges(
    client: () -> OkHttpClient,
    started: AtomicBoolean,
    block: suspend () -> T,
): T {
    val first = client()
    val owner = if (first === client()) first else Injekt.get<NetworkHelper>().client
    val original = owner.interceptors
    val guard = Interceptor { chain ->
        started.set(true)
        val response = chain.proceed(chain.request())
        if (response.header("cf-mitigated") != null || response.code in listOf(401, 403, 429, 503)) {
            response.close()
            throw ProtocolException("Catalogue request refused (HTTP ${response.code})")
        }
        response
    }
    val field = OkHttpClient::class.java.getDeclaredField("interceptors").apply { isAccessible = true }
    try {
        field.set(owner, original.filterNot { it is WebViewInterceptor } + guard)
        val active = client().interceptors
        check(guard in active && active.none { it is WebViewInterceptor }) { "Cannot disable challenge handling" }
        return block()
    } finally {
        field.set(owner, original)
    }
}
