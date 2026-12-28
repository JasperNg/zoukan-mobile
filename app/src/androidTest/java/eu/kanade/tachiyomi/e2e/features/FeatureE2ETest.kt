package eu.kanade.tachiyomi.e2e.features

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.tachiyomi.anime.preferences.AnimeLibraryPreferences
import eu.kanade.tachiyomi.data.sync.SyncManager
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.UUID

/** The outer rule runs before MainActivity reads its preferences, and cleans up after it is destroyed. */
internal abstract class FeatureE2ETest {
    protected val compose = createAndroidComposeRule<MainActivity>()
    protected val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    protected val unique = UUID.randomUUID().toString().take(8)
    private val cleanup = ArrayDeque<suspend () -> Unit>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(
        object : TestWatcher() {
            override fun starting(description: Description) {
                with(Injekt.get<BasePreferences>()) {
                    if (!shownOnboardingFlow.get()) setForTest(shownOnboardingFlow, true)
                    setForTest(incognitoMode, false)
                    setForTest(downloadedOnly, false)
                }
                with(Injekt.get<UiPreferences>()) {
                    setForTest(tabletUiMode, TabletUiMode.NEVER)
                    setForTest(showNavHistory, true)
                    setForTest(showNavUpdates, true)
                    setForTest(animeUpdates, false)
                    setForTest(animeHistory, false)
                    setForTest(animeBrowse, false)
                    setForTest(hideFeedTab, false)
                }
                // Opening the respective tabs acknowledges badges and may select another category.
                with(Injekt.get<LibraryPreferences>()) {
                    remember(newUpdatesCount)
                    remember(lastUsedCategory)
                    setForTest(autoClearChapterCache, false)
                }
                with(Injekt.get<AnimeLibraryPreferences>()) {
                    remember(newUpdatesCount())
                    remember(lastUsedCategory())
                }
                setForTest(Injekt.get<SyncPreferences>().syncService, SyncManager.SyncService.NONE.value)
            }

            override fun finished(description: Description) {
                val failures = mutableListOf<Throwable>()
                runBlocking(Dispatchers.IO) {
                    for (undo in cleanup) {
                        runCatching { undo() }.onFailure(failures::add)
                    }
                }
                MultipleFailureException.assertEmpty(failures)
            }
        },
    ).around(compose)

    protected fun onCleanup(undo: suspend () -> Unit) {
        cleanup.addFirst(undo)
    }

    protected fun <T> remember(preference: Preference<T>) {
        val existed = preference.isSet()
        val original = preference.get()
        onCleanup {
            if (existed) preference.set(original) else preference.delete()
        }
    }

    protected fun <T> setForTest(preference: Preference<T>, value: T) {
        remember(preference)
        preference.set(value)
    }

    protected fun preserveEdits(file: File) {
        // Clearing the final custom entry does not necessarily remove the last persisted JSON document.
        val before = file.takeIf { it.isFile }?.readBytes()
        onCleanup {
            if (before != null) file.writeBytes(before) else check(!file.exists() || file.delete())
        }
    }

    /** Use the real local sources with an app-private, per-test tree. No SAF grants are needed. */
    protected fun useLocalStorage() {
        val root = File(context.cacheDir, "e2e-$unique")
        check(root.mkdir())
        onCleanup { check(root.deleteRecursively()) }
        fun usingFixture(): Boolean {
            val base = Injekt.get<StorageManager>().getLocalSourceDirectory()?.parentFile?.uri
            return base?.scheme == "file" && base.path?.trimEnd('/') == root.absolutePath
        }
        // The storage listener runs on IO. Wait for it to release the root before removing the tree.
        onCleanup {
            withTimeout(10_000) { while (usingFixture()) delay(50) }
        }
        setForTest(Injekt.get<StoragePreferences>().baseStorageDirectory, root.toUri().toString())
        await("StorageManager to switch to the fixture") { usingFixture() }
    }

    protected fun await(description: String, timeoutMs: Long = 20_000, ready: suspend () -> Boolean) {
        val done = runBlocking {
            withTimeoutOrNull(timeoutMs) {
                while (!ready()) delay(50)
                true
            }
        }
        check(done == true) { "Timed out after $timeoutMs ms waiting for $description" }
    }

    protected fun label(resource: StringResource) = context.stringResource(resource)

    protected fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil("one node matching ${matcher.description}", 20_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
        }
        return compose.onNode(matcher)
    }

    protected fun visibleText(value: String) {
        val matches = compose.onAllNodes(hasText(value), useUnmergedTree = true)
        compose.waitUntil("visible text '$value'", 20_000) {
            matches.fetchSemanticsNodes().indices.any { matches[it].isDisplayed() }
        }
    }

    protected fun gone(matcher: SemanticsMatcher) {
        compose.waitUntil("no nodes matching ${matcher.description}", 15_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
        }
    }

    protected fun tag(value: String) = node(hasTestTag(value)).assertIsDisplayed()

    protected fun text(resource: StringResource) = node(hasText(label(resource))).assertIsDisplayed()

    protected val verticalList = hasScrollToIndexAction() and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    protected fun scrollTo(
        target: SemanticsMatcher,
        list: SemanticsMatcher = verticalList,
    ): SemanticsNodeInteraction {
        node(list).performScrollToNode(target)
        return node(target).performScrollTo().assertIsDisplayed()
    }

    protected fun select(tag: String) {
        val matcher = hasTestTag(tag)
        node(matcher).assertIsDisplayed().performClick()
        node(matcher and isSelected()).assertIsDisplayed()
    }

    protected fun more(item: String) {
        tag("nav_more").assertIsSelected()
        scrollTo(hasTestTag("more_$item")).performClick()
    }

    protected fun openSettings() {
        select("nav_more")
        more("settings")
        text(MR.strings.label_settings)
    }

    protected fun up() {
        node(hasContentDescription(label(MR.strings.action_bar_up_description))).performClick()
        compose.waitForIdle()
    }

    /** Follow the same Voyager route as the app shortcuts, including the real detail screen model. */
    protected fun openDetail(destination: HomeScreen.Tab) {
        tag("nav_library")
        runBlocking { withTimeout(10_000) { HomeScreen.openTab(destination) } }
        gone(hasTestTag("nav_library"))
    }
}
