package eu.kanade.presentation.anime.browse

import androidx.compose.ui.unit.Density
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AnimeBrowseCellsTest {
    @Test
    fun `a dense setting adapts to the padded viewport and spacing`() {
        with(AnimeBrowseCells(10)) {
            Density(1f).calculateCrossAxisCellSizes(344, 4) shouldBe listOf(112, 112, 112)
            Density(1f).calculateCrossAxisCellSizes(319, 4).size shouldBe 2
            Density(2f).calculateCrossAxisCellSizes(640, 8) shouldBe listOf(208, 208, 208)
            Density(1f).calculateCrossAxisCellSizes(80, 4) shouldBe listOf(80)
            Density(1f).calculateCrossAxisCellSizes(1200, 4).size shouldBe 10
        }
    }

    @Test
    fun `a lower requested count stays fixed on wide displays`() {
        with(AnimeBrowseCells(2)) {
            Density(1f).calculateCrossAxisCellSizes(900, 4) shouldBe listOf(448, 448)
        }
    }
}
