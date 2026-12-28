package animiru.feature.mpvfiles

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MpvConfigTest {
    @Test
    fun `opting out isolates copied scripts and only the private mirror is refreshed`(@TempDir root: File) {
        val defaults = MpvConfig.directory(root, useUserFiles = false)
        val user = MpvConfig.directory(root, useUserFiles = true)
        val scripts = user.resolve("scripts").apply { mkdirs() }
        scripts.resolve("old.lua").writeText("obsolete")
        scripts.resolve("aniyomi.lua").writeText("bundled")
        fun file(filename: String) = mockk<UniFile> {
            every { isFile } returns true
            every { name } returns filename
            every { openInputStream() } answers { "custom".byteInputStream() }
        }
        val entries = arrayOf(file("custom.lua"), file("aniyomi.lua"), file("../escaped.lua"), file("a\\b.lua"))
        val source = mockk<UniFile> { every { listFiles() } returns entries }

        MpvConfig.mirror(scripts, { source }, setOf("aniyomi.lua"))
        defaults.resolve("scripts/custom.lua").exists() shouldBe false
        scripts.resolve("custom.lua").readText() shouldBe "custom"
        scripts.resolve("aniyomi.lua").readText() shouldBe "bundled"
        user.resolve("escaped.lua").exists() shouldBe false
        scripts.list().orEmpty().toSet() shouldBe setOf("custom.lua", "aniyomi.lua")

        MpvConfig.mirror(scripts, { null }, setOf("aniyomi.lua"))
        scripts.list().orEmpty().toList() shouldBe listOf("aniyomi.lua")
    }
}
