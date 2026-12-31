package eu.kanade.tachiyomi.data.download.index

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DirectoryEntry(
    val name: String,
    val documentId: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = -1,
)

data class DirectoryListing(val entries: List<DirectoryEntry>, val complete: Boolean = true)

fun interface DirectoryLister {
    /** A null parent means the configured base. Other IDs come exclusively from this walk. */
    suspend fun list(rootUri: String, parentId: String?): DirectoryListing?

    /** Null is reserved for a verified nonempty stream of unknown length. */
    suspend fun videoSize(rootUri: String, file: DirectoryEntry): Long? = file.sizeBytes
}

class AndroidDirectoryLister(private val resolver: ContentResolver) : DirectoryLister {
    override suspend fun list(rootUri: String, parentId: String?): DirectoryListing? {
        if (rootUri.startsWith("file:")) {
            val base = File(URI(rootUri))
            val parent = if (parentId == null) base else File(base, parentId)
            val files = parent.listFiles() ?: return null
            return DirectoryListing(
                files.mapNotNull { file ->
                    currentCoroutineContext().ensureActive()
                    if (Files.isSymbolicLink(file.toPath())) return@mapNotNull null
                    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                    if (!attrs.isRegularFile && !attrs.isDirectory) return@mapNotNull null
                    DirectoryEntry(file.name, file.relativeTo(base).path, attrs.isDirectory, if (attrs.isRegularFile) attrs.size() else -1)
                },
            )
        }
        require(rootUri.startsWith("content:"))
        val tree = Uri.parse(rootUri)
        val id = parentId ?: if (tree.pathSegments.getOrNull(2) == "document") {
            DocumentsContract.getDocumentId(tree)
        } else {
            DocumentsContract.getTreeDocumentId(tree)
        }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        return cancellable { signal ->
            resolver.query(children, PROJECTION, null, null, null, signal)?.use { cursor ->
                fun checkComplete() {
                    val extras = cursor.extras
                    check(!extras.getBoolean(DocumentsContract.EXTRA_LOADING) && extras.getString(DocumentsContract.EXTRA_ERROR) == null)
                }
                checkComplete()
                val idColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                val mimeColumn = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                val sizeColumn = cursor.getColumnIndex(Document.COLUMN_SIZE)
                val entries = mutableListOf<DirectoryEntry>()
                val count = cursor.count
                while (cursor.moveToNext()) {
                    signal.throwIfCanceled()
                    val childId = requireNotNull(cursor.getString(idColumn))
                    val name = requireNotNull(cursor.getString(nameColumn))
                    val mime = if (mimeColumn < 0 || cursor.isNull(mimeColumn)) {
                        resolver.getType(DocumentsContract.buildDocumentUriUsingTree(tree, childId))
                    } else {
                        cursor.getString(mimeColumn)
                    }
                    check(!mime.isNullOrBlank())
                    val size = if (sizeColumn < 0 || cursor.isNull(sizeColumn)) -1L else cursor.getLong(sizeColumn)
                    entries += DirectoryEntry(name, childId, mime == Document.MIME_TYPE_DIR, size)
                }
                checkComplete()
                DirectoryListing(entries, entries.size == count && count == cursor.count)
            }
        }
    }

    override suspend fun videoSize(rootUri: String, file: DirectoryEntry): Long? {
        if (file.sizeBytes >= 0 || !rootUri.startsWith("content:")) return file.sizeBytes
        val uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(rootUri), file.documentId)
        return cancellable { signal ->
            val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal) ?: throw IOException("Missing video metadata")
            descriptor.use {
                val size = descriptor.length
                if (size >= 0) size else descriptor.createInputStream().use { if (it.read() < 0) 0L else null }
            }
        }
    }

    private suspend fun <T> cancellable(block: (CancellationSignal) -> T): T = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            continuation.resume(block(signal))
        } catch (failure: Exception) {
            continuation.resumeWithException(failure)
        }
    }

    internal companion object {
        val PROJECTION = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
    }
}

