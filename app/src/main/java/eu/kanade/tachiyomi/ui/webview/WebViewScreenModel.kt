package eu.kanade.tachiyomi.ui.webview

import android.content.Context
import androidx.core.net.toUri
import cafe.adriel.voyager.core.model.StateScreenModel
import eu.kanade.presentation.more.stats.StatsScreenState
import eu.kanade.tachiyomi.anime.source.AnimeSourceManager
import eu.kanade.tachiyomi.anime.ui.detail.rethrowIfFatal
import eu.kanade.tachiyomi.anime.ui.detail.webViewHeaders
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import eu.kanade.tachiyomi.util.system.toast
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class WebViewScreenModel(
    val sourceId: Long?,
    private val sourceManager: SourceManager = Injekt.get(),
    private val network: NetworkHelper = Injekt.get(),
    isAnimeSource: Boolean = false,
    animeSources: () -> AnimeSourceManager = { Injekt.get() },
) : StateScreenModel<StatsScreenState>(StatsScreenState.Loading) {

    // Resolve on opening so extension headers never become part of saved navigation state.
    val headers = try {
        when {
            sourceId == null -> emptyMap()
            isAnimeSource -> animeSources().webViewHeaders(sourceId)
            else -> when (val source = sourceManager.get(sourceId)) {
                is HttpSource -> source.headers.toWebViewHeaders()
                null -> animeSources().webViewHeaders(sourceId)
                else -> emptyMap()
            }
        }
    } catch (error: Throwable) {
        // An extension may throw an Error (for example, TODO() in headersBuilder).
        error.rethrowIfFatal()
        logcat(LogPriority.ERROR, error) { "Failed to build headers" }
        emptyMap()
    }

    fun shareWebpage(context: Context, url: String) {
        try {
            context.startActivity(url.toUri().toShareIntent(context, type = "text/plain"))
        } catch (e: Exception) {
            context.toast(e.message)
        }
    }

    fun openInBrowser(context: Context, url: String) {
        context.openInBrowser(url, forceDefaultBrowser = true)
    }

    fun clearCookies(url: String) {
        url.toHttpUrlOrNull()?.let {
            val cleared = network.cookieJar.remove(it)
            logcat { "Cleared $cleared cookies for: $url" }
        }
    }

    fun defaultUserAgentProvider() = network.defaultUserAgentProvider()
}
