package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.index.AndroidDirectoryLister
import eu.kanade.tachiyomi.data.download.index.DirectoryEntry
import eu.kanade.tachiyomi.data.download.index.DirectoryListing
import eu.kanade.tachiyomi.data.download.index.DownloadIndexState
import eu.kanade.tachiyomi.data.download.index.OpenLookupResult
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.lang.Hash.md5
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.core.archive.archiveReader
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * This class is used to provide the directories where the downloads should be saved.
 * It uses the following path scheme: /<root downloads dir>/<source name>/<manga>/<chapter>
 *
 * @param context the application context.
 */
class DownloadProvider(
    private val context: Context,
    private val storageManager: StorageManager = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    // SY -->
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    // SY <--
) {

    private val downloadsDir: UniFile?
        get() = storageManager.getDownloadsDirectory()

    /**
     * Returns the download directory for a manga. For internal use only.
     *
     * @param mangaTitle the title of the manga to query.
     * @param source the source of the manga.
     */
    internal fun getMangaDir(mangaTitle: String, source: Source): Result<UniFile> {
        val downloadsDir = downloadsDir
        if (downloadsDir == null) {
            logcat(LogPriority.ERROR) { "Failed to create download directory" }
            return Result.failure(
                IOException(context.stringResource(MR.strings.storage_failed_to_create_download_directory)),
            )
        }

        val sourceDirName = getSourceDirName(source)
        val sourceDir = downloadsDir.createDirectory(sourceDirName)
        if (sourceDir == null) {
            val displayablePath = downloadsDir.displayablePath + "/$sourceDirName"
            logcat(LogPriority.ERROR) { "Failed to create source download directory: $displayablePath" }
            return Result.failure(
                IOException(context.stringResource(MR.strings.storage_failed_to_create_directory, displayablePath)),
            )
        }

        val mangaDirName = getMangaDirName(mangaTitle)
        val mangaDir = sourceDir.createDirectory(mangaDirName)
        if (mangaDir == null) {
            val displayablePath = sourceDir.displayablePath + "/$mangaDirName"
            logcat(LogPriority.ERROR) { "Failed to create manga download directory: $displayablePath" }
            return Result.failure(
                IOException(context.stringResource(MR.strings.storage_failed_to_create_directory, displayablePath)),
            )
        }

        return Result.success(mangaDir)
    }

    /**
     * Returns the download directory for a source if it exists.
     *
     * @param source the source to query.
     */
    fun findSourceDir(source: Source): UniFile? {
        // KMK -->
        return if (source.isLocal()) {
            storageManager.getLocalSourceDirectory()
        } else {
            // KMK <--
            downloadsDir?.findFile(getSourceDirName(source))
        }
    }

    /**
     * Returns the download directory for a manga if it exists.
     *
     * @param mangaTitle the title of the manga to query.
     * @param source the source of the manga.
     */
    fun findMangaDir(mangaTitle: String, source: Source): UniFile? {
        val sourceDir = findSourceDir(source)
        return sourceDir?.findFile(getMangaDirName(mangaTitle))
    }

    /**
     * Returns the download directory for a chapter if it exists.
     *
     * @param chapterName the name of the chapter to query.
     * @param chapterScanlator scanlator of the chapter to query
     * @param mangaTitle the title of the manga to query.
     * @param source the source of the chapter.
     */
    fun findChapterDir(
        chapterName: String,
        chapterScanlator: String?,
        chapterUrl: String,
        mangaTitle: String,
        source: Source,
    ): UniFile? {
        val mangaDir = findMangaDir(mangaTitle, source)
        return getValidChapterDirNames(chapterName, chapterScanlator, chapterUrl).asSequence()
            .mapNotNull { mangaDir?.findFile(it) }
            .firstOrNull()
    }

    /**
     * Returns a list of downloaded directories for the chapters that exist.
     *
     * @param chapters the chapters to query.
     * @param manga the manga of the chapter.
     * @param source the source of the chapter.
     */
    fun findChapterDirs(chapters: List<Chapter>, manga: Manga, source: Source): Pair<UniFile?, List<UniFile>> {
        val mangaDir = findMangaDir(/* SY --> */ manga.ogTitle /* SY <-- */, source) ?: return null to emptyList()
        return mangaDir to chapters.mapNotNull { chapter ->
            // KMK -->
            if (source.isLocal()) {
                val splitUrl = chapter.url.split('/', limit = 2)
                if (splitUrl.size < 2) {
                    null
                } else {
                    val (mangaDirName, chapterDirName) = splitUrl
                    mangaDir.findFile(chapterDirName)
                        ?: storageManager.getLocalSourceDirectory()?.findFile(mangaDirName)?.findFile(chapterDirName)
                }
            } else {
                // KMK <--
                getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url).asSequence()
                    .mapNotNull { mangaDir.findFile(it) }
                    .firstOrNull()
            }
        }
    }

    private val lister by lazy { AndroidDirectoryLister(context.contentResolver) }

    // UniFile.listFiles can swallow a failed SAF query and report an empty directory.
    internal suspend fun listing(parent: UniFile): DirectoryListing? {
        return try {
            if (!parent.isDirectory || !parent.canRead()) return null
            val uri = parent.uri
            if (uri.scheme == "file") {
                val files = File(uri.path ?: return null).listFiles() ?: return null
                return DirectoryListing(
                    files.map {
                        if (Files.isSymbolicLink(it.toPath())) return null
                        DirectoryEntry(it.name, it.path, it.isDirectory)
                    },
                )
            }
            val result = lister.list(uri.toString(), null) ?: return null
            val names = hashSetOf<String>()
            result.takeIf { it.complete && it.entries.all { entry -> names.add(entry.name) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    internal fun child(parent: UniFile, entry: DirectoryEntry): UniFile? {
        val uri = parent.uri
        if (uri.scheme == "file") return UniFile.fromFile(File(entry.documentId))
        return UniFile.fromUri(context, DocumentsContract.buildDocumentUriUsingTree(uri, entry.documentId))
    }

    /** One scoped lookup. Only a successful title listing can prove an indexed leaf missing. */
    internal suspend fun lookup(
        before: DownloadIndexState,
        source: String,
        title: String,
        names: List<String>,
    ): OpenLookupResult<UniFile> {
        val unavailable = OpenLookupResult.Unavailable("Cannot access download")
        return try {
            val uri = Uri.parse(before.rootUri)
            val parent = if (uri.scheme == "file") {
                val root = File(uri.path ?: return unavailable).canonicalFile
                val folder = root.resolve("downloads").resolve(source).resolve(title)
                if (folder.canonicalFile != folder) return unavailable
                UniFile.fromFile(folder) ?: return unavailable
            } else {
                // Only the requested branch. Each projection supplies the next opaque provider ID.
                var id: String? = null
                for (name in listOf("downloads", source, title)) {
                    val children = lister.list(before.rootUri, id)?.takeIf { it.complete } ?: return unavailable
                    id = children.entries.singleOrNull { it.isDirectory && it.name == name }?.documentId ?: return unavailable
                }
                UniFile.fromUri(context, DocumentsContract.buildDocumentUriUsingTree(uri, requireNotNull(id))) ?: return unavailable
            }
            when (val result = lookupChapter(before, source, title, names, listing(parent))) {
                is OpenLookupResult.Found -> OpenLookupResult.Found(child(parent, result.handle) ?: return unavailable)
                is OpenLookupResult.ConfirmedMissing -> result
                is OpenLookupResult.Unavailable -> result
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable
        }
    }

    internal suspend fun deleteIfEmpty(parent: UniFile): Boolean =
        deleteEmptyParent(listing(parent)) {
            // RawFile.delete is recursive. File.delete also protects against a child arriving after the listing.
            if (parent.uri.scheme == "file") File(requireNotNull(parent.uri.path)).delete() else parent.delete()
        }

    internal fun chapterAliases(chapters: List<Chapter>) = chapters.flatMapTo(hashSetOf()) {
        getValidChapterDirNames(it.name, it.scanlator, it.url)
    }

    internal fun findUnmatchedChapterDirs(
        parent: UniFile,
        entries: List<DirectoryEntry>,
        aliases: Set<String>,
    ): List<DirectoryEntry> {
        val known = aliases.mapTo(hashSetOf()) { it.lowercase() }
        return entries.filter { entry ->
            val name = entry.name
            // An unrecognized file or arbitrary subfolder isn't proof of an orphaned download.
            name.lowercase() !in known && when {
                name.endsWith(Downloader.TMP_DIR_SUFFIX) -> name.removeSuffix(Downloader.TMP_DIR_SUFFIX) in aliases
                !HASHED_DOWNLOAD.matches(name) -> false
                entry.isDirectory -> child(parent, entry)?.findFile(COMIC_INFO_FILE) != null
                else -> name.endsWith(".cbz", true) && hasComicInfo(parent, entry)
            }
        }
    }

    private fun hasComicInfo(parent: UniFile, entry: DirectoryEntry): Boolean = try {
        child(parent, entry)?.archiveReader(context)?.use { archive ->
            archive.useEntries { files -> files.any { it.name == COMIC_INFO_FILE } }
        } == true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    /**
     * Returns the download directory name for a source.
     *
     * @param source the source to query.
     */
    fun getSourceDirName(source: Source): String {
        return DiskUtil.buildValidFilename(
            source.toString(),
            disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames.get(),
        )
    }

    /**
     * Returns the download directory name for a manga.
     *
     * @param mangaTitle the title of the manga to query.
     */
    fun getMangaDirName(mangaTitle: String): String {
        return DiskUtil.buildValidFilename(
            mangaTitle,
            disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames.get(),
        )
    }

    /**
     * Returns the chapter directory name for a chapter.
     *
     * @param chapterName the name of the chapter to query.
     * @param chapterScanlator scanlator of the chapter to query.
     * @param chapterUrl url of the chapter to query.
     */
    fun getChapterDirName(
        chapterName: String,
        chapterScanlator: String?,
        chapterUrl: String,
        disallowNonAsciiFilenames: Boolean = libraryPreferences.disallowNonAsciiFilenames.get(),
        // SY -->
        includeChapterUrlHash: Boolean = downloadPreferences.includeChapterUrlHash.get(),
        // SY <--
    ): String {
        var dirName = sanitizeChapterName(chapterName)
        if (!chapterScanlator.isNullOrBlank()) {
            dirName = chapterScanlator + "_" + dirName
        }
        // Subtract 7 bytes for hash and underscore, 4 bytes for .cbz
        dirName = DiskUtil.buildValidFilename(dirName, DiskUtil.MAX_FILE_NAME_BYTES - 11, disallowNonAsciiFilenames)
        /* SY --> */ if (includeChapterUrlHash) /* SY <-- */ dirName += "_" + md5(chapterUrl).take(6)
        return dirName
    }

    /**
     * Return the new name for the chapter (in case it's empty or blank)
     *
     * @param chapterName the name of the chapter
     */
    private fun sanitizeChapterName(chapterName: String): String {
        return chapterName.ifBlank {
            "Chapter"
        }
    }

    fun isChapterDirNameChanged(oldChapter: Chapter, newChapter: Chapter): Boolean {
        return getChapterDirName(oldChapter.name, oldChapter.scanlator, oldChapter.url) !=
            getChapterDirName(newChapter.name, newChapter.scanlator, newChapter.url)
    }

    /**
     * Returns valid downloaded chapter directory names.
     *
     * @param chapterName the name of the chapter.
     * @param chapterScanlator the scanlator group for the chapter, if any.
     * @param chapterUrl the unique URL of the chapter.
     */
    fun getValidChapterDirNames(chapterName: String, chapterScanlator: String?, chapterUrl: String): List<String> {
        // Build each sanitized stem and the URL hash once, including both historical preference variants.
        val ascii = libraryPreferences.disallowNonAsciiFilenames.get()
        val hash = downloadPreferences.includeChapterUrlHash.get()
        val current = getChapterDirName(chapterName, chapterScanlator, chapterUrl, ascii, false)
        val alternate = getChapterDirName(chapterName, chapterScanlator, chapterUrl, !ascii, false)
        val suffix = "_" + md5(chapterUrl).take(6)
        val sanitized = sanitizeChapterName(chapterName)
        val legacy = DiskUtil.buildValidFilename(if (chapterScanlator.isNullOrBlank()) sanitized else "${chapterScanlator}_$sanitized")
        val stems = linkedSetOf(if (hash) current + suffix else current, legacy)
        stems += if (hash) alternate else alternate + suffix
        stems += if (hash) current else current + suffix
        stems += if (hash) alternate + suffix else alternate
        return stems.flatMap { listOf(it, "$it.cbz") }
    }
}

private val HASHED_DOWNLOAD = Regex(".*_[a-fA-F0-9]{6}([.]cbz)?")

internal inline fun deleteEmptyParent(listing: DirectoryListing?, delete: () -> Boolean): Boolean =
    listing != null && listing.complete && listing.entries.isEmpty() && delete()

internal fun lookupChapter(
    before: DownloadIndexState,
    source: String,
    title: String,
    names: List<String>,
    listing: DirectoryListing?,
): OpenLookupResult<DirectoryEntry> {
    val unavailable = OpenLookupResult.Unavailable("Download unavailable")
    if (listing?.complete != true) return unavailable
    val entries = listing.entries.associateBy { it.name }
    if (entries.size != listing.entries.size) return unavailable
    val exact = names.firstNotNullOfOrNull(entries::get)
    val match = exact ?: run {
        val folded = names.mapTo(hashSetOf()) { it.lowercase() }
        val alternatives = listing.entries.filter { it.name.lowercase() in folded }
        if (alternatives.size > 1) return unavailable
        alternatives.singleOrNull()
    }
    if (match != null) {
        if (!match.isDirectory && !match.name.endsWith(".cbz", true)) return unavailable
        return OpenLookupResult.Found(match)
    }
    val leaf = before.index.findLeaf(source, title, names) ?: return unavailable
    return OpenLookupResult.ConfirmedMissing(before.rootGeneration, before.revision, source, title, leaf)
}
