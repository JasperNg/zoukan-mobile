package eu.kanade.tachiyomi.e2e.features

import android.app.ActivityManager
import android.content.pm.PackageItemInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsSelected
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class AppLaunchAndDeGoogleE2ETest : FeatureE2ETest() {
    @Test
    @Suppress("DEPRECATION")
    fun aospLaunchHasZoukanShellPipAndLazyTorrentServiceWithoutGoogleComponents() {
        val pm = context.packageManager
        assertEquals("app.zoukan.dev", context.packageName)
        assertTrue(pm.getApplicationLabel(context.applicationInfo).contains("Zoukan"))
        tag("nav_library").assertIsSelected()
        for (tab in listOf("anime", "updates", "history", "browse", "more")) tag("nav_$tab")

        val info = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or
                PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        val entries = buildList<PackageItemInfo> {
            add(requireNotNull(info.applicationInfo))
            addAll(info.activities.orEmpty())
            addAll(info.services.orEmpty())
            addAll(info.providers.orEmpty())
        }
        val forbidden = listOf(
            "com.google.android.gms",
            "com.google.firebase",
            "GoogleDriveLoginActivity",
            "CastOptionsProvider",
            "ExpandedControlsActivity",
        )
        val manifest = buildList {
            for (entry in entries) {
                entry.name?.let(::add)
                entry.metaData?.let { metadata ->
                    for (key in metadata.keySet()) add("${entry.name}: $key=${metadata.get(key)}")
                }
            }
            info.activities.orEmpty().mapNotNullTo(this) { it.targetActivity }
            info.providers.orEmpty().mapNotNullTo(this) { it.authority }
        }
        val leaks = manifest.filter { item -> forbidden.any { item.contains(it, ignoreCase = true) } }
        assertTrue("Unwanted manifest entries: $leaks", leaks.isEmpty())

        val player = info.activities.orEmpty().single { it.name == PlayerActivity::class.java.name }
        // AOSP ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE is hidden from the public SDK.
        assertTrue("PlayerActivity must support PiP", player.flags and 0x400000 != 0)
        val torrent = TorrentServerService::class.java.name
        assertTrue(info.services.orEmpty().any { it.name == torrent })
        // Since Android O this API still reports services owned by the calling app.
        val services = requireNotNull(context.getSystemService(ActivityManager::class.java))
        assertFalse(
            "Torrent service started with the app",
            services.getRunningServices(Int.MAX_VALUE).any { it.service.className == torrent },
        )
    }
}
