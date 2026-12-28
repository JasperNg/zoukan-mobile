package eu.kanade.domain.sync

import android.content.SharedPreferences
import eu.kanade.tachiyomi.data.sync.SyncManager.SyncService
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class SyncPreferencesTest {

    @Test
    fun `backups keep their existing SyncYomi and WebDAV selections`() {
        val syncYomi = restoredPreferences(1)
        syncYomi.syncService.get() shouldBe SyncService.SYNCYOMI.value
        syncYomi.isSyncEnabled() shouldBe true

        val webDav = restoredPreferences(3)
        webDav.syncService.get() shouldBe SyncService.WEB_DAV.value
        webDav.isSyncEnabled() shouldBe true
    }

    @Test
    fun `retired and unknown provider IDs leave syncing disabled`() {
        for (id in listOf(0, 2, 99)) {
            val preferences = restoredPreferences(id)
            preferences.syncService.get() shouldBe SyncService.NONE.value
            preferences.isSyncEnabled() shouldBe false
        }
    }

    private fun restoredPreferences(id: Int): SyncPreferences {
        val stored = mockk<SharedPreferences> {
            every { contains("sync_service") } returns true
            every { getInt("sync_service", any()) } returns id
        }
        return SyncPreferences(AndroidPreferenceStore(mockk(), stored))
    }
}
