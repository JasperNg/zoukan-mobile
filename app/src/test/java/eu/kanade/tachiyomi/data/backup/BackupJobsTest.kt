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
    fun `every create control changes its own fixed WorkManager bit in both directions`() {
        val fields = listOf<(BackupOptions) -> Boolean>(
            BackupOptions::libraryEntries, BackupOptions::categories, BackupOptions::chapters,
            BackupOptions::tracking, BackupOptions::history, BackupOptions::readEntries,
            BackupOptions::appSettings, BackupOptions::extensionStores, BackupOptions::sourceSettings,
            BackupOptions::privateSettings, BackupOptions::customInfo, BackupOptions::savedSearchesFeeds,
            BackupOptions::customButtons, BackupOptions::animeExtensions, BackupOptions::trackerTokens,
        )
        for (scope in BackupScope.entries) {
            val controls = BackupOptions.libraryOptions(scope) + BackupOptions.settingsOptions(scope)
            val hidden = when (scope) {
                BackupScope.UNIFIED -> setOf(14)
                BackupScope.MANGA_ONLY -> setOf(6, 8, 9, 12, 13)
                BackupScope.ANIME_ONLY -> setOf(6, 8, 9)
            }
            controls.map { fields.indexOf(it.getter) }.sorted() shouldBe fields.indices.filterNot { it in hidden }
            for (entry in controls) {
                val initial = BackupOptions().forScope(scope)
                entry.enabled(initial) shouldBe true
                for (enabled in listOf(true, false)) {
                    val selected = entry.setter(initial, enabled)
                    entry.getter(selected) shouldBe enabled
                    val expected = fields.map { if (it == entry.getter) enabled else it(initial) }
                    selected.asBooleanArray().toList() shouldBe expected
                    val input = BackupCreateJob.manualInput("file", selected, scope)
                    val bits = Data.fromByteArray(input.toByteArray()).getBooleanArray("options")!!
                    bits.toList() shouldBe fields.map { it(selected.forScope(scope)) }
                    BackupOptions.fromBooleanArray(bits) shouldBe selected.forScope(scope)
                    bits[fields.indexOf(entry.getter)] shouldBe enabled
                }
            }
        }
    }

    @Test
    fun `every restore control including the installer survives WorkManager serialization at its fixed index`() {
        val fields = listOf<(RestoreOptions) -> Boolean>(
            RestoreOptions::libraryEntries, RestoreOptions::categories, RestoreOptions::appSettings,
            RestoreOptions::extensionStores, RestoreOptions::sourceSettings, RestoreOptions::savedSearchesFeeds,
            RestoreOptions::customButtons, RestoreOptions::installMissingExtensions, RestoreOptions::trackerTokens,
        )
        val controls = RestoreOptions.options
        controls.map { fields.indexOf(it.getter) }.sorted() shouldBe fields.indices.filterNot { it == 7 }
        for (scope in RestoreScope.entries) {
            val initial = RestoreOptions().forScope(scope)
            for ((index, field) in fields.withIndex()) {
                for (enabled in listOf(true, false)) {
                    val selected = if (index == 7) {
                        initial.copy(installMissingExtensions = enabled)
                    } else {
                        controls.single { it.getter == field }.setter(initial, enabled)
                    }
                    selected.asBooleanArray().toList() shouldBe fields.map { if (it == field) enabled else it(initial) }
                    val input = BackupRestoreJob.restoreInput("file", selected, false, scope)
                    val bits = Data.fromByteArray(input.toByteArray()).getBooleanArray("options")!!
                    val hidden = when (scope) {
                        RestoreScope.UNIFIED -> setOf(8)
                        RestoreScope.MANGA_ONLY -> setOf(2, 4, 6)
                        RestoreScope.ANIME_ONLY -> setOf(2, 4)
                    }
                    bits[index] shouldBe (enabled && index !in hidden)
                    RestoreOptions.fromBooleanArray(bits) shouldBe selected.forScope(scope)
                }
            }
        }
    }

    @Test
    fun `dependent selections cannot submit orphan history private settings or an installer request`() {
        for (scope in BackupScope.entries) {
            val options = BackupOptions(libraryEntries = false)
            val controls = BackupOptions.libraryOptions(scope)
            controls.filterNot { it.enabled(options) }.map { it.getter } shouldBe listOf(
                BackupOptions::chapters,
                BackupOptions::tracking,
                BackupOptions::history,
                BackupOptions::readEntries,
                BackupOptions::customInfo,
            )
            val noItems = BackupOptions(chapters = false)
            controls.single { it.getter == BackupOptions::history }.enabled(noItems) shouldBe false
            noItems.forScope(scope).history shouldBe false
        }
        val private = BackupOptions.settingsOptions.single { it.getter == BackupOptions::privateSettings }
        val off = BackupOptions(appSettings = false, sourceSettings = false, privateSettings = true)
        private.enabled(off) shouldBe false
        off.forScope(BackupScope.UNIFIED).privateSettings shouldBe false
        private.enabled(off.copy(appSettings = true)) shouldBe true
        private.enabled(off.copy(sourceSettings = true)) shouldBe true
        val install = RestoreOptions(libraryEntries = false, extensionStores = false, installMissingExtensions = true)
        install.canInstallExtensions() shouldBe false
        for (scope in RestoreScope.entries) {
            install.forScope(scope).installMissingExtensions shouldBe false
            install.copy(libraryEntries = true).forScope(scope).installMissingExtensions shouldBe true
            install.copy(extensionStores = true).forScope(scope).installMissingExtensions shouldBe true
        }
    }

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
