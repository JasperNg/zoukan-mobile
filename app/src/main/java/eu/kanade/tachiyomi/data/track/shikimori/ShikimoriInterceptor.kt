package eu.kanade.tachiyomi.data.track.shikimori

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.TrackerAuthInterceptor
import eu.kanade.tachiyomi.data.track.shikimori.dto.SMOAuth
import eu.kanade.tachiyomi.data.track.shikimori.dto.isExpired
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.io.IOException

class ShikimoriInterceptor(private val shikimori: Shikimori) : TrackerAuthInterceptor {

    private val json: Json by injectLazy()

    /**
     * OAuth object used for authenticated requests.
     */
    @Volatile
    private var oauth: SMOAuth? = shikimori.restoreToken()

    @Synchronized
    override fun reloadAuth() {
        oauth = shikimori.restoreToken()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        val currAuth = oauth ?: throw IOException("Not authenticated with Shikimori")

        // Refresh access token if expired.
        if (currAuth.isExpired()) {
            val refreshToken = currAuth.refreshToken ?: throw IOException("Missing refresh token")
            val response = chain.proceed(ShikimoriApi.refreshTokenRequest(refreshToken))
            if (response.isSuccessful) {
                val refreshed = json.decodeFromString<SMOAuth>(response.body.string())
                synchronized(this) {
                    if (oauth === currAuth) newAuth(refreshed)
                }
            } else {
                response.close()
            }
        }
        // Add the authorization header to the original request.
        val current = oauth ?: throw IOException("Not authenticated with Shikimori")
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer ${current.accessToken}")
            .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        return chain.proceed(authRequest)
    }

    @Synchronized
    fun newAuth(oauth: SMOAuth?) {
        this.oauth = oauth
        shikimori.saveToken(oauth)
    }
}
