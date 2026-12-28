package eu.kanade.tachiyomi.network

import android.content.SharedPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class NetworkPreferencesTest {

    @Test
    fun `a retired DNS provider falls back to system DNS without remapping other providers`() {
        val stored = mockk<SharedPreferences> {
            every { contains("doh_provider") } returns true
        }
        val preferences = NetworkPreferences(AndroidPreferenceStore(mockk(), stored))
        every { stored.getInt("doh_provider", any()) } returns 2
        preferences.dohProvider.get() shouldBe -1

        for (id in listOf(-1, 1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)) {
            every { stored.getInt("doh_provider", any()) } returns id
            preferences.dohProvider.get() shouldBe id
        }
    }
}
