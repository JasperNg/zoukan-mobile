package eu.kanade.tachiyomi.e2e.backup

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.App
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Real app databases, production backup operations and per-test file cleanup. */
abstract class BackupDeviceFixture {
    protected val app = ApplicationProvider.getApplicationContext<App>()
    internal lateinit var libraries: BackupTestLibraries
        private set

    protected val manga get() = libraries.manga
    protected val anime get() = libraries.anime
    private val files = mutableListOf<File>()
    private val errorLog = File(app.externalCacheDir, "komikku_restore_error.txt")
    private var originalLog: ByteArray? = null
    private val progress = Injekt.get<BackupRestoreStatus>().progress
    private val originalProgress = progress.value

    @Before
    fun setUp() {
        Injekt.get<BasePreferences>().shownOnboardingFlow.set(true)
        if (errorLog.isFile) {
            originalLog = errorLog.readBytes()
            check(errorLog.delete())
        }
        libraries = BackupTestLibraries(app)
    }

    @After
    fun tearDown() {
        try {
            if (::libraries.isInitialized) libraries.close()
        } finally {
            progress.value = originalProgress
            app.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
            app.cancelNotification(Notifications.ID_RESTORE_COMPLETE)
            if (errorLog.exists()) check(errorLog.delete())
            originalLog?.let(errorLog::writeBytes)
            files.forEach { check(!it.exists() || it.delete()) }
        }
    }

    private fun newFile() = File.createTempFile("e2e-backup-", ".tachibk", app.cacheDir).also { files += it }

    internal suspend fun restore(archive: ImportArchive, scope: RestoreScope) {
        val file = newFile()
        GZIPOutputStream(file.outputStream()).use { it.write(ProtoBuf.encodeToByteArray(archive)) }
        restore(file, scope)
    }

    protected suspend fun restore(
        file: File,
        scope: RestoreScope,
        options: RestoreOptions = RestoreOptions(appSettings = false, sourceSettings = false),
    ) {
        BackupRestorer(app, BackupNotifier(app), isSync = false).restore(
            Uri.fromFile(file),
            options,
            scope,
        )
        // Entry errors are reported in a log, not propagated by BackupRestorer.
        if (errorLog.isFile) fail(errorLog.readText())
    }

    protected suspend fun createBackup(
        scope: BackupScope,
        options: BackupOptions = BackupOptions(appSettings = false, sourceSettings = false),
    ): File {
        val file = newFile()
        BackupCreator(app, isAutoBackup = false).backup(Uri.fromFile(file), options, scope)
        return file
    }

    // Decode every export unscoped. Filtering again on read could hide an exporter leaking data.
    protected fun decode(file: File) = GZIPInputStream(file.inputStream()).use { BackupCodec().decode(it.readBytes()) }
}
