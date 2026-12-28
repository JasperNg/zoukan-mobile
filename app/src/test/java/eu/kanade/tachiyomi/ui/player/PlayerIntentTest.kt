package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.verify
import org.junit.jupiter.api.Test

class PlayerIntentTest {
    @Test
    fun `newIntent round trips 64 bit anime and episode IDs through Android extras`() {
        val context = mockk<Context>()
        val ids = mutableMapOf<String, Long>()
        mockkConstructor(Intent::class) {
            every { anyConstructed<Intent>().putExtra(any<String>(), any<Long>()) } answers {
                ids[firstArg()] = secondArg()
                self as Intent
            }
            every { anyConstructed<Intent>().getLongExtra(any(), any()) } answers {
                ids[firstArg()] ?: secondArg()
            }
            every { anyConstructed<Intent>().getIntExtra(any(), any()) } answers { secondArg() }
            every { anyConstructed<Intent>().getStringExtra(any()) } returns null
            every { anyConstructed<Intent>().action } returns null
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }

            val intent = PlayerActivity.newIntent(context, 8_000_000_001, 9_000_000_003)
            ids shouldBe mapOf("animeId" to 8_000_000_001L, "episodeId" to 9_000_000_003L)
            PlayerRequest.parse(intent) shouldBe PlayerRequest.Library(8_000_000_001, 9_000_000_003)
            verify { anyConstructed<Intent>().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP) }
        }
    }

    @Test
    fun `missing or invalid episode extras cannot open another episode`() {
        val intent = mockk<Intent> {
            every { action } returns null
            every { getLongExtra("animeId", -1) } returns 8
            every { getLongExtra("episodeId", -1) } returns -1
        }
        PlayerRequest.parse(intent) shouldBe null
        every { intent.getLongExtra("episodeId", -1) } returns 0
        PlayerRequest.parse(intent) shouldBe null
    }

    @Test
    fun `selected hoster and video survive serializing an episode request`() {
        val extras = mutableMapOf<String, Any>()
        val intent = mockk<Intent> {
            every { action } returns null
            every { putExtra(any<String>(), any<Long>()) } answers {
                extras[firstArg()] = secondArg<Long>()
                self as Intent
            }
            every { putExtra(any<String>(), any<Int>()) } answers {
                extras[firstArg()] = secondArg<Int>()
                self as Intent
            }
            every { putExtra(any<String>(), any<String>()) } answers {
                extras[firstArg()] = secondArg<String>()
                self as Intent
            }
            every { getLongExtra(any(), any()) } answers { extras[firstArg()] as Long }
            every { getIntExtra(any(), any()) } answers { extras[firstArg()] as Int }
            every { getStringExtra(any()) } answers { extras[firstArg()] as String }
        }
        val video = Video("https://example.invalid/episode.mp4", "1080p", preferred = true)
        val hosters = listOf(Hoster(hosterName = "Main", videoList = listOf(video)))
        val request = PlayerRequest.Library(8, 19, hosters, 0, 0)
        val decoded = PlayerRequest.parse(request.writeTo(intent)) as PlayerRequest.Library
        decoded.hostIndex shouldBe 0
        decoded.videoIndex shouldBe 0
        decoded.hosters?.single()?.videoList?.single() shouldBe video
    }

    @Test
    fun `newFileIntent grants access to the local clip without a library identity`() {
        val context = mockk<Context>()
        val uri = mockk<Uri> { every { scheme } returns "content" }
        every { uri.toString() } returns "content://media/videos/23"
        var selectedAction: String? = null
        var selectedUri: Uri? = null
        var selectedTitle: String? = null
        mockkConstructor(Intent::class) {
            every { anyConstructed<Intent>().setAction(any()) } answers {
                selectedAction = firstArg()
                self as Intent
            }
            every { anyConstructed<Intent>().setDataAndType(any(), any()) } answers {
                selectedUri = firstArg()
                self as Intent
            }
            every { anyConstructed<Intent>().putExtra(Intent.EXTRA_TITLE, any<String>()) } answers {
                selectedTitle = secondArg()
                self as Intent
            }
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
            every { anyConstructed<Intent>().action } answers { selectedAction }
            every { anyConstructed<Intent>().data } answers { selectedUri }
            every { anyConstructed<Intent>().getStringExtra(Intent.EXTRA_TITLE) } answers { selectedTitle }

            val intent = PlayerActivity.newFileIntent(context, uri, "Test clip")
            PlayerRequest.parse(intent) shouldBe PlayerRequest.Local("content://media/videos/23", "Test clip")
            verify { anyConstructed<Intent>().setDataAndType(uri, "video/*") }
            verify {
                anyConstructed<Intent>().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    @Test
    fun `local clips use their filename when untitled and reject network intents`() {
        val uri = mockk<Uri> {
            every { scheme } returns "file"
            every { lastPathSegment } returns "clip.mp4"
        }
        every { uri.toString() } returns "file:///videos/clip.mp4"
        val intent = mockk<Intent> {
            every { action } returns Intent.ACTION_VIEW
            every { data } returns uri
            every { getStringExtra(Intent.EXTRA_TITLE) } returns null
        }
        PlayerRequest.parse(intent) shouldBe PlayerRequest.Local("file:///videos/clip.mp4", "clip.mp4")
        every { uri.scheme } returns "https"
        PlayerRequest.parse(intent) shouldBe null
    }
}
