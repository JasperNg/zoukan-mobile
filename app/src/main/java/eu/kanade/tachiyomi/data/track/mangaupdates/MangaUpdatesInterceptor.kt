package eu.kanade.tachiyomi.data.track.mangaupdates

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.TrackerAuthInterceptor
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

class MangaUpdatesInterceptor(
    private val mangaUpdates: MangaUpdates,
) : TrackerAuthInterceptor {

    @Volatile
    private var token: String? = mangaUpdates.restoreSession()

    @Synchronized
    override fun reloadAuth() {
        token = mangaUpdates.restoreSession()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        val token = token ?: throw IOException("Not authenticated with MangaUpdates")

        // Add the authorization header to the original request.
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer $token")
            .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        return chain.proceed(authRequest)
    }

    @Synchronized
    fun newAuth(token: String?) {
        this.token = token
    }
}
