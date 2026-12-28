package eu.kanade.tachiyomi.anime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Bundle
import eu.kanade.domain.anime.extension.interactor.TrustAnimeExtension
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionLoader
import eu.kanade.tachiyomi.anime.extension.AnimeLoadResult
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.util.lang.Hash
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import java.io.File

class AnimeExtensionLoaderTest {
    @Test
    @Suppress("DEPRECATION")
    fun `only anime APKs are inspected and untrusted code stays unloaded`(@TempDir dir: File) = runTest {
        val feature = "tachiyomi.animeextension"
        fun pkg(name: String, declared: String) = mockk<PackageInfo>().apply {
            packageName = name
            reqFeatures = arrayOf(mockk<FeatureInfo>().also { it.name = declared })
        }
        val manga = pkg("test.manga", "tachiyomi.extension")
        val metadata = mockk<Bundle> {
            every { getString("aniyomix.name") } returns "Sample"
            every { getInt("aniyomix.extensionLib") } returns 17
            every { getInt("aniyomix.contentWarning") } returns 0
            every { getInt("tachiyomi.animeextension.nsfw") } returns 0
            every { getBoolean("aniyomix.torrent") } returns false
            every { getInt("tachiyomi.animeextension.torrent") } returns 1
        }
        val certificate = byteArrayOf(1, 2, 3)
        val anime = pkg("test.anime", feature).apply {
            applicationInfo = mockk<ApplicationInfo>().also { it.metaData = metadata }
            versionName = "17.3"
            versionCode = 3
            signatures = arrayOf(mockk<Signature> { every { toByteArray() } returns certificate })
        }
        val packages = mockk<PackageManager> {
            every { getInstalledPackages(PackageManager.GET_CONFIGURATIONS) } returns listOf(manga, anime)
            every { getPackageInfo("test.anime", any<Int>()) } returns anime
        }
        val app = mockk<Context> {
            every { packageManager } returns packages
            every { filesDir } returns dir
        }
        val stores = mockk<AnimeExtensionStoreRepository> { coEvery { getAll() } returns emptyList() }
        val preferences = mockk<AnimeSourcePreferences> {
            every { trustedExtensions() } returns InMemoryPreference("trusted", null, emptySet())
            every { showNsfwSource() } returns InMemoryPreference("nsfw", null, false)
        }
        val loader = AnimeExtensionLoader(app, preferences, TrustAnimeExtension(stores, preferences))
        val result = loader.loadExtensions().single().shouldBeInstanceOf<AnimeLoadResult.Untrusted>().extension
        result.pkgName shouldBe "test.anime"
        result.signatureHash shouldBe Hash.sha256(certificate)
        result.libVersion shouldBe 17.0
        result.isTorrent shouldBe true
        every { metadata.getInt("aniyomix.contentWarning") } returns 1
        loader.loadExtensions().single() shouldBe AnimeLoadResult.Error
        verify(exactly = 0) { packages.getPackageInfo("test.manga", any<Int>()) }
        verify(exactly = 0) { app.classLoader }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `a mismatched APK signer is rejected before any extension files are published`(@TempDir dir: File) = runTest {
        val store = AnimeExtensionStore(
            "https://example.org/index.pb",
            "Sample",
            "",
            Hash.sha256("expected"),
            AnimeExtensionStore.Contact("https://example.org", null),
            false,
            null,
        )
        val archive = dir.resolve("candidate.apk").apply { writeText("test contents") }
        val signer = mockk<Signature> { every { toByteArray() } returns "other".encodeToByteArray() }
        val info = mockk<PackageInfo>().apply {
            packageName = "test.anime"
            reqFeatures = arrayOf(mockk<FeatureInfo>().also { it.name = "tachiyomi.animeextension" })
            versionCode = 4
            signatures = arrayOf(signer)
        }
        val packages = mockk<PackageManager> {
            every { getPackageArchiveInfo(archive.absolutePath, any<Int>()) } returns info
        }
        val context = mockk<Context> {
            every { packageManager } returns packages
            every { filesDir } returns dir
        }
        val stores = mockk<AnimeExtensionStoreRepository> { coEvery { getAll() } returns listOf(store) }
        val selected = mockk<AnimeExtension.Available>()
        every { selected.pkgName } returns "test.anime"
        every { selected.versionCode } returns 4L
        every { selected.store } returns store
        val loader = AnimeExtensionLoader(context, mockk(), TrustAnimeExtension(stores, mockk()))
        shouldThrow<IllegalArgumentException> { loader.install(archive, selected) }
        verify(exactly = 1) { signer.toByteArray() }
        verify(exactly = 0) { packages.getPackageInfo("test.anime", any<Int>()) }
        dir.resolve("anime-exts").exists() shouldBe false
    }
}
