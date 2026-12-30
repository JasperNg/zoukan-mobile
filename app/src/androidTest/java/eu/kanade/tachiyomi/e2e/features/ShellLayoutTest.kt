package eu.kanade.tachiyomi.e2e.features

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.more.settings.screen.SettingsMainScreen
import eu.kanade.presentation.more.settings.screen.SettingsSearchScreen
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.presentation.util.LocalBackPress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.NavigationRail

@RunWith(AndroidJUnit4::class)
class ShellLayoutTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun allSixDestinationsAreReachableAt300Dp() {
        var clicked = -1
        ui.setContent {
            TachiyomiTheme {
                Box(Modifier.height(300.dp)) {
                    NavigationRail {
                        repeat(6) { index ->
                            NavigationRailItem(
                                selected = index == 0,
                                onClick = { clicked = index },
                                icon = { Text(index.toString()) },
                                label = { Text(if (index == 5) "More" else "Tab $index") },
                            )
                        }
                    }
                }
            }
        }
        ui.onNodeWithText("More").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(5, clicked) }
        ui.onNodeWithText("Tab 0").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(0, clicked) }
    }

    @Test
    fun playerControlAppearsInSearchAndResetClearsResults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val title = context.stringResource(AYMR.strings.pref_panel_opacity)
        ui.setContent { TachiyomiTheme { Navigator(SettingsSearchScreen()) } }
        ui.onNode(hasSetTextAction()).performTextInput(title)
        val result = hasText(title) and hasClickAction() and !hasSetTextAction()
        ui.onNode(result).assertIsDisplayed()
        ui.onNodeWithContentDescription(context.stringResource(MR.strings.action_reset)).performClick()
        ui.onNode(result).assertDoesNotExist()
    }

    @Test
    fun tabletCategoriesCanMountWithSearchAsTheRestoredRoot() {
        ui.setContent {
            TachiyomiTheme {
                Navigator(SettingsSearchScreen()) {
                    CompositionLocalProvider(LocalBackPress provides {}) {
                        SettingsMainScreen.Content(twoPane = true)
                    }
                }
            }
        }
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("settings_player"))
        ui.onNodeWithTag("settings_player").assertIsDisplayed()
    }
}
