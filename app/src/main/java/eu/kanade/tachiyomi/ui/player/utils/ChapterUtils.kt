package eu.kanade.tachiyomi.ui.player.utils

import androidx.compose.ui.graphics.Color
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import tachiyomi.i18n.aniyomi.AYMR
import kotlin.math.abs

class ChapterUtils {
    companion object {
        const val ANIYOMI_CHAPTER_IDENTIFIER = ";aniyomi="

        fun ChapterType.getStringRes(): StringResource? = when (this) {
            ChapterType.Opening -> AYMR.strings.player_chapter_type_opening
            ChapterType.Ending -> AYMR.strings.player_chapter_type_ending
            ChapterType.Recap -> AYMR.strings.player_chapter_type_recap
            ChapterType.MixedOp -> AYMR.strings.player_chapter_type_mixedop
            ChapterType.Other -> null
        }

        fun mergeChapters(
            currentChapters: List<IndexedSegment>,
            stamps: List<TimeStamp>,
            duration: Int? = null,
        ): List<IndexedSegment> {
            val limit = duration?.takeIf { it > 0 }?.toDouble() ?: Double.POSITIVE_INFINITY
            val sortedStamps = stamps.filter {
                it.start.isFinite() && it.end.isFinite() && it.start >= 0 && it.start < limit && it.end > it.start
            }.sortedBy { it.start }.distinctBy { it.start }
            val chapters = sortedStamps.mapIndexed { i, it ->
                val startTime = if (i == 0 && it.start < 1.0) {
                    0.0
                } else {
                    it.start
                }
                val startChapter = IndexedSegment(
                    index = -2, // Index -2 is used to indicate that this is an external chapter
                    name = it.name + ANIYOMI_CHAPTER_IDENTIFIER + it.type.ordinal,
                    start = startTime.toFloat(),
                    color = if (it.type == ChapterType.Other) Color.Unspecified else Color(0xFFD8BBDF),
                    chapterType = it.type,
                )
                val nextStart = sortedStamps.getOrNull(i + 1)?.start
                val isNotLastChapter = it.end < limit - 1.0
                val isNotAdjacent = nextStart == null || it.end < nextStart - 1.0
                if (isNotLastChapter && isNotAdjacent) {
                    val endChapter = IndexedSegment(
                        index = -1,
                        name = "",
                        start = it.end.toFloat(),
                    )
                    return@mapIndexed listOf(startChapter, endChapter)
                } else {
                    listOf(startChapter)
                }
            }.flatten()
            val playerChapters = currentChapters.filter { playerChapter ->
                chapters.none { chapter ->
                    abs(chapter.start - playerChapter.start) < 1.0 && chapter.index == -2
                }
            }.map {
                // MPV exposes only title and time. Preserve a prior source's skip type when
                // later AniSkip timestamps are combined with an existing list of chapters.
                val name = if (it.chapterType == ChapterType.Other) {
                    it.name
                } else {
                    it.name.substringBeforeLast(ANIYOMI_CHAPTER_IDENTIFIER) +
                        ANIYOMI_CHAPTER_IDENTIFIER + it.chapterType.ordinal
                }
                it.copy(name = name)
            }.sortedBy { it.start }.mapIndexed { i, it ->
                if (i == 0 && it.start < 1.0) {
                    IndexedSegment(
                        it.name,
                        0.0f,
                        index = it.index,
                        chapterType = it.chapterType,
                    )
                } else {
                    it
                }
            }
            val filteredChapters = chapters.filter { chapter ->
                playerChapters.none { playerChapter ->
                    abs(chapter.start - playerChapter.start) < 1.0 && chapter.index != -2
                }
            }
            val startChapter = if ((playerChapters + filteredChapters).isNotEmpty() &&
                playerChapters.none { it.start == 0.0f } &&
                filteredChapters.none { it.start == 0.0f }
            ) {
                listOf(
                    IndexedSegment(
                        index = -1,
                        name = "",
                        start = 0.0f,
                    ),
                )
            } else {
                emptyList()
            }

            val combined = (startChapter + playerChapters + filteredChapters).sortedBy { it.start }

            // Remove any adjacent "empty" chapters
            return combined.filterIndexed { index, segment ->
                if (index == 0) {
                    true
                } else {
                    val previousSegment = combined[index - 1]
                    !(segment.name.isEmpty() && previousSegment.name.isEmpty())
                }
            }
        }
    }
}
