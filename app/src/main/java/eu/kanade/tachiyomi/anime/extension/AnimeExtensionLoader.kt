package eu.kanade.tachiyomi.anime.extension

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dalvik.system.PathClassLoader
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.util.lang.Hash
import eu.kanade.tachiyomi.util.storage.copyAndSetReadOnlyTo
import eu.kanade.tachiyomi.util.system.ChildFirstPathClassLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.extension.anime.model.AnimeExtensionStore
import tachiyomi.core.common.util.system.logcat
import java.io.File

/**
 * Class that handles the loading of the extensions installed in the system.
 */
@SuppressLint("PackageManagerGetSignatures")
class AnimeExtensionLoader(
    private val context: Context,
    private val preferences: AnimeSourcePreferences,
    private val trustExtension: TrustAnimeExtension,
) {

    private companion object {
        private const val EXTENSION_FEATURE = "tachiyomi.animeextension"
        private const val METADATA_SOURCE_CLASS = "tachiyomi.animeextension.class"
        private const val METADATA_SOURCE_FACTORY = "tachiyomi.animeextension.factory"
        private const val METADATA_NSFW = "tachiyomi.animeextension.nsfw"
        private const val METADATA_HAS_README = "tachiyomi.animeextension.hasReadme"
        private const val METADATA_HAS_CHANGELOG = "tachiyomi.animeextension.hasChangelog"
        private const val METADATA_TORRENT = "tachiyomi.animeextension.torrent"

        private const val METADATA_NAME = "aniyomix.name"
        private const val METADATA_EXTENSION_LIB = "aniyomix.extensionLib"
        private const val METADATA_CONTENT_WARNING = "aniyomix.contentWarning"
        private const val METADATA_IS_TORRENT = "aniyomix.torrent"

        private val SUPPORTED_LIB_VERSIONS = listOf(14.0, 16.0, 17.0)

        @Suppress("DEPRECATION")
        private val PACKAGE_FLAGS = PackageManager.GET_CONFIGURATIONS or
            PackageManager.GET_META_DATA or
            PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)

        private const val PRIVATE_EXTENSION_EXTENSION = "ext"
    }

    private fun getPrivateExtensionDir(context: Context) = File(context.filesDir, "anime-exts")

    /** Verify the selected store, package and existing signer before replacing any executable code. */
    // KMK -->
    internal suspend fun verify(file: File, expected: AnimeExtension.Available) = withContext(Dispatchers.IO) {
        val extension = requireNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath, PACKAGE_FLAGS))
        require(isPackageAnExtension(extension) && extension.packageName == expected.pkgName)
        require(PackageInfoCompat.getLongVersionCode(extension) == expected.versionCode)
        val store = trustExtension.stores().first { it.indexUrl == expected.store.indexUrl }
        val signatures = requireNotNull(getSignatures(extension))
        require(signatures.any { it.equals(store.signingKey, ignoreCase = true) })
        getAnimeExtensionPackageInfoFromPkgName(context, expected.pkgName)?.let { current ->
            require(expected.versionCode >= PackageInfoCompat.getLongVersionCode(current))
            require(signatures.containsAll(requireNotNull(getSignatures(current))))
        }

        val metadata = requireNotNull(extension.applicationInfo?.metaData)
        require(!extension.versionName.isNullOrBlank() && !metadata.getString(METADATA_SOURCE_CLASS).isNullOrBlank())
        require(extension.libraryVersion() in SUPPORTED_LIB_VERSIONS)
    }

    internal suspend fun install(file: File, expected: AnimeExtension.Available) = withContext(Dispatchers.IO) {
        verify(file, expected)
        // KMK <--
        val target = privateExtensionFile(expected.pkgName)
        val staged = File(target.parentFile, "${target.name}.part")
        try {
            file.copyAndSetReadOnlyTo(staged, overwrite = true)
            check(!staged.canWrite() && staged.renameTo(target)) { "Could not install anime extension" }
        } finally {
            staged.delete()
        }
    }

    private fun privateExtensionFile(pkgName: String): File {
        require('/' !in pkgName && '\\' !in pkgName && pkgName.isNotBlank())
        return File(getPrivateExtensionDir(context), "$pkgName.$PRIVATE_EXTENSION_EXTENSION")
    }

    internal fun uninstallPrivateExtension(pkgName: String) = privateExtensionFile(pkgName).delete()

    internal suspend fun loadExtensions(): List<AnimeLoadResult> = withContext(Dispatchers.IO) {
        val pkgManager = context.packageManager

        // Read only the feature flags of unrelated apps. Fetch signatures and manifest metadata
        // individually for matching packages to keep the package-manager response small.
        val installedPkgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pkgManager.getInstalledPackages(
                PackageManager.PackageInfoFlags.of(PackageManager.GET_CONFIGURATIONS.toLong()),
            )
        } else {
            pkgManager.getInstalledPackages(PackageManager.GET_CONFIGURATIONS)
        }

        val sharedExtPkgs = installedPkgs
            .asSequence()
            .filter { isPackageAnExtension(it) }
            .mapNotNull { sharedExtension(it.packageName) }

        val privateExtPkgs = getPrivateExtensionDir(context)
            .listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension == PRIVATE_EXTENSION_EXTENSION }
            ?.mapNotNull {
                // Just in case, since Android 14+ requires them to be read-only
                if (it.canWrite() && !it.setReadOnly()) return@mapNotNull null

                val path = it.absolutePath
                pkgManager.getPackageArchiveInfo(path, PACKAGE_FLAGS)
                    ?.apply { applicationInfo?.fixBasePaths(path) }
            }
            ?.filter { isPackageAnExtension(it) }
            ?.map { AnimeExtensionInfo(packageInfo = it, isShared = false) }
            ?.toList().orEmpty()

        val stores = trustExtension.stores()
        // A sequential scan on IO bounds peak class-loader and icon allocations.
        (sharedExtPkgs + privateExtPkgs).groupBy { it.packageInfo.packageName }.values.map { packages ->
            val selected = packages.maxBy { PackageInfoCompat.getLongVersionCode(it.packageInfo) }
            loadSafely(selected, stores)
        }
    }

    internal suspend fun loadExtensionFromPkgName(pkgName: String): AnimeLoadResult = withContext(Dispatchers.IO) {
        val info = getAnimeExtensionInfoFromPkgName(context, pkgName) ?: return@withContext AnimeLoadResult.Error
        loadSafely(info, trustExtension.stores())
    }

    private fun loadSafely(info: AnimeExtensionInfo, stores: List<AnimeExtensionStore>): AnimeLoadResult = try {
        loadExtension(context, info, stores)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Third-party source factories can also throw linkage or assertion errors.
        if (e is VirtualMachineError || e is ThreadDeath) throw e
        logcat(LogPriority.ERROR, e) { "Failed to load ${info.packageInfo.packageName}" }
        AnimeLoadResult.Error
    }

    fun getAnimeExtensionPackageInfoFromPkgName(context: Context, pkgName: String): PackageInfo? {
        return getAnimeExtensionInfoFromPkgName(context, pkgName)?.packageInfo
    }

    private fun getAnimeExtensionInfoFromPkgName(context: Context, pkgName: String): AnimeExtensionInfo? {
        val privateExtensionFile = privateExtensionFile(pkgName)
        val privatePkg = if (privateExtensionFile.isFile) {
            context.packageManager.getPackageArchiveInfo(
                privateExtensionFile.absolutePath,
                PACKAGE_FLAGS,
            )
                ?.takeIf { isPackageAnExtension(it) }
                ?.let {
                    it.applicationInfo?.fixBasePaths(privateExtensionFile.absolutePath)
                    AnimeExtensionInfo(
                        packageInfo = it,
                        isShared = false,
                    )
                }
        } else {
            null
        }

        return selectExtensionPackage(sharedExtension(pkgName), privatePkg)
    }

    private fun sharedExtension(pkgName: String): AnimeExtensionInfo? = try {
        context.packageManager.getPackageInfo(pkgName, PACKAGE_FLAGS)
            .takeIf { isPackageAnExtension(it) }
            ?.let { AnimeExtensionInfo(it, isShared = true) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * Loads an extension
     *
     * @param context The application context.
     * @param extensionInfo The extension to load.
     */
    private fun loadExtension(
        context: Context,
        extensionInfo: AnimeExtensionInfo,
        stores: List<AnimeExtensionStore>,
    ): AnimeLoadResult {
        val pkgManager = context.packageManager

        val pkgInfo = extensionInfo.packageInfo
        val appInfo = pkgInfo.applicationInfo ?: return AnimeLoadResult.Error
        if (appInfo.metaData == null) return AnimeLoadResult.Error
        val pkgName = pkgInfo.packageName

        val extName = appInfo.metaData.getString(METADATA_NAME)
            ?: pkgManager.getApplicationLabel(appInfo).toString().substringAfter("Aniyomi: ")
        val versionName = pkgInfo.versionName
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)

        if (versionName.isNullOrEmpty()) {
            logcat(LogPriority.WARN) { "Missing versionName for extension $extName" }
            return AnimeLoadResult.Error
        }

        // Validate lib version
        val libVersion = pkgInfo.libraryVersion()
        if (libVersion == null || libVersion !in SUPPORTED_LIB_VERSIONS) {
            logcat(LogPriority.WARN) {
                "Lib version is $libVersion, while only version(s) ${SUPPORTED_LIB_VERSIONS.joinToString()} are supported"
            }
            return AnimeLoadResult.Error
        }

        val isNsfw = appInfo.metaData.getInt(METADATA_CONTENT_WARNING) > 0 ||
            appInfo.metaData.getInt(METADATA_NSFW) == 1
        if (!preferences.showNsfwSource().get() && isNsfw) {
            logcat(LogPriority.WARN) { "NSFW extension $pkgName not allowed" }
            return AnimeLoadResult.Error
        }

        val isTorrent = appInfo.metaData.getBoolean(METADATA_IS_TORRENT) ||
            appInfo.metaData.getInt(METADATA_TORRENT) == 1
        val signatures = getSignatures(pkgInfo)
        if (signatures.isNullOrEmpty()) {
            logcat(LogPriority.WARN) { "Package $pkgName isn't signed" }
            return AnimeLoadResult.Error
        } else if (!trustExtension.isTrusted(pkgInfo, signatures, stores)) {
            val extension = AnimeExtension.Untrusted(
                extName,
                pkgName,
                versionName,
                versionCode,
                libVersion,
                signatures.last(),
                isNsfw = isNsfw,
                isTorrent = isTorrent,
            )
            logcat(LogPriority.WARN, message = { "Extension $pkgName isn't trusted" })
            return AnimeLoadResult.Untrusted(extension)
        }

        val classLoader = try {
            ChildFirstPathClassLoader(appInfo.sourceDir, null, context.classLoader)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Extension load error: $extName ($pkgName)" }
            return AnimeLoadResult.Error
        }

        val sources = appInfo.metaData.getString(METADATA_SOURCE_CLASS)!!
            .split(";")
            .map {
                val sourceClass = it.trim()
                if (sourceClass.startsWith(".")) {
                    pkgInfo.packageName + sourceClass
                } else {
                    sourceClass
                }
            }
            .flatMap { name ->
                try {
                    instantiate(name, classLoader)
                } catch (_: LinkageError) {
                    instantiate(name, PathClassLoader(appInfo.sourceDir, null, context.classLoader))
                }
            }

        // Resolve source metadata here so a bad extension cannot abort the source manager's first emission.
        require(sources.isNotEmpty())
        val langs = sources.map {
            require(it.id != 0L && it.name.isNotBlank())
            it.lang
        }.toSet()
        val lang = when (langs.size) {
            0 -> ""
            1 -> langs.first()
            else -> "all"
        }

        val extension = AnimeExtension.Installed(
            name = extName,
            pkgName = pkgName,
            versionName = versionName,
            versionCode = versionCode,
            libVersion = libVersion,
            lang = lang,
            isNsfw = isNsfw,
            isTorrent = isTorrent,
            sources = sources,
            pkgFactory = appInfo.metaData.getString(METADATA_SOURCE_FACTORY),
            icon = appInfo.loadIcon(pkgManager),
            isShared = extensionInfo.isShared,
            store = stores.firstOrNull { store -> signatures.any { it.equals(store.signingKey, ignoreCase = true) } },
        )
        return AnimeLoadResult.Success(extension)
    }

    private fun PackageInfo.libraryVersion() = applicationInfo?.metaData?.getInt(METADATA_EXTENSION_LIB)
        ?.takeUnless { it == 0 }
        ?.toDouble()
        ?: versionName?.substringBeforeLast('.')?.toDoubleOrNull()

    private fun instantiate(name: String, loader: ClassLoader): List<AnimeSource> {
        return when (val instance = Class.forName(name, false, loader).getDeclaredConstructor().newInstance()) {
            is AnimeSource -> listOf(instance)
            is AnimeSourceFactory -> instance.createSources()
            else -> error("Unknown anime source class $name")
        }
    }

    /**
     * Choose which extension package to use based on version code
     *
     * @param shared extension installed to system
     * @param private extension installed to data directory
     */
    private fun selectExtensionPackage(shared: AnimeExtensionInfo?, private: AnimeExtensionInfo?): AnimeExtensionInfo? {
        when {
            private == null && shared != null -> return shared
            shared == null && private != null -> return private
            shared == null && private == null -> return null
        }

        return if (PackageInfoCompat.getLongVersionCode(shared!!.packageInfo) >=
            PackageInfoCompat.getLongVersionCode(private!!.packageInfo)
        ) {
            shared
        } else {
            private
        }
    }

    /**
     * Returns true if the given package is an extension.
     *
     * @param pkgInfo The package info of the application.
     */
    private fun isPackageAnExtension(pkgInfo: PackageInfo): Boolean {
        return pkgInfo.reqFeatures.orEmpty().any { it.name == EXTENSION_FEATURE }
    }

    /**
     * Returns the signatures of the package or null if it's not signed.
     *
     * @param pkgInfo The package info of the application.
     * @return List SHA256 digest of the signatures
     */
    private fun getSignatures(pkgInfo: PackageInfo): List<String>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        }
            ?.map { Hash.sha256(it.toByteArray()) }
            ?.toList()
    }

    /**
     * On Android 13+ the ApplicationInfo generated by getPackageArchiveInfo doesn't
     * have sourceDir which breaks assets loading (used for getting icon here).
     */
    private fun ApplicationInfo.fixBasePaths(apkPath: String) {
        if (sourceDir == null) {
            sourceDir = apkPath
        }
        if (publicSourceDir == null) {
            publicSourceDir = apkPath
        }
    }

    private data class AnimeExtensionInfo(
        val packageInfo: PackageInfo,
        val isShared: Boolean,
    )
}
