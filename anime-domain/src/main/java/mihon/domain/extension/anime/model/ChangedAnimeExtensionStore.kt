package mihon.domain.extension.anime.model

/** The saved URL now serves an index with a different signing key. */
data class ChangedAnimeExtensionStore(
    val store: AnimeExtensionStore,
    val servedName: String,
)

class AnimeExtensionStoreChangedException(val changed: ChangedAnimeExtensionStore) : IllegalStateException(
    "Anime extension store '${changed.store.name}' now serves '${changed.servedName}' with another signing key",
)
