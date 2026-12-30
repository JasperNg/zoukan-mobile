package tachiyomi.domain.release.interactor

import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class GetApplicationRelease(
    private val service: ReleaseService,
) {
    // KMK -->
    /**
     * Checks for a release newer than the installed version.
     *
     * From the first page of releases, prerelease subscribers get the highest newer version.
     * Stable-only checks keep the existing one-version-at-a-time upgrade path.
     * With [Arguments.peek], all newer releases are returned combined.
     */
    // KMK <--
    suspend fun await(arguments: Arguments): Result {
        // KMK -->
        // Thrown so the callers' error handling reports it, instead of never finding an update
        val currentVersion = arguments.currentVersion()
            ?: throw IllegalStateException("Can't parse the installed version name: ${arguments.versionName}")
        val newerReleases = service.releaseNotes(arguments)
            .filter { !it.draft && (arguments.includePrereleases || !it.preRelease) }
            .mapNotNull { release ->
                parseReleaseVersion(arguments.isPreview, release.version)
                    ?.takeIf { it > currentVersion }
                    ?.let { release to it }
            }
        if (newerReleases.isEmpty()) return Result.NoNewUpdate
        if (arguments.peek) {
            // "What's coming" lists every upcoming release, not only the next one
            return Result.NewUpdate(newerReleases.sortedByVersionDescending().getLatest()!!)
        }

        val byVersion = compareBy<Pair<Release, ReleaseVersion>> { it.second }
        val next = if (arguments.includePrereleases) {
            newerReleases.maxWith(byVersion)
        } else {
            newerReleases.minWith(byVersion)
        }.first
        return Result.NewUpdate(listOf(next).getLatest()!!)
        // KMK <--
    }

    // KMK -->
    /**
     * Release notes of the installed version and the releases before it.
     */
    suspend fun awaitReleaseNotes(arguments: Arguments): Result {
        val currentVersion = arguments.currentVersion()
        val latest = service.releaseNotes(arguments)
            .filter { !it.draft && (arguments.includePrereleases || !it.preRelease) }
            .map { release -> release to parseReleaseVersion(arguments.isPreview, release.version) }
            .filter { (_, version) ->
                // Keep every release if the installed version can't be parsed
                currentVersion == null ||
                    (version != null && version <= currentVersion)
            }
            .sortedByVersionDescending()
            .getLatest()
            ?: return Result.NoNewUpdate
        return Result.NewUpdate(latest)
    }

    private fun Arguments.currentVersion(): ReleaseVersion? {
        return if (isPreview) {
            ReleaseVersion(listOf(commitCount))
        } else {
            parseReleaseVersion(isPreview = false, versionTag = versionName)
        }
    }
    // KMK <--

    data class Arguments(
        val isFoss: Boolean,
        /** If current version is Preview (beta) build */
        val isPreview: Boolean,
        /** Commit count of current version */
        val commitCount: Int,
        /** Current version name, could be version tag (v0.1.2) or commit count (r1234) */
        val versionName: String,
        /** Repository name */
        val repository: String,
        /** Force check for new update */
        val forceCheck: Boolean = false,
        // KMK -->
        /**
         * Only peeking at upcoming releases ("What's coming"): return all newer releases combined
         * instead of the next one
         */
        val peek: Boolean = false,
        val includePrereleases: Boolean = false,
        // KMK <--
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }
}

// KMK -->
internal fun List<Release>.getLatest(): Release? {
    return firstOrNull()
        ?.copy(
            info = joinToString("\r-----\r") {
                "## ${it.version}\r\r" +
                    it.info
            },
        )
}

// Accept short legacy versions (1.2), ignoring build metadata and numeric debug commit suffixes.
private val versionPattern = Regex(
    """v?([0-9]+(?:[.][0-9]+)*)(?:-([a-zA-Z0-9-]+(?:[.][a-zA-Z0-9-]+)*))?(?:[+][a-zA-Z0-9.-]+)?""",
)

internal fun parseReleaseVersion(isPreview: Boolean, versionTag: String): ReleaseVersion? {
    if (isPreview) {
        return versionTag.removePrefix("r").toIntOrNull()?.let { ReleaseVersion(listOf(it)) }
    }

    val (core, suffix) = versionPattern.matchEntire(versionTag)?.destructured ?: return null
    val numbers = core.split('.').map { it.toIntOrNull() ?: return null }
    val prerelease = if (suffix.all(Char::isDigit)) emptyList() else suffix.split('.')
    return ReleaseVersion(numbers, prerelease)
}

internal data class ReleaseVersion(
    val numbers: List<Int>,
    val prerelease: List<String> = emptyList(),
) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int {
        for (i in 0..<maxOf(numbers.size, other.numbers.size)) {
            val diff = numbers.getOrElse(i) { 0 }.compareTo(other.numbers.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }

        // A stable release follows all prereleases of the same core version.
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            return prerelease.isEmpty().compareTo(other.prerelease.isEmpty())
        }
        for (i in 0..<minOf(prerelease.size, other.prerelease.size)) {
            val a = prerelease[i]
            val b = other.prerelease[i]
            val numericA = a.all(Char::isDigit)
            val numericB = b.all(Char::isDigit)
            val diff = when {
                numericA && numericB -> compareValuesBy(a, b, String::length, { it })
                numericA -> -1
                numericB -> 1
                else -> a.compareTo(b)
            }
            if (diff != 0) return diff
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }
}

/** Sort by version instead of publication date, keeping unparseable tags last. */
internal fun List<Pair<Release, ReleaseVersion?>>.sortedByVersionDescending(): List<Release> {
    return sortedByDescending { it.second }.map { it.first }
}
// KMK <--
