package mihon.domain.extension.anime.model

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.anime.domain.source.model.SourceNotInstalledException

class AnimeExtensionStoreTest {
    private val store = AnimeExtensionStore(
        indexUrl = "https://example.org/index.pb",
        name = "Store",
        badgeLabel = "S",
        signingKey = "saved key",
        contact = AnimeExtensionStore.Contact("https://example.org", null),
        isLegacy = false,
        extensionListUrl = null,
    )

    @Test
    fun `label uses a non-blank badge or the store name`() {
        store.label shouldBe "S"
        store.copy(badgeLabel = " ").label shouldBe "Store"
    }

    @Test
    fun `only an uninitialized preference import can learn a new key`() {
        store.acceptsSigningKey("saved key") shouldBe true
        store.acceptsSigningKey("other key") shouldBe false
        store.copy(signingKey = NO_SIGNING_KEY).acceptsSigningKey("other key") shouldBe true
    }

    @Test
    fun `available sources produce anime stubs with the original identity`() = runTest {
        val source = AnimeExtension.Available.AnimeSource(42, "en", "Example", "https://example.org")
        val stub = source.toStubSource()
        stub.id shouldBe source.id
        stub.lang shouldBe source.lang
        stub.name shouldBe source.name
        shouldThrow<SourceNotInstalledException> { stub.getHosterList(SEpisode.create()) }
        shouldThrow<SourceNotInstalledException> { stub.getVideoList(Hoster()) }
    }
}
