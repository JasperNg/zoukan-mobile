package tachiyomi.core.common.util.system

import android.app.ActivityManager
import android.content.Context

private const val MIB = 1024L * 1024
private const val GIB = 1024 * MIB

/** Budgets based on physical RAM, with a separate heap limit for in-memory images. */
enum class MemoryTier(
    private val coilMemoryCapBytes: Long,
    internal val coilDiskCacheMaxBytes: Long,
    internal val mpvDemuxerMaxBytes: Long,
    internal val recommendedReaderPreloadPages: Int,
    internal val maxConcurrentLibraryUpdateSources: Int,
) {
    LOW(
        coilMemoryCapBytes = 32 * MIB,
        coilDiskCacheMaxBytes = 150 * MIB,
        mpvDemuxerMaxBytes = 24 * MIB,
        recommendedReaderPreloadPages = 2,
        maxConcurrentLibraryUpdateSources = 3,
    ),
    RAM_12GB(
        coilMemoryCapBytes = 96 * MIB,
        coilDiskCacheMaxBytes = 250 * MIB,
        mpvDemuxerMaxBytes = 48 * MIB,
        recommendedReaderPreloadPages = 4,
        maxConcurrentLibraryUpdateSources = 5,
    ),
    HIGH(
        coilMemoryCapBytes = 128 * MIB,
        coilDiskCacheMaxBytes = 300 * MIB,
        mpvDemuxerMaxBytes = 64 * MIB,
        recommendedReaderPreloadPages = 5,
        maxConcurrentLibraryUpdateSources = 6,
    ),
    ;

    internal val mpvDemuxerMaxBackBytes: Long
        get() = mpvDemuxerMaxBytes / 2

    internal fun coilMemoryCacheMaxBytes(maxHeapBytes: Long): Long =
        minOf((maxHeapBytes * 0.15).toLong(), coilMemoryCapBytes)

    companion object {
        // Physical RAM is stable for the lifetime of the process. Never retain a Context.
        @Volatile
        private var cachedTier: MemoryTier? = null

        fun from(context: Context): MemoryTier {
            cachedTier?.let { return it }
            val manager = context.getSystemService(ActivityManager::class.java) ?: return LOW
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            return fromTotalMemory(info.totalMem).also { cachedTier = it }
        }

        internal fun fromTotalMemory(totalMemBytes: Long): MemoryTier = when {
            totalMemBytes <= 4 * GIB -> LOW
            totalMemBytes <= 12 * GIB -> RAM_12GB
            else -> HIGH
        }

        fun coilMemoryCacheMaxBytes(context: Context): Long =
            from(context).coilMemoryCacheMaxBytes(Runtime.getRuntime().maxMemory())

        fun coilDiskCacheMaxBytes(context: Context): Long = from(context).coilDiskCacheMaxBytes

        fun mpvDemuxerMaxBytes(context: Context): Long = from(context).mpvDemuxerMaxBytes

        fun mpvDemuxerMaxBackBytes(context: Context): Long = from(context).mpvDemuxerMaxBackBytes

        fun recommendedReaderPreloadPages(context: Context): Int = from(context).recommendedReaderPreloadPages

        fun maxConcurrentLibraryUpdateSources(context: Context): Int = from(context).maxConcurrentLibraryUpdateSources
    }
}
