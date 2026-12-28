package eu.kanade.presentation.anime.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import eu.kanade.tachiyomi.anime.data.library.AnimeLibraryUpdateJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun animeLibraryRefreshing(): Boolean {
    val context = LocalContext.current
    val running = remember(context) {
        WorkManager.getInstance(context)
            .getWorkInfosByTagFlow(AnimeLibraryUpdateJob::class.java.name)
            .map { jobs -> jobs.any { it.state == WorkInfo.State.RUNNING } }
            .distinctUntilChanged()
    }
    val refreshing by running.collectAsStateWithLifecycle(false)
    return refreshing
}
