package eu.kanade.tachiyomi.data.track.myanimelist

import eu.kanade.tachiyomi.data.track.TrackerAuthInterceptor
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.io.IOException

class MyAnimeListInterceptor(private val myanimelist: MyAnimeList) : TrackerAuthInterceptor {

    private val json: Json by injectLazy()

    @Volatile
    private var oauth: MALOAuth? = myanimelist.loadOAuth()
    private val tokenExpired get() = myanimelist.getIfAuthExpired()

    @Synchronized
    override fun reloadAuth() {
        oauth = myanimelist.loadOAuth()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        if (tokenExpired) {
            throw MALTokenExpired()
        }
        val originalRequest = chain.request()

        val auth = oauth ?: throw IOException("MAL: User is not authenticated")
        val current = if (auth.isExpired()) refreshToken(chain) else auth

        // Add the authorization header to the original request
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer ${current.accessToken}")
            // TODO(antsy): Add back custom user agent when they stop blocking us for no apparent reason
            // .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        return chain.proceed(authRequest)
    }

    /**
     * Called when the user authenticates with MyAnimeList for the first time. Sets the refresh token
     * and the oauth object.
     */
    @Synchronized
    fun setAuth(oauth: MALOAuth?) {
        this.oauth = oauth
        myanimelist.saveOAuth(oauth)
    }

    private val refreshLock = Any()

    private fun refreshToken(chain: Interceptor.Chain): MALOAuth = synchronized(refreshLock) {
        if (tokenExpired) throw MALTokenExpired()
        val stale = oauth ?: throw MALTokenExpired()
        if (!stale.isExpired()) return@synchronized stale

        val response = try {
            chain.proceed(MyAnimeListApi.refreshTokenRequest(stale))
        } catch (_: Throwable) {
            throw MALTokenRefreshFailed()
        }

        if (response.code == 401) {
            response.close()
            synchronized(this) {
                if (oauth !== stale) return oauth ?: throw MALTokenExpired()
                myanimelist.setAuthExpired()
            }
            throw MALTokenExpired()
        }

        val refreshed = runCatching {
            if (response.isSuccessful) {
                with(json) { response.parseAs<MALOAuth>() }
            } else {
                response.close()
                null
            }
        }
            .getOrNull() ?: throw MALTokenRefreshFailed()
        synchronized(this) {
            if (oauth !== stale) return oauth ?: throw MALTokenExpired()
            setAuth(refreshed)
            refreshed
        }
    }
}

class MALTitleNotApproved : IOException("MAL: This title can't be added because it is waiting for approval.")
class MALTokenRefreshFailed : IOException("MAL: Failed to refresh account token")
class MALTokenExpired : IOException("MAL: Login has expired")
