package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import mihon.domain.extension.model.ExtensionStore

@Serializable
data class BackupExtensionStore(
    @ProtoNumber(1) var indexUrl: String,
    @ProtoNumber(2) var name: String,
    @ProtoNumber(3) var badgeLabel: String? = null,
    @ProtoNumber(5) var signingKey: String,
    @ProtoNumber(4) var contactWebsite: String,
    @ProtoNumber(6) var contactDiscord: String? = null,
    @ProtoNumber(7) var isLegacy: Boolean? = null,
    @ProtoNumber(8) var extensionListUrl: String? = null,
) {
    // BackupExtensionRepos uses the same first five fields and a base URL instead of an index URL.
    val storeUrl: String
        get() = if (isLegacy == null) "$repositoryUrl/repo.json" else indexUrl

    internal val repositoryUrl: String
        get() = indexUrl.trimEnd('/').removeSuffix("/index.min.json").removeSuffix("/index.json")
            .removeSuffix("/repo.json")

    // Legacy consumers append /repo.json themselves. Preserve native store URLs for newer stores.
    internal fun asRepository() = if (isLegacy != false && repositoryUrl != indexUrl) {
        copy(indexUrl = repositoryUrl, isLegacy = null)
    } else {
        this
    }
}

val backupExtensionStoreMapper = { store: ExtensionStore ->
    BackupExtensionStore(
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
