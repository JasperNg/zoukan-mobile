package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PlayerChapterTest {
    @Test
    fun `mixed endings and unknown skip types do not invalidate the whole response`() {
        val response = """
            {
              "found": true,
              "results": [
                {"skipType":"op","interval":{"startTime":3,"endTime":88},"skipId":"a"},
                {"skipType":"new-type","interval":{"startTime":99,"endTime":100}},
                {"skipType":"recap","interval":{"startTime":-1,"endTime":3}},
                {"skipType":"mixed-ed","interval":{"startTime":1400,"endTime":1495}}
              ],
              "statusCode": 200
            }
        """.trimIndent()
        AniSkipApi.parseSkipTimes(response, 1480) shouldBe listOf(
            TimeStamp(3.0, 88.0, "Opening", ChapterType.Opening),
            TimeStamp(1400.0, 1480.0, "Ending", ChapterType.Ending),
        )
        AniSkipApi.parseSkipTimes("""{"found":false}""", 1480) shouldBe emptyList()
    }

    @Test
    fun `AniList mapping handles missing and nullable external IDs`() {
        AniSkipApi.parseMalId("""{"data": { "Media": { "idMal": 52701 } }}""") shouldBe 52701L
        AniSkipApi.parseMalId("""{"data":{"Media":{"idMal":null}}}""") shouldBe null
        AniSkipApi.parseMalId("""{"data":{"Media":null}}""") shouldBe null
    }

    @Test
    fun `merging an ending keeps the source opening and creates an accurate skip target`() {
        val existing = listOf(
            IndexedSegment("Intro", 0.0f, chapterType = ChapterType.Opening),
            IndexedSegment("Part 1", 85.0f),
            IndexedSegment("Part 2", 700.0f),
        )
        val ending = TimeStamp(1380.0, 1440.0, "ED", ChapterType.Ending)
        val merged = ChapterUtils.mergeChapters(existing, listOf(ending), 1440)
        merged.map { it.start } shouldBe listOf(0.0f, 85.0f, 700.0f, 1380.0f)
        val nodes = merged.map { ChapterNode(it.start, it.name) }
        nodes.map { it.chapterTitle } shouldBe listOf("Intro", "Part 1", "Part 2", "ED")
        nodes.first().chapterType shouldBe ChapterType.Opening
        nodes.last().chapterType shouldBe ChapterType.Ending
    }

    @Test
    fun `adjacent segments have a single shared boundary and out of range times are ignored`() {
        val stamps = listOf(
            TimeStamp(60.0, 145.0, "OP", ChapterType.Opening),
            TimeStamp(0.25, 60.0, "Recap", ChapterType.Recap),
            TimeStamp(1550.0, 1600.0, "Invalid", ChapterType.Ending),
            TimeStamp(300.0, 240.0, "Invalid", ChapterType.Ending),
        )
        val result = ChapterUtils.mergeChapters(emptyList(), stamps, 1440)
        result.map { it.start } shouldBe listOf(0.0f, 60.0f, 145.0f)
        result.last().chapterType shouldBe ChapterType.Other
    }
}
