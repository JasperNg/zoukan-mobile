package mihon.domain.extension.anime.model

data class AnimeExtensionStore(
    val indexUrl: String,
    val name: String,
    val badgeLabel: String,
    val signingKey: String,
    val contact: Contact,
    val isLegacy: Boolean,
    val extensionListUrl: String?,
) {
    val label: String
        get() = badgeLabel.ifBlank { name }

    /** A store imported from preferences learns its signing key on the first refresh. */
    fun acceptsSigningKey(key: String): Boolean = signingKey == NO_SIGNING_KEY || signingKey == key

    fun checkSigningKey(key: String, servedName: String) {
        if (!acceptsSigningKey(key)) {
            throw AnimeExtensionStoreChangedException(ChangedAnimeExtensionStore(this, servedName))
        }
    }

    data class Contact(
        val website: String,
        val discord: String?,
    )
}

const val NO_SIGNING_KEY = "NO_SIGNING_KEY"
