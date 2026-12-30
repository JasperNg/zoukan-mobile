// KMK -->
package eu.kanade.tachiyomi.data.updater

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.updaterEnabled
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.data.release.ReleaseServiceImpl
import tachiyomi.domain.release.interactor.GetApplicationRelease

class AppUpdateCheckerTest {
    @Test
    fun `Zoukan updates and upcoming changes use the same GitHub repository`() {
        getGithubRepo() shouldBe "JasperNg/zoukan-mobile"
        getGithubRepo(peekIntoPreview = true) shouldBe "JasperNg/zoukan-mobile"
    }

    @Test
    fun `only the release build checks for updates`() {
        updaterEnabled shouldBe (BuildConfig.BUILD_TYPE == "release")
    }

    @Test
    fun `prerelease-only feed offers the published APK and skips drafts`() = runTest {
        val base = "zoukan-v0.1.0-alpha.2"
        val feed = """
            [
              {
                "tag_name":"v0.2.0", "html_url":"https://example.org/draft", "draft":true, "body":null,
                "assets":[{"name":"draft.apk","browser_download_url":"https://example.org/draft.apk"}]
              },
              {
                "tag_name":"v0.1.0-alpha.2", "html_url":"https://example.org/release", "prerelease":true,
                "body":"Alpha 2", "assets":[
                  {"name":"$base-arm64-v8a.apk","browser_download_url":"https://example.org/arm64.apk"},
                  {"name":"$base-universal.apk","browser_download_url":"https://example.org/universal.apk"}
                ]
              }
            ]
        """.trimIndent()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val valid = request.url.toString() == "https://api.github.com/repos/JasperNg/zoukan-mobile/releases"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (valid) 200 else 404)
                .message("Offline release feed")
                .body(feed.toResponseBody())
                .build()
        }.build()
        val network = mockk<NetworkHelper> { every { this@mockk.client } returns client }
        val args = AppUpdateChecker().releaseArguments().copy(versionName = "0.1.0-alpha.1", isFoss = false)
        val service = ReleaseServiceImpl(network, Json, abi = "arm64-v8a")
        service.latest(args)?.downloadLink shouldBe "https://example.org/arm64.apk"
        val result = GetApplicationRelease(service).await(args)
        result.shouldBeInstanceOf<GetApplicationRelease.Result.NewUpdate>()
        result.release.version shouldBe "v0.1.0-alpha.2"
        result.release.downloadLink shouldBe "https://example.org/arm64.apk"
        ReleaseServiceImpl(network, Json, abi = "x86").latest(args)?.downloadLink shouldBe
            "https://example.org/universal.apk"
    }
}
// KMK <--
