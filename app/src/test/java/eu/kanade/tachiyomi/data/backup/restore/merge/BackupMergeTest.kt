package eu.kanade.tachiyomi.data.backup.restore.merge

import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.data.backup.BackupCodec
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.BackupScope
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupAnime
import eu.kanade.tachiyomi.data.backup.models.BackupAnimeTracking
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupCustomButtons
import eu.kanade.tachiyomi.data.backup.models.BackupEpisode
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreScope
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Test

class BackupMergeTest {
    private val codec = BackupCodec()
    private val manga = FakeMangaStore()
    private val anime = FakeAnimeStore()
    private val errors = mutableListOf<String>()
    private val mangaSearch = BackupSavedSearch("Books", "chapter", "[]", 7)
    private val animeSearch = BackupSavedSearch("Shows", "episode", "[]", 7)
    private val mangaFeed = BackupFeed(7, global = false, mangaSearch)
    private val animeFeed = BackupFeed(7, global = true, animeSearch)
    private val preferences = listOf(BackupPreference("key", StringPreferenceValue("incoming")))

    // Deliberately collide local IDs, URLs, category orders, source IDs and tracker IDs across domains.
    private val local = Backup(
        backupManga = listOf(
            BackupManga(
                7, "/entry", "Manga A", customTitle = "My book", notes = "My reading notes",
                thumbnailUrl = "book.jpg", customThumbnailUrl = "local-book.jpg", viewer_flags = 47, chapterFlags = 29,
                dateAdded = 11, categories = listOf(1), excludedScanlators = listOf("Local group"),
                chapters = listOf(
                    BackupChapter("1", "First", read = true, lastPageRead = 41),
                    BackupChapter("2", "Second", bookmark = true, lastPageRead = 7),
                ),
                history = listOf(BackupHistory("1", 500, 9), BackupHistory("2", 7, 300)),
                tracking = listOf(BackupTracking(3, 123, mediaId = 44, lastChapterRead = 7f, score = 8f, status = 2)),
            ),
        ),
        backupCategories = listOf(BackupCategory("Keep books", 1, flags = 71, hidden = true)),
        backupSources = listOf(BackupSource("Local comic source", 7)),
        backupAnime = listOf(
            BackupAnime(
                7, "/entry", "Anime X", customTitle = "My show", notes = "My watching notes",
                thumbnailUrl = "show.jpg", customThumbnailUrl = "local-show.jpg", viewer_flags = 56, episodeFlags = 36,
                dateAdded = 14, categories = listOf(1), excludedScanlators = listOf("Local fansubs"),
                episodes = listOf(
                    BackupEpisode("1", "One", seen = true, fillermark = true, lastSecondSeen = 1080),
                    BackupEpisode("2", "Two", bookmark = true, lastSecondSeen = 74),
                ),
                history = listOf(BackupHistory("1", 600, 13), BackupHistory("2", 8, 430)),
                tracking = listOf(BackupAnimeTracking(3, 567, mediaId = 44, lastEpisodeSeen = 8f, score = 9f, status = 4)),
            ),
        ),
        backupAnimeCategories = listOf(BackupCategory("Keep shows", 1, flags = 72)),
        backupAnimeSources = listOf(BackupSource("Local TV source", 7)),
        backupCustomButton = listOf(BackupCustomButtons("Skip", true, 0, "keep this")),
    )

