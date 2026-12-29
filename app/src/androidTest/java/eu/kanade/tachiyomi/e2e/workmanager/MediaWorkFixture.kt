package eu.kanade.tachiyomi.e2e.workmanager

import android.Manifest
import android.app.ActivityManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.tachiyomi.e2e.features.LocalMediaE2ETest
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.DownloadPageLoader
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.runners.model.MultipleFailureException
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * LocalMediaE2ETest's outer rule skips onboarding before launching MainActivity, keeps the app
 * visible for foreground promotion and restores preferences and the private tree after destruction.
 */
internal abstract class MediaWorkFixture : LocalMediaE2ETest() {
    protected val work get() = WorkManager.getInstance(context)
    private val teardown = ArrayDeque<suspend () -> Unit>()

    protected fun afterTest(action: suspend () -> Unit) {
        teardown.addFirst(action)
    }

    @After
    fun releaseResources() {
        val failures = mutableListOf<Throwable>()
        runBlocking(Dispatchers.IO) {
            for (action in teardown) runCatching { action() }.onFailure(failures::add)
        }
        MultipleFailureException.assertEmpty(failures)
    }

    protected inline fun <reified W : ListenableWorker> runWorker(
        input: Data = Data.EMPTY,
        foreground: Boolean = true,
    ) {
        if (foreground) verifyForegroundSetup()
        val request = OneTimeWorkRequestBuilder<W>().setInputData(input).build()
        afterTest { work.cancelWorkById(request.id).result.get(10, TimeUnit.SECONDS) }
        work.enqueue(request).result.get(10, TimeUnit.SECONDS)
        val name = W::class.java.simpleName
        var promoted = false
        lateinit var info: WorkInfo
        await("$name to finish", 90_000) {
            info = checkNotNull(work.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS))
            if (foreground && !promoted) promoted = hasForegroundWorker()
            info.state.isFinished
        }
        assertEquals("$name, attempts=${info.runAttemptCount}", WorkInfo.State.SUCCEEDED, info.state)
        // setForegroundSafely() can swallow a rejected foreground start. Success alone misses it.
        if (foreground) assertTrue("$name never entered the foreground", promoted)
    }

    @Suppress("DEPRECATION")
    protected fun verifyForegroundSetup() {
        // A still-running service from the previous backup could otherwise satisfy the next assertion.
        await("previous WorkManager foreground service to stop") { !hasForegroundWorker() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val permission = context.checkSelfPermission(Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC)
            assertEquals(PackageManager.PERMISSION_GRANTED, permission)
            val service = context.packageManager.getServiceInfo(ComponentName(context, FOREGROUND_SERVICE), 0)
            assertTrue(service.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0)
        }
    }

    @Suppress("DEPRECATION") // Since O the service list is scoped to the calling app, which is exactly what we need.
    protected fun hasForegroundWorker() = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(Int.MAX_VALUE).any {
            it.pid == Process.myPid() && it.foreground && it.service.className == FOREGROUND_SERVICE
        }

    protected fun configureReader() = with(Injekt.get<ReaderPreferences>()) {
        setForTest(archiveReaderMode, ReaderPreferences.ArchiveReaderMode.LOAD_FROM_FILE)
        setForTest(defaultReadingMode, ReadingMode.LEFT_TO_RIGHT.flagValue)
        setForTest(pageLayout, PagerConfig.PageLayout.SINGLE_PAGE)
        setForTest(useAutoWebtoon, false)
        setForTest(navigateToPan, false)
        setForTest(pageTransitionsPager, false)
        setForTest(cropBorders, false)
        setForTest(showNavigationOverlayNewUser, false)
        setForTest(showNavigationOverlayOnStart, false)
    }

    protected fun awaitPage(reader: ReaderActivity, chapterId: Long, number: Int, count: Int, archive: Boolean, width: Int) {
        await("decoded page $number of $count for chapter $chapterId") {
            compose.runOnUiThread {
                check(!reader.isFinishing) { "Reader closed before showing page $number" }
                val state = reader.viewModel.state.value
                val chapter = state.viewerChapters?.currChapter ?: return@runOnUiThread false
                val loader = chapter.pageLoader
                // Local CBZs also resolve through DownloadProvider. Only those delegate to ArchivePageLoader here.
                val local = loader is DownloadPageLoader && loader.isLocal && loader.isArchive == archive
                val pages = chapter.pages ?: return@runOnUiThread false
                local && chapter.chapter.id == chapterId && pages.size == count &&
                    state.currentPage == number && pages[number - 1].status == Page.State.Ready &&
                    reader.binding.viewerContainer.descendants.filterIsInstance<SubsamplingScaleImageView>().any {
                        it.isReady && it.sWidth == width && it.sHeight > 0 && it.getGlobalVisibleRect(Rect())
                    }
            }
        }
    }

    protected fun configurePlayer() {
        with(Injekt.get<PlayerPreferences>()) {
            setForTest(defaultPlayerOrientationType(), PlayerOrientation.Portrait)
            setForTest(aniSkipEnabled(), false)
            setForTest(autoplayEnabled(), false)
            setForTest(pipOnExit(), false)
            setForTest(rememberPlayerBrightness(), false)
            setForTest(rememberPlayerVolume(), false)
            setForTest(playerSpeed(), 1f)
        }
        setForTest(Injekt.get<AdvancedPlayerPreferences>().mpvUserFiles(), false)
    }

    protected fun awaitVideo(
        activity: PlayerActivity,
        title: String,
        height: Int = 90,
        file: File? = null,
        afterSeconds: Double = 0.5,
    ): AniyomiMPVView {
        lateinit var playing: AniyomiMPVView
        await("decoded MPV frames for $title", 45_000) {
            compose.runOnUiThread {
                check(!activity.isFinishing) { "Player closed before playing $title" }
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                val view = content.descendants.filterIsInstance<AniyomiMPVView>().singleOrNull()
                    ?: return@runOnUiThread false
                val engine = view.mpv ?: return@runOnUiThread false
                playing = view
                activity.active && engine.isInitialized && view.holder.surface.isValid &&
                    engine.getPropertyString("media-title")?.contains(title) == true &&
                    (file == null || engine.getPropertyString("path") == file.absolutePath) &&
                    engine.getPropertyInt("video-params/w") == 160 && engine.getPropertyInt("video-params/h") == height &&
                    (engine.getPropertyDouble("time-pos") ?: 0.0) > afterSeconds
            }
        }
        return playing
    }

    protected fun assertReleased(view: AniyomiMPVView) {
        await("MPV surface detachment") {
            compose.runOnUiThread { !view.isAttachedToWindow && !view.holder.surface.isValid }
        }
        compose.runOnUiThread {
            assertTrue(view.isExiting)
            assertNull(view.mpv)
            assertFalse(view.holder.surface.isValid)
        }
    }

    private companion object {
        const val FOREGROUND_SERVICE = "androidx.work.impl.foreground.SystemForegroundService"
    }
}
