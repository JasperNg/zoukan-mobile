package mihon.data.extension.anime.repository

import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.supervisorScope
import logcat.LogPriority
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.data.extension.anime.service.storeResult
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.model.NO_SIGNING_KEY
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.core.common.util.system.logcat
import kotlin.coroutines.cancellation.CancellationException

class AnimeExtensionStoreRepositoryImpl(
    private val service: AnimeExtensionStoreService,
    private val handler: AnimeDatabaseHandler,
) : AnimeExtensionStoreRepository {
    override suspend fun insert(indexUrl: String): Result<Unit> = storeResult {
        save(indexUrl, refresh = false)
    }

    override suspend fun insertFromPreference(indexUrl: String, name: String) {
        val fileName = indexUrl.toHttpUrl().pathSegments.last()
        handler.await(inTransaction = true) {
            if (anime_extension_storeQueries.get(indexUrl).executeAsOneOrNull() != null) return@await
            anime_extension_storeQueries.upsert(
                indexUrl = indexUrl,
                name = name,
                badgeLabel = name,
                signingKey = NO_SIGNING_KEY,
                contactWebsite = indexUrl,
                contactDiscord = null,
                isLegacy = fileName == "index.min.json" || fileName == "repo.json",
                extensionListUrl = null,
            )
        }
    }

    override suspend fun refreshAll() {
        getAll().forEach { store ->
            storeResult {
                save(store.indexUrl, refresh = true)
            }.onFailure {
                logcat(LogPriority.ERROR, it) { "Failed to refresh anime extension store '${store.name}'" }
            }
        }
    }

    private suspend fun save(indexUrl: String, refresh: Boolean) {
        val store = service.fetch(indexUrl).getOrThrow()
        handler.await(inTransaction = true) {
            // A refresh may finish after removal. A redirect may also point to a different saved store.
            val current = anime_extension_storeQueries.get(indexUrl, ::extensionStoreMapper).executeAsOneOrNull()
            if (refresh && current == null) return@await
            current?.checkSigningKey(store.signingKey, store.name)
            if (indexUrl != store.indexUrl) {
                anime_extension_storeQueries.get(store.indexUrl, ::extensionStoreMapper).executeAsOneOrNull()
                    ?.checkSigningKey(store.signingKey, store.name)
                if (current != null) anime_extension_storeQueries.delete(indexUrl)
            }
            upsert(store)
        }
    }

    private fun AnimeDatabase.upsert(store: AnimeExtensionStore) {
        anime_extension_storeQueries.upsert(
            indexUrl = store.indexUrl,
            name = store.name,
            badgeLabel = store.badgeLabel,
            signingKey = store.signingKey,
            contactWebsite = store.contact.website,
            contactDiscord = store.contact.discord,
            isLegacy = store.isLegacy,
            extensionListUrl = store.extensionListUrl,
        )
    }

    override suspend fun fetchExtensions(): List<AnimeExtension.Available> {
        return try {
            supervisorScope {
                getAll().map { store ->
                    async {
                        service.getExtensions(store).onFailure {
                            this@AnimeExtensionStoreRepositoryImpl.logcat(LogPriority.ERROR, it) {
                                "Failed to fetch extensions for anime store '${store.name}'"
                            }
                        }
                    }
                }
                    .awaitAll()
                    .flatMap { it.getOrDefault(emptyList()) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            emptyList()
        }
    }

    override suspend fun getAll(): List<AnimeExtensionStore> {
        return handler.awaitList { anime_extension_storeQueries.getAll(::extensionStoreMapper) }
    }

    override fun getAllAsFlow(): Flow<List<AnimeExtensionStore>> {
        return handler.subscribeToList { anime_extension_storeQueries.getAll(::extensionStoreMapper) }
    }

    override fun getCountAsFlow(): Flow<Long> {
        return handler.subscribeToOne { anime_extension_storeQueries.getCount() }
    }

    override suspend fun remove(indexUrl: String) {
        return handler.await { anime_extension_storeQueries.delete(indexUrl) }
    }

    private fun extensionStoreMapper(
        indexUrl: String,
        name: String,
        badgeLabel: String,
        signingKey: String,
        contactWebsite: String,
        contactDiscord: String?,
        isLegacy: Boolean,
        extensionListUrl: String?,
    ): AnimeExtensionStore = AnimeExtensionStore(
        indexUrl = indexUrl,
        name = name,
        badgeLabel = badgeLabel,
        signingKey = signingKey,
        contact = AnimeExtensionStore.Contact(
            website = contactWebsite,
            discord = contactDiscord,
        ),
        isLegacy = isLegacy,
        extensionListUrl = extensionListUrl,
    )
}
