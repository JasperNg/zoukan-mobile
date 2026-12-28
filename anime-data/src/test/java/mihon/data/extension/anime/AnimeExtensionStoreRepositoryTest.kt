package mihon.data.extension.anime

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mihon.data.extension.anime.model.NetworkLegacyAnimeExtensionRepo
import mihon.data.extension.anime.repository.AnimeExtensionStoreRepositoryImpl
import mihon.domain.extension.anime.interactor.AddAnimeExtensionStore
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStoreCountAsFlow
import mihon.domain.extension.anime.interactor.GetAnimeExtensionStores
import mihon.domain.extension.anime.interactor.RemoveAnimeExtensionStore
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import mihon.domain.extension.anime.model.AnimeExtensionStoreChangedException
import mihon.domain.extension.anime.model.NO_SIGNING_KEY
import org.junit.jupiter.api.Test
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseFactory
import tachiyomi.anime.data.withAnimeDatabase

class AnimeExtensionStoreRepositoryTest {

    private val service = storeService(
        LEGACY_URL to fixture("index.min.json"),
        REPO_URL to fixture("repo.json"),
        PROTO_URL to fixture("index.pb.gz"),
    )

    @Test
    fun `add list refresh and remove a Yuzono store through the domain interactors`() = runTest {
        withAnimeDatabase { handler ->
            val repository = AnimeExtensionStoreRepositoryImpl(service, handler)
            val count = GetAnimeExtensionStoreCountAsFlow(repository)
            val stores = GetAnimeExtensionStores(repository)
            count().first() shouldBe 0L

            repository.insertFromPreference(LEGACY_URL, "Legacy")
            stores.get().single().signingKey shouldBe NO_SIGNING_KEY
            repository.fetchExtensions().map { it.name } shouldBe listOf("AnimeOnsen", "Stremio")

            UpdateAnimeExtensionStores(repository)()
            val updated = stores.subscribe().first().single()
            updated shouldBe service.fetch(PROTO_URL).getOrThrow()
            repository.fetchExtensions().all { it.store == updated } shouldBe true
            AddAnimeExtensionStore(repository)(LEGACY_URL).getOrThrow()
            AddAnimeExtensionStore(repository)(PROTO_URL).getOrThrow()
            count().first() shouldBe 1L

            repository.insertFromPreference(PROTO_URL, "Old preference")
            stores.get().single() shouldBe updated
            RemoveAnimeExtensionStore(repository)(updated.indexUrl)
            count().first() shouldBe 0L
            stores.get() shouldBe emptyList()
        }
    }

    @Test
    fun `refresh does not replace a saved signing key or overwrite a different store at the target URL`() = runTest {
        withAnimeDatabase { handler ->
            val repository = AnimeExtensionStoreRepositoryImpl(service, handler)
            handler.await {
                anime_extension_storeQueries.upsert(PROTO_URL, "Saved", "S", "old key", BASE_URL, null, false, null)
            }
            repository.insertFromPreference(REPO_URL, "Migrating")
            val before = repository.getAll().toSet()
            repository.refreshAll()
            repository.getAll().toSet() shouldBe before
            repository.remove(REPO_URL)
            repository.fetchExtensions() shouldBe emptyList()
        }
    }

    @Test
    fun `adding the same store directly or via a legacy redirect cannot replace its signing key`() = runTest {
        withAnimeDatabase { handler ->
            val repository = AnimeExtensionStoreRepositoryImpl(service, handler)
            handler.await {
                anime_extension_storeQueries.upsert(PROTO_URL, "Saved", "S", "old key", BASE_URL, null, false, null)
            }
            val saved = repository.getAll().single()
            for (url in listOf(PROTO_URL, LEGACY_URL)) {
                val failure = repository.insert(url).exceptionOrNull()
                failure.shouldBeInstanceOf<AnimeExtensionStoreChangedException>().changed.store shouldBe saved
                repository.getAll().single() shouldBe saved
            }
        }
    }

    @Test
    fun `a failed index leaves healthy stores and their extensions available`() = runTest {
        withAnimeDatabase { handler ->
            val repository = AnimeExtensionStoreRepositoryImpl(service, handler)
            repository.insert(PROTO_URL).getOrThrow()
            repository.insert("$BASE_URL/missing.pb").isFailure shouldBe true
            repository.getAll().size shouldBe 1
            repository.insertFromPreference("$BASE_URL/missing.pb", "Missing")
            repository.refreshAll()
            repository.fetchExtensions().map { it.name } shouldBe listOf("AnimeOnsen", "Stremio")
        }
    }

    @Test
    fun `the Anikku database migration preserves legacy metadata and resolves a missing short name`() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            driver.execute(
                null,
                """
                    CREATE TABLE extension_repos (
                        base_url TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        short_name TEXT,
                        website TEXT NOT NULL,
                        signing_key_fingerprint TEXT UNIQUE NOT NULL
                    )
                """.trimIndent(),
                0,
            )
            val meta = Json.decodeFromString<NetworkLegacyAnimeExtensionRepo>(fixture("repo.json").decodeToString()).meta
            driver.execute(null, "INSERT INTO extension_repos VALUES (?, ?, NULL, ?, ?)", 4) {
                bindString(0, BASE_URL)
                bindString(1, meta.name)
                bindString(2, meta.website)
                bindString(3, meta.signingKeyFingerprint)
            }
            AnimeDatabase.Schema.migrate(driver, 47, 48)
            val store = AnimeDatabaseFactory.create(driver).anime_extension_storeQueries.getAll().executeAsOne()
            store.index_url shouldBe REPO_URL
            store.badge_label shouldBe meta.name
            store.contact_website shouldBe meta.website
            store.signing_key shouldBe meta.signingKeyFingerprint
            store.is_legacy shouldBe true
            store.extension_list_url shouldBe null
        }
    }
}
