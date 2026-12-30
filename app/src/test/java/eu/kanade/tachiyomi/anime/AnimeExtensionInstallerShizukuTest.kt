// KMK -->
package eu.kanade.tachiyomi.anime

import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.base.BasePreferences.ExtensionInstaller
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionInstaller
import eu.kanade.tachiyomi.anime.extension.AnimeExtensionLoader
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.installer.ShizukuStatus
import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.File

class AnimeExtensionInstallerShizukuTest {
    @Test
    fun `verified system installs use the selected service and private installs use the loader`() = runTest {
        val loader = mockk<AnimeExtensionLoader>(relaxed = true)
        val preferences = mockk<BasePreferences>()
        val apk = File("extension.apk")
        val extension = mockk<AnimeExtension.Available>()
        val routed = mutableListOf<ExtensionInstaller>()
        val installer = AnimeExtensionInstaller(mockk(), loader, mockk(), mockk(), { preferences.extensionInstaller.get() }) { file, mode ->
            file shouldBe apk
            routed += mode
            InstallStep.Error
        }
        val modes = listOf(ExtensionInstaller.SHIZUKU, ExtensionInstaller.PACKAGEINSTALLER)
        for (mode in modes) {
            every { preferences.extensionInstaller.get() } returns mode
            installer.installDownloaded(apk, extension) shouldBe InstallStep.Error
        }
        every { preferences.extensionInstaller.get() } returns ExtensionInstaller.PRIVATE
        installer.installDownloaded(apk, extension) shouldBe InstallStep.Installed
        routed shouldBe modes
        coVerify(exactly = 2) { loader.verify(apk, extension) }
        coVerify(exactly = 1) { loader.install(apk, extension) }
    }

    @Test
    fun `readiness requires a live binder and permission`() {
        ShizukuStatus.isReady({ true }, { 0 }) shouldBe true
        ShizukuStatus.isReady({ true }, { -1 }) shouldBe false
        ShizukuStatus.isReady({ false }, { throw AssertionError() }) shouldBe false
        ShizukuStatus.isReady({ true }, { error("binder died") }) shouldBe false
    }
}
// KMK <--
