package tachiyomi.data.release

import android.os.Build
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.serialization.json.Json
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class ReleaseServiceImpl(
    private val networkService: NetworkHelper,
    private val json: Json,
    // KMK -->
    private val abi: String = Build.SUPPORTED_ABIS.first(),
    // KMK <--
) : ReleaseService {

    override suspend fun latest(arguments: GetApplicationRelease.Arguments): Release? {
        // KMK -->
        if (arguments.includePrereleases) {
            // GitHub's /latest excludes prereleases, including when no stable release exists.
            return releaseNotes(arguments).firstOrNull { !it.draft }
        }
        // KMK <--
        val release = with(json) {
            networkService.client
                .newCall(GET("https://api.github.com/repos/${arguments.repository}/releases/latest"))
                .awaitSuccess()
                .parseAs<GithubRelease>()
        }

        // KMK -->
        if (release.draft || release.preRelease) return null
        val downloadLink = getDownloadLink(release, arguments.isFoss, abi) ?: return null
        // KMK <--

        return Release(
            version = release.version,
            // KMK -->
            info = release.info.orEmpty().substringBeforeLast("<!-->").replace(gitHubUsernameMentionRegex) { mention ->
                "[${mention.value}](https://github.com/${mention.value.substring(1)})"
            },
            // KMK <--
            releaseLink = release.releaseLink,
            downloadLink = downloadLink,
        )
    }

    // KMK -->
    override suspend fun releaseNotes(arguments: GetApplicationRelease.Arguments): List<Release> {
        return with(json) {
            networkService.client
                .newCall(GET("https://api.github.com/repos/${arguments.repository}/releases"))
                .awaitSuccess()
                .parseAs<List<GithubRelease>>()
                .mapNotNull { release ->
                    val downloadLink = getDownloadLink(release, arguments.isFoss, abi)
                        ?: return@mapNotNull null

                    Release(
                        version = release.version,
                        info = release.info.orEmpty().replace(gitHubUsernameMentionRegex) { mention ->
                            "[${mention.value}](https://github.com/${mention.value.substring(1)})"
                        }
                            .substringBeforeLast("<!-->")
                            // KMK -->
                            .replace(getHubDownloadBadgeRegex, "")
                            .replace(gitHubCommitsCompareRegex) { matchResult ->
                                val owner = matchResult.groups["owner"]!!.value
                                val repo = matchResult.groups["repo"]!!.value
                                val from = matchResult.groups["from"]!!.value
                                val to = matchResult.groups["to"]!!.value
                                "[$owner/$repo@$from...$to](https://github.com/$owner/$repo/compare/$from...$to)"
                            },
                        // KMK <--
                        releaseLink = release.releaseLink,
                        downloadLink = downloadLink,
                        // KMK -->
                        preRelease = release.preRelease,
                        draft = release.draft,
                        // KMK <--
                    )
                }
        }
    }
    // KMK <--

    companion object {
        // KMK -->
        private const val FOSS = "foss"
        private const val UNIVERSAL = "universal"
        private val buildType = Regex("""-(foss|arm64-v8a|armeabi-v7a|x86_64|x86|universal)(?=[-.])""")

        internal fun getDownloadLink(release: GithubRelease, isFoss: Boolean, abi: String): String? {
            val links = release.assets
                .filter { it.name.endsWith(".apk", ignoreCase = true) }
                .associate { asset -> buildType.find(asset.name)?.groupValues?.get(1) to asset.downloadLink }

            return if (isFoss) links[FOSS] else links[abi] ?: links[UNIVERSAL] ?: links[null]
        }
        // KMK <--

        /**
         * Regular expression that matches a mention to a valid GitHub username, like it's
         * done in GitHub Flavored Markdown. It follows these constraints:
         *
         * - Alphanumeric with single hyphens (no consecutive hyphens)
         * - Cannot begin or end with a hyphen
         * - Max length of 39 characters
         *
         * Convert '(@cuong-tran)' to '([@cuong-tran](https://github.com/cuong-tran))'
         *
         * Reference: https://stackoverflow.com/a/30281147
         */
        private val gitHubUsernameMentionRegex = """\B@([a-z0-9](?:-(?=[a-z0-9])|[a-z0-9]){0,38}(?<=[a-z0-9]))"""
            .toRegex(RegexOption.IGNORE_CASE)

        // KMK -->
        private val getHubDownloadBadgeRegex = """\[!\[GitHub downloads]\(.*\)]\(.*\)"""
            .toRegex(RegexOption.IGNORE_CASE)

        /**
         * Convert from: https://github.com/JasperNg/zoukan-mobile/compare/23d862d17...48fb4a2e6
         * to: [JasperNg/zoukan-mobile@23d862d17...48fb4a2e6](https://github.com/JasperNg/zoukan-mobile/compare/23d862d17...48fb4a2e6)
         */
        private val gitHubCommitsCompareRegex = """(\[[^]]+]\()?https://github\.com/(?<owner>[^/]+)/(?<repo>[^/]+)/compare/(?<from>[0-9a-f.rv]+)\.\.\.(?<to>[0-9a-f.rv]+)\)?"""
            .toRegex(RegexOption.IGNORE_CASE)
        // KMK <--
    }
}
