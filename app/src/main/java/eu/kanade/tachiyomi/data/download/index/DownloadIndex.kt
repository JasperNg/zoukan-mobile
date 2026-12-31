package eu.kanade.tachiyomi.data.download.index

import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.serialization.Serializable

@Serializable
enum class DownloadMedia { MANGA, ANIME }

@Serializable
enum class LeafKind { DIRECTORY, ARCHIVE, VIDEO, OTHER }

enum class IndexReadiness { RESTORING, SCANNING, READY, FAILED }

internal fun String.checkedName(): String = apply {
    require(isNotEmpty() && this != "." && this != ".." && none { it == '/' || it == '\\' || it == '\u0000' })
}

internal fun String.isTemporary() = endsWith("_tmp", true) || endsWith(".tmp", true)

@Serializable
data class IndexedLeaf(
    val name: String,
    val kind: LeafKind,
    val sizeBytes: Long = -1L,
    val documentId: String? = null,
) {
    init {
        name.checkedName()
        require(!name.isTemporary())
    }

    val stem: String
        get() = if (kind == LeafKind.ARCHIVE && name.endsWith(".cbz", true)) name.dropLast(4) else name
}

// Exact spellings always win. A folded spelling is usable only if unambiguous.
private fun <T : Any> Map<String, T>.folded(): Map<String, T?> = buildMap {
    for ((name, value) in this@folded) {
        val key = name.lowercase()
        put(key, if (containsKey(key)) null else value)
    }
}

data class IndexedTitleDir(
    val dirName: String,
    val documentId: String? = null,
    val leaves: PersistentMap<String, IndexedLeaf> = persistentMapOf(),
) {
    constructor(dirName: String, documentId: String? = null, leaves: Map<String, IndexedLeaf>) :
        this(dirName, documentId, leaves.toPersistentMap())

    init {
        dirName.checkedName()
    }

    private val folded by lazy { leaves.folded() }

    fun findLeaf(candidateNames: Collection<String>): IndexedLeaf? {
        for (name in candidateNames) {
            leaves[name]?.let { return it }
            leaves["$name.cbz"]?.takeIf { it.kind == LeafKind.ARCHIVE }?.let { return it }
        }
        for (name in candidateNames) {
            val key = name.lowercase()
            folded[key]?.let { return it }
            folded["$key.cbz"]?.takeIf { it.kind == LeafKind.ARCHIVE }?.let { return it }
        }
        return null
    }

    internal fun count(normalize: (IndexedLeaf) -> String): Int = leaves.values.mapTo(hashSetOf()) {
        val key = normalize(it)
        if (key == it.name) it.stem else key
    }.size

    internal fun size() = leaves.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    // Path-derived document IDs can change for every descendant of a renamed directory.
    internal fun moved(name: String, destination: IndexedTitleDir?): IndexedTitleDir {
        val moved = leaves.mapValues { it.value.copy(documentId = null) }.toPersistentMap()
        return IndexedTitleDir(name, destination?.documentId, moved.puttingAll(destination?.leaves.orEmpty()))
    }
}

data class IndexedSourceDir(
    val dirName: String,
    val documentId: String? = null,
    val titles: PersistentMap<String, IndexedTitleDir> = persistentMapOf(),
) {
    constructor(dirName: String, documentId: String? = null, titles: Map<String, IndexedTitleDir>) :
        this(dirName, documentId, titles.toPersistentMap())

    init {
        dirName.checkedName()
    }

    private val folded by lazy { titles.folded() }

    fun findTitle(name: String) = titles[name] ?: folded[name.lowercase()]
}

/** Map current and legacy stems to the same logical ID for counts. Physical leaves remain addressable. */
fun logicalLeafNormalizer(aliases: Map<String, String>): (IndexedLeaf) -> String = { aliases[it.stem] ?: it.stem }

