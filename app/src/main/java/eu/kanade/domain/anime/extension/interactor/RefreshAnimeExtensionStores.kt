package eu.kanade.domain.anime.extension.interactor

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores

class RefreshAnimeExtensionStores(
    private val updateStores: UpdateAnimeExtensionStores,
    private val manager: AnimeExtensionManager,
) {
    suspend operator fun invoke() {
        updateStores()
        manager.findAvailableExtensions()
    }
}