    private val incoming = Backup(
        backupManga = listOf(
            BackupManga(
                7, "/entry", "Remote book", customTitle = "Overwrite", notes = "Replace notes",
                thumbnailUrl = "remote.jpg", customThumbnailUrl = "remote-custom.jpg", version = 9999,
                favorite = false, categories = listOf(1, 5, 5), excludedScanlators = listOf("New group", "New group"),
                chapters = listOf(
                    BackupChapter("1", "Changed name", bookmark = true, lastPageRead = 2),
                    BackupChapter("2", "Second", read = true, lastPageRead = 51),
                    BackupChapter("3", "Third", lastPageRead = 19),
                    BackupChapter("3", "Repeated", bookmark = true, lastPageRead = 1),
                ),
                history = listOf(
                    BackupHistory("1", 1, 43),
                    BackupHistory("1", 21, 11),
                    BackupHistory("2", 5000, 24),
                    BackupHistory("3", 100, 50),
                ),
                tracking = listOf(
                    BackupTracking(3, 9, mediaId = 44, lastChapterRead = 11f, score = 1f, status = 6),
                    BackupTracking(4, 55, mediaId = 120, lastChapterRead = 4f),
                ),
                mergedMangaReferences = listOf(reference("/book")),
            ),
            BackupManga(7, "/book", "Manga B", customTitle = "New book", categories = listOf(1)),
        ),
        backupCategories = listOf(
            BackupCategory("New books", 1),
            BackupCategory("New books", 2),
            BackupCategory("Keep books", 5),
        ),
        backupSources = listOf(BackupSource("Imported books", 7)),
        backupSavedSearches = listOf(mangaSearch, mangaSearch),
        backupFeeds = listOf(mangaFeed, mangaFeed, BackupFeed(7)),
        backupExtensionStores = listOf(store("Manga"), store("Manga")),
        backupAnime = listOf(
            // Child before parent with file IDs unrelated to local database IDs.
            BackupAnime(
                7, "/show", "Anime Y", customTitle = "New series", categories = listOf(1),
                parentId = 300, id = 301, seasonNumber = 2.0, seasonFlags = 17, seasonSourceOrder = 6,
            ),
            BackupAnime(
                7, "/entry", "Remote show", customTitle = "Overwrite", notes = "Replace notes",
                thumbnailUrl = "remote.jpg", customThumbnailUrl = "remote-custom.jpg", version = 9999,
                favorite = false, categories = listOf(1, 5, 5), excludedScanlators = listOf("New fansubs"),
                id = 300, fetchType = FetchType.Seasons,
                episodes = listOf(
                    BackupEpisode("1", "Changed name", bookmark = true, lastSecondSeen = 12),
                    BackupEpisode("2", "Two", seen = true, fillermark = true, lastSecondSeen = 1450),
                    BackupEpisode(
                        "3",
                        "Three",
                        lastSecondSeen = 120,
                        totalSeconds = 1200,
                        summary = "Episode summary",
                        previewUrl = "preview.jpg",
                        fillermarkLegacy = true,
                    ),
                    BackupEpisode("3", "Repeated", bookmark = true, lastSecondSeen = 1),
                ),
                history = listOf(
                    BackupHistory("1", 1, 87),
                    BackupHistory("1", 222, 13),
                    BackupHistory("2", 9000, 34),
                    BackupHistory("3", 456, 123),
                ),
                tracking = listOf(
                    BackupAnimeTracking(3, 9, mediaId = 44, lastEpisodeSeen = 13f, score = 1f, status = 6),
                    BackupAnimeTracking(4, 66, mediaId = 140, lastEpisodeSeen = 5f),
                ),
                mergedMangaReferences = listOf(reference("/show")),
            ),
        ),
        backupAnimeCategories = listOf(
            BackupCategory("New shows", 1),
            BackupCategory("New shows", 2),
            BackupCategory("Keep shows", 5),
        ),
        backupAnimeSources = listOf(BackupSource("Imported TV", 7)),
        backupAnimeSavedSearches = listOf(animeSearch, animeSearch),
        backupAnimeFeeds = listOf(animeFeed, animeFeed, BackupFeed(7)),
        backupAnimeExtensionStores = listOf(store("Anime"), store("Anime")),
        backupCustomButton = listOf(
            BackupCustomButtons("Skip", false, 99, "replace"),
            BackupCustomButtons("Next", true, 1, "forward"),
            BackupCustomButtons("Next", false, 2, "duplicate"),
        ),
        backupPreferences = preferences,
        backupSourcePreferences = listOf(BackupSourcePreferences("source_7", preferences)),
    )

    private fun reference(url: String) = BackupMergedMangaReference(true, true, 1, 2, true, "/entry", url, 7)

    private fun store(name: String) = BackupExtensionStore(
        "https://$name.example/repo.json",
        name,
        signingKey = name,
        contactWebsite = "https://$name.example",
        isLegacy = true,
    )

