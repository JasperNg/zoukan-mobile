package eu.kanade.tachiyomi.e2e.downloads

import android.util.Log
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.e2e.features.FeatureHttpServer
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_PACKAGE
import eu.kanade.tachiyomi.e2e.stores.ANIMEPAHE_SOURCE
import eu.kanade.tachiyomi.e2e.stores.MANGAFIRE_PACKAGE
import eu.kanade.tachiyomi.e2e.workmanager.MediaWorkFixture
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.WebViewInterceptor
import eu.kanade.tachiyomi.source.online.HttpSource
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Before
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.ProtocolException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val DOWNLOAD_TAG = "ZoukanDownloadE2E"
private const val MANGAFIRE_SOURCE = 6084907896154116083L

internal abstract class DownloadFixture : MediaWorkFixture() {
    @Before
    fun prepareDownloads() {
        useLocalStorage()
        setForTest(Injekt.get<SourcePreferences>().incognitoExtensions, emptySet())
    }

    protected data class Resource(val type: String, val bytes: ByteArray)

    protected fun serve(resources: Map<String, Resource>): FeatureHttpServer {
        val server = FeatureHttpServer()
        afterTest {
            server.stop()
            server.assertHealthy()
        }
        server.respond = { request ->
            val resource = resources.getValue(request.route.removePrefix("GET /"))
            NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK,
                resource.type,
                resource.bytes.inputStream(),
                resource.bytes.size.toLong(),
            )
        }
        server.start()
        return server
    }
}

// Wait for the package scans and the source maps, including reload after TrustExtension/TrustAnimeExtension.
internal suspend fun installedMangaFire(): HttpSource = withTimeoutOrNull(30_000) {
    val manager = Injekt.get<ExtensionManager>()
    manager.isInitialized.first { it }
    val (_, pending) = combine(manager.installedExtensionsFlow, manager.untrustedExtensionsFlow) { loaded, untrusted ->
        loaded.any { it.pkgName == MANGAFIRE_PACKAGE } to untrusted.find { it.pkgName == MANGAFIRE_PACKAGE }
    }.first { (loaded, untrusted) -> loaded || untrusted != null }
    if (pending != null) manager.trust(pending)
    manager.installedExtensionsFlow.first { list -> list.any { it.pkgName == MANGAFIRE_PACKAGE } }
    check(manager.getExtensionPackage(MANGAFIRE_SOURCE) == MANGAFIRE_PACKAGE)
    Injekt.get<SourceManager>().sources.first { list -> list.any { it.id == MANGAFIRE_SOURCE } }
        .single { it.id == MANGAFIRE_SOURCE && it.name == "MangaFire" } as HttpSource
} ?: error("Install $MANGAFIRE_PACKAGE and check source $MANGAFIRE_SOURCE")

internal suspend fun installedAnimePahe(): AnimeHttpSource = withTimeoutOrNull(30_000) {
    val manager = Injekt.get<AnimeExtensionManager>()
    manager.isInitialized.first { it }
    manager.untrustedExtensionsFlow.value.find { it.pkgName == ANIMEPAHE_PACKAGE }?.let { manager.trust(it) }
    manager.installedExtensionsFlow.first { list -> list.any { it.pkgName == ANIMEPAHE_PACKAGE } }
    check(manager.getExtensionPackage(ANIMEPAHE_SOURCE) == ANIMEPAHE_PACKAGE)
    Injekt.get<AnimeSourceManager>().catalogueSources.first { list -> list.any { it.id == ANIMEPAHE_SOURCE } }
        .single { it.id == ANIMEPAHE_SOURCE && it.name == "AnimePahe" } as AnimeHttpSource
} ?: error("Install $ANIMEPAHE_PACKAGE and check source $ANIMEPAHE_SOURCE")

/**
 * Like the backup probes, disable automatic WebView handling for the extension's own OkHttp client.
 * Stop at a challenge, including if the extension catches that error and tries another request.
 * Leave registration, linkage and client setup failures visible to instrumentation.
 */
internal suspend fun <T> liveProbe(
    name: String,
    client: () -> OkHttpClient,
    probe: suspend () -> T,
): T? = withContext(Dispatchers.IO) {
    val first = client()
    val owner = if (first === client()) first else Injekt.get<NetworkHelper>().client
    val original = owner.interceptors
    val field = OkHttpClient::class.java.getDeclaredField("interceptors").apply { isAccessible = true }
    val started = AtomicBoolean()
    val refused = AtomicInteger()
    val guard = Interceptor { chain ->
        if (refused.get() != 0) throw ProtocolException("Probe stopped")
        started.set(true)
        val response = chain.withConnectTimeout(8, TimeUnit.SECONDS).withReadTimeout(8, TimeUnit.SECONDS)
            .proceed(chain.request())
        if (response.header("cf-mitigated") != null || response.code in listOf(401, 403, 429, 503)) {
            refused.compareAndSet(0, response.code)
            response.close()
            throw ProtocolException("Probe refused")
        }
        response
    }
    try {
        field.set(owner, original.filterNot { it is WebViewInterceptor } + guard)
        val active = client().interceptors
        check(guard in active && active.none { it is WebViewInterceptor }) { "Cannot disable challenge handling for $name" }
        val result = try {
            withTimeoutOrNull(25_000) { probe() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!started.get()) throw e
            Log.w(DOWNLOAD_TAG, "$name live probe failed (${e.javaClass.simpleName})")
            null
        }
        when {
            refused.get() != 0 -> Log.w(DOWNLOAD_TAG, "$name live probe refused HTTP ${refused.get()}")
            result == null -> Log.w(DOWNLOAD_TAG, "$name live probe unavailable or timed out")
            else -> Log.i(DOWNLOAD_TAG, "$name live probe succeeded")
        }
        result.takeIf { refused.get() == 0 }
    } finally {
        field.set(owner, original)
    }
}