fun interface LeafValidator {
    suspend fun validate(
        entry: DirectoryEntry,
        children: suspend () -> List<DirectoryEntry>,
        videoSize: suspend (DirectoryEntry) -> Long?,
    ): IndexedLeaf?

    companion object {
        val MANGA = LeafValidator { entry, _, _ ->
            when {
                entry.isDirectory -> IndexedLeaf(entry.name, LeafKind.DIRECTORY, documentId = entry.documentId)
                entry.name.endsWith(".cbz", true) -> IndexedLeaf(entry.name, LeafKind.ARCHIVE, entry.sizeBytes, entry.documentId)
                else -> null
            }
        }

        private val videoExtensions = setOf("mp4", "webm", "mkv", "avi", "mov", "flv", "m4v", "wmv", "ts")

        val ANIME = LeafValidator { entry, children, videoSize ->
            if (!entry.isDirectory) return@LeafValidator null
            for (file in children()) {
                if (file.isDirectory || file.name.isTemporary() || file.name.substringAfterLast('.', "").lowercase() !in videoExtensions) continue
                val size = videoSize(file)
                check(size == null || size >= 0) { "Unknown video size" }
                if (size != 0L) return@LeafValidator IndexedLeaf(entry.name, LeafKind.VIDEO, size ?: -1L, entry.documentId)
            }
            null
        }
    }
}

sealed interface ScanOutcome {
    data class Success(val index: DownloadIndex) : ScanOutcome
    data class Failed(val cause: Exception) : ScanOutcome
}

/** Called from the coordinator's IO dispatcher. One shared scanner bounds both walks. */
class DownloadIndexScanner(
    private val lister: DirectoryLister,
    private val manga: LeafValidator = LeafValidator.MANGA,
    private val anime: LeafValidator = LeafValidator.ANIME,
    private val permits: Semaphore = Semaphore(2),
) {
    suspend fun scan(rootUri: String, media: DownloadMedia): ScanOutcome = try {
        val folder = if (media == DownloadMedia.MANGA) "downloads" else "anime-downloads"
        val validator = if (media == DownloadMedia.MANGA) manga else anime
        val matches = children(rootUri, null).filter { it.name == folder }
        val root = when (matches.size) {
            0 -> return ScanOutcome.Success(DownloadIndex())
            1 -> matches.single().also { check(it.isDirectory) { "$folder is not a directory" } }
            else -> error("Ambiguous $folder entries")
        }
        val sources = persistentMapOf<String, IndexedSourceDir>().builder()
        for (source in children(rootUri, root.documentId)) {
            if (!source.isDirectory) continue
            val titles = persistentMapOf<String, IndexedTitleDir>().builder()
            for (title in children(rootUri, source.documentId)) {
                if (!title.isDirectory) continue
                val leaves = persistentMapOf<String, IndexedLeaf>().builder()
                for (entry in children(rootUri, title.documentId)) {
                    currentCoroutineContext().ensureActive()
                    if (entry.name.isTemporary()) continue
                    val leaf = validator.validate(entry, { children(rootUri, entry.documentId) }) {
                        if (it.sizeBytes >= 0) it.sizeBytes else permits.withPermit { lister.videoSize(rootUri, it) }
                    } ?: continue
                    leaves[leaf.name] = leaf
                }
                titles[title.name] = IndexedTitleDir(title.name, title.documentId, leaves.build())
            }
            sources[source.name] = IndexedSourceDir(source.name, source.documentId, titles.build())
        }
        currentCoroutineContext().ensureActive()
        ScanOutcome.Success(DownloadIndex(sources.build()))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        ScanOutcome.Failed(failure)
    }

    private suspend fun children(rootUri: String, id: String?): List<DirectoryEntry> {
        currentCoroutineContext().ensureActive()
        val listing = permits.withPermit { lister.list(rootUri, id) }
        if (listing == null || !listing.complete) throw IOException("Incomplete directory listing")
        val seen = hashSetOf<String>()
        for (entry in listing.entries) {
            check(entry.documentId.isNotEmpty() && seen.add(entry.name.checkedName())) { "Ambiguous directory listing" }
        }
        return listing.entries
    }
}
