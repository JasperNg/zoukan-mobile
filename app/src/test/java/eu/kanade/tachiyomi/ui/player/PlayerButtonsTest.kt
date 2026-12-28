package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.ui.player.controls.components.dialogs.formatPickerValue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.custombuttons.model.CustomButton

class PlayerButtonsTest {
    private val button = CustomButton(
        id = 23,
        name = "Skip",
        isFavorite = true,
        sortIndex = 0,
        content = "mp.command('seek 85')",
        longPressContent = "aniyomi.show_text('Long press \$id')",
        onStartup = "local primary = \$isPrimary",
    )

    @Test
    fun `tap and long press dispatch separate MPV script messages`() {
        button.scriptCommand().toList() shouldBe listOf("script-message", "call_button_23")
        button.scriptCommand(longPress = true).toList() shouldBe listOf("script-message", "call_button_23_long")
    }

    @Test
    fun `button scripts preserve quoted Lua and expand the primary and ID placeholders`() {
        val other = button.copy(id = 24, isFavorite = false, content = "aniyomi.show_text('Résumé, こんにちは')")
        val scripts = Json.decodeFromString<Map<String, String>>(buttonScripts(listOf(button, other)))
        scripts.keys shouldBe setOf("call_button_23", "call_button_24")
        val first = scripts.getValue("call_button_23")
        first shouldContain "local primary = true"
        first shouldContain "mp.command('seek 85')"
        first shouldContain "aniyomi.show_text('Long press 23')"
        val next = scripts.getValue("call_button_24")
        next shouldContain "local primary = false"
        next shouldContain other.content
        buttonScripts(emptyList()) shouldBe "{}"
    }

    @Test
    fun `Lua integer picker formats durations and safely ignores invalid widths and specifiers`() {
        formatPickerValue("%ds", 85) shouldBe "85s"
        formatPickerValue("%02d", 7) shouldBe "07"
        formatPickerValue("%s %%", 60) shouldBe "60 %"
        formatPickerValue("%999999999d", 45) shouldBe "45"
        formatPickerValue("%f", 30) shouldBe "30"
        formatPickerValue("%d%d", 90) shouldBe "90"
    }

    @Test
    fun `loadfile option escaping counts UTF8 bytes and rejects unusable option names`() {
        formatMpvOptions(
            listOf("start" to "23.5", "bad,name" to "invalid", "force-media-title" to "é, 猫"),
        ) shouldBe "start=23.5,force-media-title=%7%é, 猫"
    }
}
