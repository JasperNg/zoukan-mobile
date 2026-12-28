package eu.kanade.tachiyomi.ui.player

import android.content.Intent
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList

internal sealed interface PlayerRequest {
    data class Library(
        val animeId: Long,
        val episodeId: Long,
        val hosters: List<Hoster>? = null,
        val hostIndex: Int = -1,
        val videoIndex: Int = -1,
    ) : PlayerRequest {
        fun writeTo(intent: Intent): Intent = intent.apply {
            putExtra(ANIME_ID, animeId)
            putExtra(EPISODE_ID, episodeId)
            if (!hosters.isNullOrEmpty()) {
                putExtra(HOSTERS, hosters.serialize())
                putExtra(HOST_INDEX, hostIndex)
                putExtra(VIDEO_INDEX, videoIndex)
            }
        }
    }

    data class Local(val uri: String, val title: String?) : PlayerRequest

    companion object {
        private const val ANIME_ID = "animeId"
        private const val EPISODE_ID = "episodeId"
        private const val HOSTERS = "hostList"
        private const val HOST_INDEX = "hostIndex"
        private const val VIDEO_INDEX = "vidIndex"

        fun parse(intent: Intent): PlayerRequest? {
            if (intent.action == Intent.ACTION_VIEW) {
                val uri = intent.data ?: return null
                if (uri.scheme != "content" && uri.scheme != "file") return null
                return Local(uri.toString(), intent.getStringExtra(Intent.EXTRA_TITLE) ?: uri.lastPathSegment)
            }

            val animeId = intent.getLongExtra(ANIME_ID, -1)
            val episodeId = intent.getLongExtra(EPISODE_ID, -1)
            if (animeId <= 0 || episodeId <= 0) return null
            val hosters = intent.getStringExtra(HOSTERS)?.let {
                runCatching { it.toHosterList() }.getOrNull()?.takeIf(List<Hoster>::isNotEmpty)
            }
            return Library(
                animeId,
                episodeId,
                hosters,
                intent.getIntExtra(HOST_INDEX, -1),
                intent.getIntExtra(VIDEO_INDEX, -1),
            )
        }
    }
}
