// KMK -->
package eu.kanade.tachiyomi.extension.installer

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

internal object ShizukuStatus {
    fun isReady(
        connected: () -> Boolean = { Shizuku.pingBinder() },
        permission: () -> Int = { Shizuku.checkSelfPermission() },
    ): Boolean = try {
        connected() && permission() == PackageManager.PERMISSION_GRANTED
    } catch (_: RuntimeException) {
        // The binder can die between the two calls.
        false
    }
}
// KMK <--