    private suspend fun restore(
        bytes: ByteArray,
        scope: RestoreScope = RestoreScope.UNIFIED,
        options: RestoreOptions = RestoreOptions(),
        expectedTokens: List<BackupPreference> = emptyList(),
    ) {
        val selected = codec.decode(bytes, scope)
        if (scope != RestoreScope.UNIFIED) {
            selected.backupPreferences shouldBe expectedTokens
            selected.backupSourcePreferences.isEmpty() shouldBe true
        }
        BackupMerger(
            mangaStore = {
                check(scope != RestoreScope.ANIME_ONLY)
                manga
            },
            animeStore = {
                check(scope != RestoreScope.MANGA_ONLY)
                anime
            },
            onError = { errors.add(it) },
        ).restore(selected, scope, options)
    }

    // KMK -->
    @Test
    fun `opted in restore imports both empty catalogs and retains existing store keys and library data`() = runTest {
        val fire = 6084907896154116083L
        val pahe = 9163675745699695675L
        val books = store("Keiyoushi").copy(indexUrl = "https://books.example/index.pb", isLegacy = false)
        val shows = store("Yuzono")
        val archive = Backup(
            backupManga = listOf(BackupManga(fire, "/fire", "MangaFire", customTitle = "Keep book")),
            backupAnime = listOf(BackupAnime(pahe, "/pahe", "AnimePahe", customTitle = "Keep show")),
            backupExtensionStores = listOf(books),
            backupAnimeExtensionStores = listOf(shows),
        )
        val options = RestoreOptions(installMissingExtensions = true)
        manga.extensionStores.isEmpty() shouldBe true
        anime.extensionStores.isEmpty() shouldBe true
        restore(codec.encode(archive, BackupScope.UNIFIED), options = options)
        val conflict = archive.copy(
            backupManga = listOf(BackupManga(fire, "/fire", "Other", customTitle = "Other")),
            backupAnime = listOf(BackupAnime(pahe, "/pahe", "Other", customTitle = "Other")),
            backupExtensionStores = listOf(books.copy(signingKey = "other"), store("Extra")),
            backupAnimeExtensionStores = listOf(shows.copy(signingKey = "other"), store("Extra")),
        )
        restore(codec.encode(conflict, BackupScope.UNIFIED), options = options)
        manga.extensionStores.map { it.signingKey } shouldBe listOf("Keiyoushi", "Extra")
        anime.extensionStores.map { it.signingKey } shouldBe listOf("Yuzono", "Extra")
        manga.row(fire, "/fire").customTitle shouldBe "Keep book"
        anime.row(pahe, "/pahe").customTitle shouldBe "Keep show"
        errors shouldBe emptyList()
    }
    // KMK <--

    // KMK -->
    @Test
    fun `installing after restore keeps local progress even when imported progress is higher`() = runTest {
        seed()
        val book = manga.row(7, "/entry")
        val show = anime.row(7, "/entry")
        val chapters = book.items.toMap()
        val episodes = show.items.toMap()
        val reading = book.history.toMap()
        val viewing = show.history.toMap()
        val trackers = book.tracks.toMap() to show.tracks.toMap()
        restore(codec.encode(incoming, BackupScope.UNIFIED), options = RestoreOptions(installMissingExtensions = true))
        book.items.filterKeys { it in chapters } shouldBe chapters
        show.items.filterKeys { it in episodes } shouldBe episodes
        book.history.filterKeys { it in reading } shouldBe reading
        show.history.filterKeys { it in viewing } shouldBe viewing
        book.historyAt("3") shouldBe LocalHistory(100, 50)
        show.historyAt("3") shouldBe LocalHistory(456, 123)
        book.tracks.filterKeys { it in trackers.first } shouldBe trackers.first
        show.tracks.filterKeys { it in trackers.second } shouldBe trackers.second
        book.items.containsKey("3") shouldBe true
        show.items.containsKey("3") shouldBe true
        book.customTitle shouldBe "My book"
        show.customTitle shouldBe "My show"
        errors shouldBe emptyList()
    }
    // KMK <--

