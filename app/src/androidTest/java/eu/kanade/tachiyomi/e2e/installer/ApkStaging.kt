package eu.kanade.tachiyomi.e2e.installer

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.lang.Hash
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import okhttp3.CacheControl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

@Suppress("DEPRECATION")
internal fun PackageInfo.fingerprints(): List<String> {
    val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val info = checkNotNull(signingInfo)
        if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
    } else {
        signatures
    }
    return checkNotNull(certificates).map { Hash.sha256(it.toByteArray()) }
}

@Suppress("DEPRECATION")
internal suspend fun Context.downloadAndStage(pkg: String, version: Long, url: String, signingKey: String) {
    val apk = File.createTempFile("e2e-installer-", ".apk", cacheDir)
    try {
        val request = GET(url, cache = CacheControl.FORCE_NETWORK)
        Injekt.get<NetworkHelper>().client.newCall(request).awaitSuccess().use { response ->
            assertTrue("Unencrypted APK response", response.request.url.isHttps)
            val copied = apk.outputStream().use { response.body.byteStream().copyTo(it) }
            assertTrue("Empty APK for $pkg", copied > 0)
            val length = response.body.contentLength()
            if (length >= 0) assertEquals(length, copied)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive = checkNotNull(packageManager.getPackageArchiveInfo(apk.path, flags)) { "Invalid APK for $pkg" }
        assertEquals(pkg, archive.packageName)
        assertEquals(version, PackageInfoCompat.getLongVersionCode(archive))
        val signedByStore = archive.fingerprints().any { it.equals(signingKey, ignoreCase = true) }
        assertTrue("Wrong store signer for $pkg", signedByStore)

        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    assertEquals(apk.length(), apk.inputStream().use { it.copyTo(output) })
                    session.fsync(output)
                }
                assertEquals(listOf("base.apk"), session.names.toList())
                val staged = session.openRead("base.apk").use { it.readBytes() }
                assertEquals(apk.length(), staged.size.toLong())
                assertArrayEquals("Staged bytes for $pkg", apk.readBytes(), staged)
                val info = checkNotNull(installer.getSessionInfo(id))
                assertEquals(id, info.sessionId)
                assertEquals(packageName, info.installerPackageName)
                assertEquals(pkg, info.appPackageName)
                assertEquals(apk.length(), info.size)
                assertTrue(info.isActive)
            }
        } finally {
            // Never commit. Even a failed write must not leave an install or confirmation pending.
            installer.abandonSession(id)
        }
        withTimeout(10_000) { while (installer.getSessionInfo(id) != null) delay(50) }
    } finally {
        check(apk.delete())
    }
}
