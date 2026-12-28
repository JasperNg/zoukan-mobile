package eu.kanade.tachiyomi.e2e.backup

import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

internal const val MANGA_SOURCE = 1001L
internal const val ANIME_SOURCE = 2001L
internal const val LEGACY_SOURCE = 2002L

// Define the foreign envelope independently of BackupCodec. In particular, 600/610 belong to
// different libraries in Komikku and Anikku, and only modern Anikku writes an explicit false at 500.
@Serializable
internal class ImportArchive(
    @ProtoNumber(1) val manga: List<BackupManga> = emptyList(),
    @ProtoNumber(2) val mangaCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(3) val legacyAnime: List<BackupAnime> = emptyList(),
    @ProtoNumber(4) val legacyCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(101) val mangaSources: List<BackupSource> = emptyList(),
    @ProtoNumber(103) val legacySources: List<BackupSource> = emptyList(),
    @ProtoNumber(106) val mangaStores: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(107) val legacyStores: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(109) val legacyButtons: List<BackupCustomButtons> = emptyList(),
    @ProtoNumber(500) val isLegacy: Boolean? = null,
    @ProtoNumber(501) val anime: List<BackupAnime> = emptyList(),
    @ProtoNumber(502) val animeCategories: List<BackupCategory> = emptyList(),
    @ProtoNumber(503) val animeSources: List<BackupSource> = emptyList(),
    @ProtoNumber(505) val animeStores: List<BackupExtensionStore> = emptyList(),
    @ProtoNumber(506) val buttons: List<BackupCustomButtons> = emptyList(),
    @ProtoNumber(600) val searches: List<BackupSavedSearch> = emptyList(),
    @ProtoNumber(610) val feeds: List<BackupFeed> = emptyList(),
)

internal fun komikkuArchive(): ImportArchive {
    val search = BackupSavedSearch("Komikku search", "manga query", "[]", MANGA_SOURCE)
    return ImportArchive(
        manga = listOf(
            BackupManga(
                MANGA_SOURCE,
                "/manga/a",
                title = "Imported Title",
                customTitle = "Imported custom manga title",
                notes = "Imported Note",
                categories = listOf(7),
                chapters = listOf(
                    BackupChapter("/ch/1", "Chapter 1", read = false),
                    BackupChapter("/ch/2", "Chapter 2", read = true, bookmark = true),
                ),
            ),
            BackupManga(MANGA_SOURCE, "/manga/b", "Manga B", categories = listOf(7)),
        ),
        mangaCategories = listOf(BackupCategory("KomikkuCat", order = 7)),
        mangaSources = listOf(BackupSource("Komikku source", MANGA_SOURCE)),
        mangaStores = listOf(store("komikku")),
        searches = listOf(search, search.copy(name = "Standalone manga", query = "only in 600")),
        feeds = listOf(BackupFeed(MANGA_SOURCE, global = true, savedSearch = search)),
    )
}

internal fun anikkuArchive(): ImportArchive {
    val search = BackupSavedSearch("Anikku search", "anime query", "[]", ANIME_SOURCE)
    return ImportArchive(
        isLegacy = false,
        anime = listOf(
            BackupAnime(
                ANIME_SOURCE,
                "/anime/x",
                title = "Imported Title",
                customTitle = "Imported custom anime title",
                notes = "Imported Note",
                categories = listOf(9),
                episodes = listOf(
                    BackupEpisode("/ep/1", "Episode 1", seen = false),
                    BackupEpisode("/ep/2", "Episode 2", seen = true, fillermark = true),
                ),
            ),
            BackupAnime(ANIME_SOURCE, "/anime/y", "Anime Y", categories = listOf(9)),
        ),
        animeCategories = listOf(BackupCategory("AnikkuCat", order = 9)),
        animeSources = listOf(BackupSource("Anikku source", ANIME_SOURCE)),
        animeStores = listOf(store("anikku")),
        buttons = listOf(BackupCustomButtons("Anikku button", content = "mp.command('seek 10')")),
        searches = listOf(search, search.copy(name = "Standalone anime", query = "only in 600")),
        feeds = listOf(BackupFeed(ANIME_SOURCE, global = false, savedSearch = search)),
    )
}

internal fun legacyAnikkuArchive() = ImportArchive(
    legacyAnime = listOf(BackupAnime(LEGACY_SOURCE, "/anime/z", "Anime Legacy Z", categories = listOf(11))),
    legacyCategories = listOf(BackupCategory("LegacyCat", order = 11)),
    legacySources = listOf(BackupSource("Legacy source", LEGACY_SOURCE)),
    legacyStores = listOf(store("legacy")),
    legacyButtons = listOf(BackupCustomButtons("Legacy button", content = "mp.command('seek 15')")),
)

internal fun dualAniyomiArchive() = ImportArchive(
    manga = listOf(BackupManga(MANGA_SOURCE, "/manga/c", "Manga C", categories = listOf(1))),
    mangaCategories = listOf(BackupCategory("AniyomiMangaCat", order = 1)),
    mangaSources = listOf(BackupSource("Aniyomi manga source", MANGA_SOURCE)),
    legacyAnime = listOf(BackupAnime(ANIME_SOURCE, "/anime/z", "Anime Z", categories = listOf(1))),
    legacyCategories = listOf(BackupCategory("AniyomiAnimeCat", order = 1)),
    legacySources = listOf(BackupSource("Aniyomi anime source", ANIME_SOURCE)),
)

private fun store(name: String) = BackupExtensionStore(
    indexUrl = if (name == "komikku") "https://komikku.invalid/index.pb" else "https://$name.invalid",
    name = name,
    badgeLabel = name,
    signingKey = "a".repeat(64),
    contactWebsite = "https://$name.invalid",
    isLegacy = if (name == "komikku") false else null,
)
