package eu.kanade.tachiyomi.data.backup

import androidx.work.Data
import androidx.work.workDataOf
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BackupJobsTest {
    @Test
    fun `all six actions carry their scope and options through WorkManager Data`() {
        val uri = "content://documents/backup"
        BackupScope.entries.forEach { scope ->
            val options = BackupOptions(history = false, animeExtensions = true, privateSettings = true, trackerTokens = true)
            val input = BackupCreateJob.manualInput(uri, options, scope)
            BackupCreateJob.scopeOf(input) shouldBe scope
            input.getString("location_uri") shouldBe uri
            input.getBoolean("is_auto_backup", true) shouldBe false
            BackupOptions.fromBooleanArray(input.getBooleanArray("options")!!) shouldBe options.forScope(scope)
        }
        RestoreScope.entries.forEach { scope ->
            val options = RestoreOptions(categories = false, customButtons = false, trackerTokens = true)
            val input = BackupRestoreJob.restoreInput(uri, options, false, scope)
            BackupRestoreJob.scopeOf(input) shouldBe scope
            input.getString("location_uri") shouldBe uri
            input.getBoolean("sync", true) shouldBe false
            RestoreOptions.fromBooleanArray(input.getBooleanArray("options")!!) shouldBe options.forScope(scope)
        }
    }

    @Test
    fun `tracker tokens require an explicit manual selection and remain separate from unified settings`() {
        val forced = BackupOptions(privateSettings = true, trackerTokens = true)
        for (scope in BackupScope.entries) {
            val automatic = forced.forScope(scope, automatic = true)
            automatic.trackerTokens shouldBe false
            automatic.privateSettings shouldBe false
            val entries = BackupOptions.settingsOptions(scope).filter { it.getter == BackupOptions::trackerTokens }
            entries.size shouldBe if (scope == BackupScope.UNIFIED) 0 else 1
            entries.forEach {
                val initial = BackupOptions().forScope(scope)
                it.getter(initial) shouldBe false
                val selected = it.setter(initial, true)
                it.getter(selected) shouldBe true
                it.setter(selected, false) shouldBe initial
            }
        }
    }

    @Test
    fun `old requests without a scope keep the default while an invalid scope cannot widen a restore`() {
        BackupCreateJob.scopeOf(Data.EMPTY) shouldBe BackupScope.UNIFIED
        BackupRestoreJob.scopeOf(Data.EMPTY) shouldBe RestoreScope.UNIFIED
        shouldThrow<IllegalArgumentException> {
            BackupRestoreJob.scopeOf(workDataOf("restore_scope" to "UNKNOWN"))
        }
        shouldThrow<IllegalArgumentException> {
            BackupCreateJob.scopeOf(workDataOf("backup_scope" to "UNKNOWN"))
        }
    }
}