    private suspend fun seed() {
        restore(codec.encode(local, BackupScope.UNIFIED))
        errors shouldBe emptyList()
    }

    @Test
    fun `Komikku restores Manga A forward and adds B without opening the anime library`() = runTest {
        seed()
        val transactions = anime.transactions
        val bytes = codec.encode(incoming, BackupScope.MANGA_ONLY)
        repeat(2) { restore(bytes, RestoreScope.MANGA_ONLY) }
        checkManga()
        anime.transactions shouldBe transactions
        anime.rows.size shouldBe 1
        anime.row(7, "/entry").items.getValue("2").progress shouldBe Progress(false, true, 74)
    }

    @Test
    fun `modern Anikku restores X and Y and routes 600 and 610 only to anime`() = runTest {
        restoreAnikku(legacy = false)
    }

    @Test
    fun `legacy Anikku restores X and Y and routes 600 and 610 only to anime`() = runTest {
        restoreAnikku(legacy = true)
    }

    private suspend fun restoreAnikku(legacy: Boolean) {
        seed()
        val transactions = manga.transactions
        val bytes = codec.encode(incoming, BackupScope.ANIME_ONLY, legacy)
        repeat(2) { restore(bytes, RestoreScope.ANIME_ONLY) }
        checkAnime()
        manga.transactions shouldBe transactions
        manga.rows.size shouldBe 1
        manga.row(7, "/entry").items.getValue("2").progress shouldBe Progress(false, true, 7)
    }

    @Test
    fun `Aniyomi dual archive in manga mode keeps anime entries categories sources and stores unreachable`() = runTest {
        restore(aniyomi(), RestoreScope.MANGA_ONLY, expectedTokens = listOf(mdToken))
        manga.row(7, "/c").data.title shouldBe "Manga C"
        manga.categories.single().name shouldBe "Comics"
        manga.extensionStores.single().storeUrl shouldBe "https://books.example/repo.json"
        manga.sourceNames[7] shouldBe "Books"
        anime.transactions shouldBe 0
        anime.rows.isEmpty() shouldBe true
        anime.categories.isEmpty() shouldBe true
        anime.extensionStores.isEmpty() shouldBe true
        errors shouldBe emptyList()
    }

    @Test
    fun `same Aniyomi dual archive in anime mode keeps manga entries categories sources and stores unreachable`() = runTest {
        restore(aniyomi(), RestoreScope.ANIME_ONLY, expectedTokens = listOf(simklToken))
        anime.row(7, "/z").data.title shouldBe "Anime Z"
        anime.categories.single().name shouldBe "TV"
        anime.extensionStores.single().storeUrl shouldBe "https://Anime.example/repo.json"
        anime.sourceNames[7] shouldBe "Video"
        manga.transactions shouldBe 0
        manga.rows.isEmpty() shouldBe true
        manga.categories.isEmpty() shouldBe true
        manga.extensionStores.isEmpty() shouldBe true
        errors shouldBe emptyList()
    }

    @Test
    fun `unified create and repeated restore preserve independent edits categories and furthest progress`() = runTest {
        seed()
        val bytes = codec.encode(incoming, BackupScope.UNIFIED)
        repeat(2) { restore(bytes) }
        checkManga()
        checkAnime()
        val normalized = codec.decode(bytes)
        normalized.backupPreferences shouldBe preferences
        normalized.backupSourcePreferences.single().prefs shouldBe preferences
    }

    @Test
    fun `only blank notes and unfavorited entries change when importing older metadata`() = runTest {
        val original = Backup(
            backupManga = listOf(BackupManga(1, "url", "Book", favorite = false, notes = " ")),
            backupAnime = listOf(BackupAnime(1, "url", "Show", favorite = false)),
        )
        restore(codec.encode(original, BackupScope.UNIFIED))
        val other = Backup(
            backupManga = listOf(
                BackupManga(1, "url", "Changed", notes = "Read slowly", dateAdded = 400),
                BackupManga(2, "url", "Other"),
            ),
            backupAnime = listOf(
                BackupAnime(1, "url", "Changed", notes = "Watch again", dateAdded = 403),
                BackupAnime(2, "url", "Other"),
            ),
        )
        restore(codec.encode(other, BackupScope.UNIFIED))
        manga.row(1, "url").entry.favorite shouldBe true
        manga.row(1, "url").entry.notes shouldBe "Read slowly"
        manga.row(1, "url").dateAdded shouldBe 400L
        anime.row(1, "url").entry.favorite shouldBe true
        anime.row(1, "url").entry.notes shouldBe "Watch again"
        anime.row(1, "url").dateAdded shouldBe 403L
        manga.rows.size shouldBe 2
        anime.rows.size shouldBe 2
        errors shouldBe emptyList()
    }

