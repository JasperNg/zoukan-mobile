package eu.kanade.tachiyomi.data.track.bangumi

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.TrackerAuthInterceptor
import eu.kanade.tachiyomi.data.track.bangumi.dto.BGMOAuth
import eu.kanade.tachiyomi.data.track.bangumi.dto.isExpired
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.io.IOException

class BangumiInterceptor(private val bangumi: Bangumi) : TrackerAuthInterceptor {

    private val json: Json by injectLazy()

    /**
     * OAuth object used for authenticated requests.
     */
    @Volatile
    private var oauth: BGMOAuth? = bangumi.restoreToken()

    @Synchronized
    override fun reloadAuth() {
        oauth = bangumi.restoreToken()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        var currAuth: BGMOAuth = oauth ?: throw IOException("Not authenticated with Bangumi")

        if (currAuth.isExpired()) {
            val refreshToken = currAuth.refreshToken ?: throw IOException("Missing refresh token")
            val response = chain.proceed(BangumiApi.refreshTokenRequest(refreshToken))
            if (response.isSuccessful) {
                val refreshed = json.decodeFromString<BGMOAuth>(response.body.string())
                synchronized(this) {
                    if (oauth === currAuth) newAuth(refreshed)
                    currAuth = oauth ?: throw IOException("Not authenticated with Bangumi")
                }
            } else {
                response.close()
            }
        }

        return originalRequest.newBuilder()
            .header(
                "User-Agent",
                "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})",
            )
            .apply {
                addHeader("Authorization", "Bearer ${currAuth.accessToken}")
            }
            .build()
            .let(chain::proceed)
    }

    @Synchronized
    fun newAuth(oauth: BGMOAuth?) {
        this.oauth = if (oauth == null) {
            null
        } else {
            BGMOAuth(
                oauth.accessToken,
                oauth.tokenType,
                System.currentTimeMillis() / 1000,
                oauth.expiresIn,
                oauth.refreshToken,
                this.oauth?.userId,
            )
        }

        bangumi.saveToken(oauth)
    }
}
