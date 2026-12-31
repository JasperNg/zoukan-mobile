package eu.kanade.tachiyomi.data.download.index

import android.content.Context
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32

/** Blocking IO. The coordinator serializes access per medium, including snapshot replacement and journal retirement. */
class DownloadIndexStore(private val noBackupFilesDir: File) {
    constructor(context: Context) : this(context.noBackupFilesDir)

    // Switching back to a previously selected tree must neither erase its marker nor replay another tree's journal.
    internal fun directory(rootUri: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(rootUri.toByteArray()).toHexString()
        return File(noBackupFilesDir, "download_index_v1/$key")
    }

    private fun snapshot(rootUri: String, media: DownloadMedia) = File(directory(rootUri), "snapshot_${media.name.lowercase()}.pb")

    internal fun journal(rootUri: String, media: DownloadMedia) = File(directory(rootUri), "journal_${media.name.lowercase()}.pb")

    private fun marker(rootUri: String, media: DownloadMedia) = File(directory(rootUri), "initialized_${media.name.lowercase()}")

    /** Mark before the first walk so a denied or interrupted initialization cannot loop on startup. */
    fun markInitialized(rootUri: String, media: DownloadMedia) {
        val file = marker(rootUri, media)
        if (!file.exists()) file.replaceAtomically(byteArrayOf(1))
    }

    /** Only a genuinely new key returns null. Invalid initialized state requires explicit repair. */
    fun load(rootUri: String, media: DownloadMedia): DownloadIndex? {
        val file = snapshot(rootUri, media)
        if (!file.exists()) {
            check(!marker(rootUri, media).exists() && !journal(rootUri, media).exists()) { "Missing download index" }
            return null
        }
        val envelope = ProtoBuf.decodeFromByteArray<CheckedSnapshot>(file.readBytes())
        check(envelope.payload.crc() == envelope.crc32) { "Download index checksum mismatch" }
        val stored = ProtoBuf.decodeFromByteArray<Snapshot>(envelope.payload)
        check(stored.formatVersion == VERSION && stored.rootUri == rootUri && stored.media == media)
        check(stored.baseSequence >= 0)
        var index = stored.toIndex()
        val journal = journal(rootUri, media)
        if (journal.exists()) {
            RandomAccessFile(journal, "rw").use { input ->
                while (input.filePointer < input.length()) {
                    val start = input.filePointer
                    val remaining = input.length() - start
                    if (remaining < FRAME_HEADER_BYTES) {
                        input.setLength(start)
                        break
                    }
                    val length = input.readInt()
                    val checksum = input.readInt()
                    check(length in 1..MAX_FRAME_BYTES) { "Invalid journal length" }
                    if (remaining - FRAME_HEADER_BYTES < length) {
                        // Discard the torn tail before any future append.
                        input.setLength(start)
                        break
                    }
                    val bytes = ByteArray(length)
                    input.readFully(bytes)
                    check(bytes.crc() == checksum) { "Download journal checksum mismatch" }
                    val record = ProtoBuf.decodeFromByteArray<Record>(bytes)
                    check(record.rootUri == rootUri && record.media == media && record.delta.seq > 0)
                    index = index.apply(record.delta)
                }
            }
        }
        return index
    }

    fun append(rootUri: String, media: DownloadMedia, delta: IndexDelta) {
        require(delta.seq > 0)
        val bytes = ProtoBuf.encodeToByteArray(Record(rootUri, media, delta))
        require(bytes.size <= MAX_FRAME_BYTES)
        RandomAccessFile(journal(rootUri, media), "rw").use { output ->
            val start = output.length()
            output.seek(start)
            try {
                output.writeInt(bytes.size)
                output.writeInt(bytes.crc())
                output.write(bytes)
                output.fd.sync()
            } catch (failure: Exception) {
                output.setLength(start)
                throw failure
            }
        }
    }

    fun save(rootUri: String, media: DownloadMedia, index: DownloadIndex) {
        markInitialized(rootUri, media)
        val payload = ProtoBuf.encodeToByteArray(
            Snapshot(
                VERSION,
                rootUri,
                media,
                index.sequence,
                index.sources.values.map { source ->
                    Source(
                        source.dirName,
                        source.documentId,
                        source.titles.values.map {
                            Title(it.dirName, it.documentId, it.leaves.values.toList())
                        },
                    )
                },
                index.sourceAliases,
                index.ownerAliases,
            ),
        )
        snapshot(rootUri, media).replaceAtomically(ProtoBuf.encodeToByteArray(CheckedSnapshot(payload, payload.crc())))
        // A crash here leaves only already applied records. Sequence checks make their replay harmless.
        Files.deleteIfExists(journal(rootUri, media).toPath())
    }

    private fun File.replaceAtomically(bytes: ByteArray) {
        val directory = requireNotNull(parentFile)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val temp = File(directory, "$name.new")
        FileOutputStream(temp).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun ByteArray.crc() = CRC32().apply { update(this@crc) }.value.toInt()

    @Serializable
    private data class Record(val rootUri: String, val media: DownloadMedia, val delta: IndexDelta)

    @Serializable
    private data class CheckedSnapshot(val payload: ByteArray, val crc32: Int)

    @Serializable
    private data class Snapshot(
        val formatVersion: Int,
        val rootUri: String,
        val media: DownloadMedia,
        val baseSequence: Long,
        val sources: List<Source> = emptyList(),
        val sourceAliases: Map<Long, String> = emptyMap(),
        val ownerAliases: Map<Long, Pair<String, String>> = emptyMap(),
    ) {
        fun toIndex(): DownloadIndex {
            sourceAliases.values.forEach { it.checkedName() }
            ownerAliases.values.forEach { (source, title) ->
                source.checkedName()
                title.checkedName()
            }
            val dirs = sources.associate { source ->
                val titles = source.titles.associate { title ->
                    val leaves = title.leaves.associateBy { it.name }.toPersistentMap()
                    check(leaves.size == title.leaves.size)
                    title.name to IndexedTitleDir(title.name, title.documentId, leaves)
                }.toPersistentMap()
                check(titles.size == source.titles.size)
                source.name to IndexedSourceDir(source.name, source.documentId, titles)
            }.toPersistentMap()
            check(dirs.size == sources.size)
            return DownloadIndex(dirs, sourceAliases.toPersistentMap(), ownerAliases.toPersistentMap(), baseSequence)
        }
    }

    @Serializable
    private data class Source(val name: String, val documentId: String? = null, val titles: List<Title> = emptyList())

    @Serializable
    private data class Title(val name: String, val documentId: String? = null, val leaves: List<IndexedLeaf> = emptyList())

    private companion object {
        const val VERSION = 1
        const val FRAME_HEADER_BYTES = 8
        const val MAX_FRAME_BYTES = 16 * 1024 * 1024
    }
}