    @Test
    fun `different remote identities cannot replace an existing tracker or borrow its progress`() = runTest {
        seed()
        val conflicting = Backup(
            backupManga = listOf(
                BackupManga(
                    7,
                    "/entry",
                    tracking = listOf(
                        BackupTracking(3, 1, mediaId = 777, lastChapterRead = 200f),
                        BackupTracking(3, 1, mediaId = 44, lastChapterRead = 1f),
                    ),
                ),
            ),
            backupAnime = listOf(
                BackupAnime(
                    7,
                    "/entry",
                    tracking = listOf(
                        BackupAnimeTracking(3, 3, mediaId = 888, lastEpisodeSeen = 200f),
                        BackupAnimeTracking(3, 3, mediaId = 44, lastEpisodeSeen = 1f),
                    ),
                ),
            ),
        )
        restore(codec.encode(conflicting, BackupScope.UNIFIED))
        val book = manga.row(7, "/entry").tracks.values.single()
        book.remoteId shouldBe 44L
        book.progress shouldBe 7.0
        val show = anime.row(7, "/entry").tracks.values.single()
        show.remoteId shouldBe 44L
        show.progress shouldBe 8.0
        errors.size shouldBe 2
        errors.all { it.contains("Kept the local link") } shouldBe true
    }

    @Test
    fun `only selected sections restore their source names and Lua buttons`() = runTest {
        val names = listOf(BackupSource("Library", 7), BackupSource("Search", 8), BackupSource("Feed", 9))
        val button = BackupCustomButtons("Skip", true, 0, "click()", "hold()", "start()")
        val archive = Backup(
            backupManga = listOf(BackupManga(7, "/book")),
            backupAnime = listOf(BackupAnime(7, "/show")),
            backupSources = names,
            backupAnimeSources = names,
            backupSavedSearches = listOf(mangaSearch.copy(source = 8)),
            backupAnimeSavedSearches = listOf(animeSearch.copy(source = 8)),
            backupFeeds = listOf(BackupFeed(9)),
            backupAnimeFeeds = listOf(BackupFeed(9)),
            backupCustomButton = listOf(button),
        )
        val bytes = codec.encode(archive, BackupScope.UNIFIED)
        restore(bytes, RestoreScope.MANGA_ONLY, RestoreOptions(libraryEntries = false))
        manga.sourceNames.keys shouldBe setOf(8L, 9L)
        manga.rows.isEmpty() shouldBe true
        restore(bytes, RestoreScope.ANIME_ONLY, RestoreOptions(savedSearchesFeeds = false, customButtons = false))
        anime.sourceNames.keys shouldBe setOf(7L)
        anime.playerButtons.isEmpty() shouldBe true
        anime.savedSearches.isEmpty() shouldBe true
        anime.feedRows.isEmpty() shouldBe true
        restore(bytes, options = RestoreOptions(libraryEntries = false, savedSearchesFeeds = false))
        anime.playerButtons.single() shouldBe button
        anime.sourceNames.keys shouldBe setOf(7L)
        manga.sourceNames.keys shouldBe setOf(8L, 9L)
    }

