// KMK -->
package tachiyomi.data.release

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReleaseServiceImplTest {
    private fun release(vararg names: String) = GithubRelease(
        version = "v0.1.0-alpha.2",
        info = "",
        releaseLink = "https://example.org/release",
        assets = names.map { GitHubAsset(it, "https://example.org/$it") },
        preRelease = true,
    )

    @Test
    fun `selects only APKs for the requested ABI`() {
        val abis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        val release = release(
            *abis.map { "$BASE-$it.apk" }.toTypedArray(),
            "$BASE-arm64-v8a.apk.sha256",
            "$BASE-universal.apk",
        )

        for (abi in abis) {
            ReleaseServiceImpl.getDownloadLink(release, false, abi) shouldBe "https://example.org/$BASE-$abi.apk"
        }
    }

    @Test
    fun `prefers universal fallback before unqualified APK and ignores other files`() {
        val release = release("$BASE-x86_64.apk", "$BASE-universal.apk", "$BASE.apk", "checksums.txt")
        ReleaseServiceImpl.getDownloadLink(release, false, "x86") shouldBe "https://example.org/$BASE-universal.apk"
        ReleaseServiceImpl.getDownloadLink(release, false, "arm64-v8a") shouldBe "https://example.org/$BASE-universal.apk"
        ReleaseServiceImpl.getDownloadLink(release, true, "x86") shouldBe null
        ReleaseServiceImpl.getDownloadLink(release("$BASE.APK"), false, "x86") shouldBe "https://example.org/$BASE.APK"
        ReleaseServiceImpl.getDownloadLink(release("checksums.txt"), false, "x86") shouldBe null
    }

    private companion object {
        const val BASE = "zoukan-v0.1.0-alpha.2"
    }
}
// KMK <--