data class DownloadIndex(
    val sources: PersistentMap<String, IndexedSourceDir> = persistentMapOf(),
    val sourceAliases: PersistentMap<Long, String> = persistentMapOf(),
    val ownerAliases: PersistentMap<Long, Pair<String, String>> = persistentMapOf(),
    val sequence: Long = 0L,
) {
    constructor(
        sources: Map<String, IndexedSourceDir>,
        sourceAliases: Map<Long, String> = emptyMap(),
        ownerAliases: Map<Long, Pair<String, String>> = emptyMap(),
        sequence: Long = 0,
    ) : this(sources.toPersistentMap(), sourceAliases.toPersistentMap(), ownerAliases.toPersistentMap(), sequence)

    private val folded by lazy { sources.folded() }

    fun findSource(name: String) = sources[name] ?: folded[name.lowercase()]

    fun isLeafPresent(sourceDir: String, titleDir: String, candidateNames: Collection<String>) =
        findLeaf(sourceDir, titleDir, candidateNames) != null

    fun findLeaf(sourceDir: String, titleDir: String, candidateNames: Collection<String>): IndexedLeaf? =
        findSource(sourceDir)?.findTitle(titleDir)?.findLeaf(candidateNames)

    fun getTitleLeaves(sourceDir: String, titleDir: String): Map<String, IndexedLeaf> =
        findSource(sourceDir)?.findTitle(titleDir)?.leaves.orEmpty()

    fun getTitleCount(
        sourceDir: String,
        titleDir: String,
        countNormalizer: (IndexedLeaf) -> String = { it.name },
    ) = findSource(sourceDir)?.findTitle(titleDir)?.count(countNormalizer) ?: 0

    fun getTotalCount(countNormalizer: (IndexedLeaf) -> String = { it.name }) =
        sources.values.sumOf { source -> source.titles.values.sumOf { it.count(countNormalizer) } }

    fun getTitleSize(sourceDir: String, titleDir: String) = findSource(sourceDir)?.findTitle(titleDir)?.size() ?: 0L

    fun getTotalSize() = sources.values.sumOf { source -> source.titles.values.sumOf { it.size() } }

    /** Apply a sequenced journal record. Gaps indicate missing committed mutations. */
    fun apply(delta: IndexDelta): DownloadIndex {
        if (delta.seq <= sequence) return this
        require(delta.seq == sequence + 1)
        val next = when (delta) {
            is IndexDelta.AddLeaf -> with(delta) {
                val old = sources[sourceDir]?.titles?.get(titleDir) ?: IndexedTitleDir(titleDir)
                val updated = putTitle(sourceDir, old.copy(leaves = old.leaves.putting(leaf.name, leaf)))
                updated.copy(
                    sourceAliases = sourceId?.let { sourceAliases.putting(it, sourceDir) } ?: sourceAliases,
                    ownerAliases = ownerId?.let { ownerAliases.putting(it, sourceDir to titleDir) } ?: ownerAliases,
                )
            }
            is IndexDelta.RemoveLeaves -> removeLeaves(delta.sourceDir, delta.titleDir, delta.leafNames)
            is IndexDelta.EvictMissingLeaf -> removeLeaves(delta.sourceDir, delta.titleDir, setOf(delta.leafName))
            is IndexDelta.RemoveTitle -> removeTitle(delta.sourceDir, delta.titleDir)
            is IndexDelta.RemoveSource -> copy(
                sources = sources.removing(delta.sourceDir),
                sourceAliases = sourceAliases.filterValues { it != delta.sourceDir }.toPersistentMap(),
                ownerAliases = ownerAliases.filterValues { it.first != delta.sourceDir }.toPersistentMap(),
            )
            is IndexDelta.RenameSource -> renameSource(delta.oldSourceDir, delta.newSourceDir)
            is IndexDelta.RenameTitle -> renameTitle(delta)
            is IndexDelta.RenameLeaf -> with(delta) {
                val title = sources[sourceDir]?.titles?.get(titleDir) ?: IndexedTitleDir(titleDir)
                putTitle(sourceDir, title.copy(leaves = title.leaves.removing(oldLeafName).putting(newLeaf.name, newLeaf)))
            }
            is IndexDelta.BindSourceAlias -> copy(sourceAliases = sourceAliases.putting(delta.sourceId, delta.sourceDir.checkedName()))
            is IndexDelta.BindOwnerAlias -> copy(
                ownerAliases = ownerAliases.putting(delta.ownerId, delta.sourceDir.checkedName() to delta.titleDir.checkedName()),
            )
        }
        return next.copy(sequence = delta.seq)
    }

    private fun putTitle(name: String, title: IndexedTitleDir): DownloadIndex {
        val source = sources[name] ?: IndexedSourceDir(name)
        return copy(sources = sources.putting(name, source.copy(titles = source.titles.putting(title.dirName, title))))
    }

    private fun removeLeaves(source: String, title: String, names: Set<String>): DownloadIndex {
        val old = sources[source]?.titles?.get(title) ?: return this
        val remaining = names.fold(old.leaves) { leaves, name -> leaves.removing(name) }
        return if (remaining.isEmpty()) removeTitle(source, title) else putTitle(source, old.copy(leaves = remaining))
    }

    private fun removeTitle(source: String, title: String): DownloadIndex {
        val old = sources[source]
        val remaining = old?.titles?.removing(title)
        return copy(
            sources = if (old == null || remaining.isNullOrEmpty()) sources.removing(source) else sources.putting(source, old.copy(titles = remaining)),
            ownerAliases = ownerAliases.filterValues { it != (source to title) }.toPersistentMap(),
        )
    }

    // A walk can see both sides of a confirmed rename. Keep already discovered destination children.
    private fun renameSource(old: String, new: String): DownloadIndex {
        new.checkedName()
        val from = sources[old]
        var moved = sources.removing(old)
        if (from != null) {
            var target = sources[new] ?: IndexedSourceDir(new)
            for ((name, title) in from.titles) {
                val combined = title.moved(name, target.titles[name])
                target = target.copy(titles = target.titles.putting(name, combined))
            }
            moved = moved.putting(new, target)
        }
        return copy(
            sources = moved,
            sourceAliases = sourceAliases.mapValues { if (it.value == old) new else it.value }.toPersistentMap(),
            ownerAliases = ownerAliases.mapValues { (_, path) -> if (path.first == old) new to path.second else path }.toPersistentMap(),
        )
    }

    private fun renameTitle(delta: IndexDelta.RenameTitle): DownloadIndex = with(delta) {
        sourceDir.checkedName()
        newTitleDir.checkedName()
        val source = sources[sourceDir]
        val from = source?.titles?.get(oldTitleDir)
        val to = source?.titles?.get(newTitleDir)
        val moved = if (from == null) {
            sources
        } else {
            val merged = from.moved(newTitleDir, to)
            sources.putting(sourceDir, source.copy(titles = source.titles.removing(oldTitleDir).putting(newTitleDir, merged)))
        }
        val aliases = ownerAliases.mapValues { (_, path) ->
            if (path == (sourceDir to oldTitleDir)) sourceDir to newTitleDir else path
        }.toPersistentMap()
        copy(sources = moved, ownerAliases = ownerId?.let { aliases.putting(it, sourceDir to newTitleDir) } ?: aliases)
    }
}