    @Test
    fun `deselected sections and existing stores stay unchanged`() = runTest {
        seed()
        val old = store("Manga").copy(name = "My name", signingKey = "keep")
        manga.extensionStores.add(old)
        val options = RestoreOptions(
            libraryEntries = false,
            categories = false,
            savedSearchesFeeds = false,
            customButtons = false,
        )
        restore(codec.encode(incoming, BackupScope.UNIFIED), options = options)
        manga.extensionStores shouldBe listOf(old)
        anime.extensionStores.single().name shouldBe "Anime"
        anime.playerButtons.size shouldBe 1
        manga.rows.size shouldBe 1
        anime.rows.size shouldBe 1
        manga.categories.size shouldBe 1
        anime.categories.size shouldBe 1
        manga.savedSearches.isEmpty() shouldBe true
        anime.savedSearches.isEmpty() shouldBe true
        errors shouldBe emptyList()
    }

    @Test
    fun `WorkManager option arrays preserve scope-specific choices and accept existing queued jobs`() {
        BackupScope.entries.forEach { scope ->
            val options = BackupOptions(animeExtensions = true).forScope(scope)
            BackupOptions.fromBooleanArray(options.asBooleanArray()) shouldBe options
            options.appSettings shouldBe (scope == BackupScope.UNIFIED)
            options.customButtons shouldBe (scope != BackupScope.MANGA_ONLY)
        }
        val restore = RestoreOptions(customButtons = false, appSettings = false)
        RestoreOptions.fromBooleanArray(restore.asBooleanArray()) shouldBe restore
        RestoreOptions.fromBooleanArray(BooleanArray(6) { true }) shouldBe RestoreOptions()
        BackupOptions.fromBooleanArray(BackupOptions().asBooleanArray().copyOf(12)) shouldBe BackupOptions()
    }

    private fun checkManga() {
        errors shouldBe emptyList()
        val row = manga.row(7, "/entry")
        row.entry.notes shouldBe "My reading notes"
        row.customTitle shouldBe "My book"
        row.data.title shouldBe "Manga A"
        row.data.thumbnailUrl shouldBe "book.jpg"
        row.data.customThumbnailUrl shouldBe "local-book.jpg"
        row.data.viewer_flags shouldBe 47
        row.data.chapterFlags shouldBe 29
        row.dateAdded shouldBe 11L
        row.entry.favorite shouldBe true
        row.items.getValue("1").progress shouldBe Progress(true, true, 41)
        row.items.getValue("2").progress shouldBe Progress(true, true, 51)
        row.items.getValue("3").progress shouldBe Progress(false, true, 19)
        row.originals.getValue("1").name shouldBe "First"
        row.historyAt("1") shouldBe LocalHistory(500, 43)
        row.historyAt("2") shouldBe LocalHistory(5000, 300)
        row.historyAt("3") shouldBe LocalHistory(100, 50)
        row.tracks.size shouldBe 2
        val track = row.tracks.values.single { it.trackerId == 3L }
        track.progress shouldBe 11.0
        track.status shouldBe 2L
        track.score shouldBe 8.0
        track.libraryId shouldBe 123L
        row.excluded shouldBe setOf("Local group", "New group")
        manga.categories.map { it.name } shouldBe listOf("Keep books", "New books")
        manga.categories.first().flags shouldBe 71L
        manga.categories.first().hidden shouldBe true
        row.categories shouldBe manga.categories.map { it.id }.toSet()
        val child = manga.row(7, "/book")
        child.data.title shouldBe "Manga B"
        child.customTitle shouldBe "New book"
        child.categories shouldBe setOf(manga.categories.last().id)
        row.references[EntryKey(7, "/book")] shouldBe child.entry.id
        manga.savedSearches.keys shouldBe setOf(mangaSearch)
        manga.feedRows shouldBe listOf(mangaFeed, BackupFeed(7))
        manga.extensionStores.single().name shouldBe "Manga"
        manga.sourceNames[7] shouldBe "Local comic source"
    }

