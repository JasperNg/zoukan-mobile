package eu.kanade.tachiyomi.anime.ui.browse

import cafe.adriel.voyager.core.annotation.InternalVoyagerApi
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.ScreenModelStore
import cafe.adriel.voyager.core.screen.Screen
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

@OptIn(InternalVoyagerApi::class)
internal abstract class AnimeScreenModelTest {
    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    protected inline fun <reified T : ScreenModel> screenModel(noinline factory: () -> T): T =
        ScreenModelStore.getOrPut(javaClass.name, null, factory)

    @AfterEach
    fun tearDown() {
        val holder = javaClass.name
        ScreenModelStore.onDispose(mockk<Screen> { every { key } returns holder })
        Dispatchers.resetMain()
    }
}