@Serializable
sealed interface IndexDelta {
    val seq: Long

    @Serializable
    data class AddLeaf(
        override val seq: Long = 0,
        val sourceDir: String,
        val titleDir: String,
        val leaf: IndexedLeaf,
        val sourceId: Long? = null,
        val ownerId: Long? = null,
    ) : IndexDelta

    @Serializable
    @ConsistentCopyVisibility
    data class RemoveLeaves private constructor(
        override val seq: Long,
        val sourceDir: String,
        val titleDir: String,
        private val names: Set<String> = emptySet(),
    ) : IndexDelta {
        constructor(seq: Long = 0, sourceDir: String, titleDir: String, leafNames: Collection<String>) :
            this(seq, sourceDir, titleDir, names = leafNames.toPersistentSet())

        val leafNames: Set<String> get() = names.toPersistentSet()
    }

    @Serializable
    data class RemoveTitle(override val seq: Long = 0, val sourceDir: String, val titleDir: String) : IndexDelta

    @Serializable
    data class RemoveSource(override val seq: Long = 0, val sourceDir: String) : IndexDelta

    @Serializable
    data class RenameSource(override val seq: Long = 0, val oldSourceDir: String, val newSourceDir: String) : IndexDelta

    @Serializable
    data class RenameTitle(
        override val seq: Long = 0,
        val sourceDir: String,
        val oldTitleDir: String,
        val newTitleDir: String,
        val ownerId: Long? = null,
    ) : IndexDelta

    @Serializable
    data class RenameLeaf(
        override val seq: Long = 0,
        val sourceDir: String,
        val titleDir: String,
        val oldLeafName: String,
        val newLeaf: IndexedLeaf,
    ) : IndexDelta

    @Serializable
    data class BindSourceAlias(override val seq: Long = 0, val sourceId: Long, val sourceDir: String) : IndexDelta

    @Serializable
    data class BindOwnerAlias(override val seq: Long = 0, val ownerId: Long, val sourceDir: String, val titleDir: String) : IndexDelta

    @Serializable
    data class EvictMissingLeaf(override val seq: Long = 0, val sourceDir: String, val titleDir: String, val leafName: String) : IndexDelta
}

internal fun IndexDelta.sequenced(next: Long): IndexDelta = when (this) {
    is IndexDelta.AddLeaf -> copy(seq = next)
    is IndexDelta.RemoveLeaves -> IndexDelta.RemoveLeaves(next, sourceDir, titleDir, leafNames)
    is IndexDelta.RemoveTitle -> copy(seq = next)
    is IndexDelta.RemoveSource -> copy(seq = next)
    is IndexDelta.RenameSource -> copy(seq = next)
    is IndexDelta.RenameTitle -> copy(seq = next)
    is IndexDelta.RenameLeaf -> copy(seq = next)
    is IndexDelta.BindSourceAlias -> copy(seq = next)
    is IndexDelta.BindOwnerAlias -> copy(seq = next)
    is IndexDelta.EvictMissingLeaf -> copy(seq = next)
}

sealed interface OpenLookupResult<out T> {
    data class Found<T>(val handle: T) : OpenLookupResult<T>

    /** Capture from one state before the scoped probe. Only return this after checking all alternatives. */
    data class ConfirmedMissing(
        val rootGeneration: Long,
        val revision: Long,
        val sourceDir: String,
        val titleDir: String,
        val leaf: IndexedLeaf,
    ) : OpenLookupResult<Nothing>

    data class Unavailable(val reason: String) : OpenLookupResult<Nothing>
}