    private fun checkAnime() {
        errors shouldBe emptyList()
        val row = anime.row(7, "/entry")
        row.entry.notes shouldBe "My watching notes"
        row.customTitle shouldBe "My show"
        row.data.title shouldBe "Anime X"
        row.data.thumbnailUrl shouldBe "show.jpg"
        row.data.customThumbnailUrl shouldBe "local-show.jpg"
        row.data.viewer_flags shouldBe 56
        row.data.episodeFlags shouldBe 36
        row.dateAdded shouldBe 14L
        row.entry.favorite shouldBe true
        row.items.getValue("1").progress shouldBe Progress(true, true, 1080, true)
        row.items.getValue("2").progress shouldBe Progress(true, true, 1450, true)
        row.items.getValue("3").progress shouldBe Progress(false, true, 120, true)
        row.originals.getValue("3").summary shouldBe "Episode summary"
        row.originals.getValue("3").previewUrl shouldBe "preview.jpg"
        row.originals.getValue("3").totalSeconds shouldBe 1200L
        row.historyAt("1") shouldBe LocalHistory(600, 87)
        row.historyAt("2") shouldBe LocalHistory(9000, 430)
        row.historyAt("3") shouldBe LocalHistory(456, 123)
        row.tracks.size shouldBe 2
        val track = row.tracks.values.single { it.trackerId == 3L }
        track.progress shouldBe 13.0
        track.status shouldBe 4L
        track.score shouldBe 9.0
        track.libraryId shouldBe 567L
        row.excluded shouldBe setOf("Local fansubs", "New fansubs")
        anime.categories.map { it.name } shouldBe listOf("Keep shows", "New shows")
        anime.categories.first().flags shouldBe 72L
        row.categories shouldBe anime.categories.map { it.id }.toSet()
        val child = anime.row(7, "/show")
        child.entry.parentId shouldBe row.entry.id
        child.data.seasonNumber shouldBe 2.0
        child.data.seasonFlags shouldBe 17L
        child.data.seasonSourceOrder shouldBe 6L
        child.data.title shouldBe "Anime Y"
        child.customTitle shouldBe "New series"
        child.categories shouldBe setOf(anime.categories.last().id)
        row.references[EntryKey(7, "/show")] shouldBe child.entry.id
        anime.savedSearches.keys shouldBe setOf(animeSearch)
        anime.feedRows shouldBe listOf(animeFeed, BackupFeed(7))
        anime.extensionStores.single().name shouldBe "Anime"
        anime.playerButtons.map { it.name } shouldBe listOf("Skip", "Next")
        anime.playerButtons.first().content shouldBe "keep this"
        anime.playerButtons.last().isFavorite shouldBe false
        anime.sourceNames[7] shouldBe "Local TV source"
    }

    private val mdToken = BackupPreference("__PRIVATE_track_token_60", StringPreferenceValue("manga"))
    private val simklToken = BackupPreference("__PRIVATE_pref_mangasync_password_101", StringPreferenceValue("anime"))

    private fun aniyomi() = ProtoBuf.encodeToByteArray(
        Aniyomi(
            listOf(BackupManga(7, "/c", "Manga C", categories = listOf(1))),
            listOf(BackupCategory("Comics", 1)),
            listOf(BackupSource("Books", 7)),
            listOf(Repo("https://books.example", "Books", "B", "https://books.example", "fingerprint")),
            false,
            listOf(BackupAnime(7, "/z", "Anime Z", categories = listOf(1))),
            listOf(BackupCategory("TV", 1)),
            listOf(BackupSource("Video", 7)),
            listOf(store("Anime")),
            preferences + mdToken + simklToken,
        ),
    )

    @Serializable
    private class Aniyomi(
        @ProtoNumber(1) val books: List<BackupManga>,
        @ProtoNumber(2) val categories: List<BackupCategory>,
        @ProtoNumber(101) val sources: List<BackupSource>,
        @ProtoNumber(106) val repos: List<Repo>,
        @ProtoNumber(500) val isLegacy: Boolean,
        @ProtoNumber(501) val anime: List<BackupAnime>,
        @ProtoNumber(502) val animeCategories: List<BackupCategory>,
        @ProtoNumber(503) val animeSources: List<BackupSource>,
        @ProtoNumber(505) val stores: List<BackupExtensionStore>,
        @ProtoNumber(104) val settings: List<BackupPreference>,
    )

    @Serializable
    private class Repo(
        @ProtoNumber(1) val baseUrl: String,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val shortName: String?,
        @ProtoNumber(4) val website: String,
        @ProtoNumber(5) val signingKeyFingerprint: String,
    )
}
