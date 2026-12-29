package tachiyomi.core.common.util.system

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MemoryTierTest {

    @Test
    fun `physical memory thresholds include exactly four and twelve GiB`() {
        MemoryTier.fromTotalMemory(0) shouldBe MemoryTier.LOW
        MemoryTier.fromTotalMemory(2 * GIB) shouldBe MemoryTier.LOW
        MemoryTier.fromTotalMemory(4 * GIB) shouldBe MemoryTier.LOW
        MemoryTier.fromTotalMemory(4 * GIB + 1) shouldBe MemoryTier.RAM_12GB
        MemoryTier.fromTotalMemory(8 * GIB) shouldBe MemoryTier.RAM_12GB
        MemoryTier.fromTotalMemory(12 * GIB) shouldBe MemoryTier.RAM_12GB
        MemoryTier.fromTotalMemory(12 * GIB + 1) shouldBe MemoryTier.HIGH
        MemoryTier.fromTotalMemory(16 * GIB) shouldBe MemoryTier.HIGH
    }

    @Test
    fun `image memory budget rounds down and never exceeds fifteen percent of a small heap`() {
        for (tier in MemoryTier.entries) {
            tier.coilMemoryCacheMaxBytes(0) shouldBe 0L
            tier.coilMemoryCacheMaxBytes(128 * MIB) shouldBe 128 * MIB * 15 / 100
            tier.coilMemoryCacheMaxBytes(200 * MIB) shouldBe 30 * MIB
        }
    }

    @Test
    fun `image memory uses the smaller of the heap allowance and tier cap`() {
        MemoryTier.LOW.coilMemoryCacheMaxBytes(256 * MIB) shouldBe 32 * MIB
        MemoryTier.RAM_12GB.coilMemoryCacheMaxBytes(512 * MIB) shouldBe 512 * MIB * 15 / 100
        MemoryTier.RAM_12GB.coilMemoryCacheMaxBytes(GIB) shouldBe 96 * MIB
        MemoryTier.HIGH.coilMemoryCacheMaxBytes(512 * MIB) shouldBe 512 * MIB * 15 / 100
        MemoryTier.HIGH.coilMemoryCacheMaxBytes(GIB) shouldBe 128 * MIB
        MemoryTier.HIGH.coilMemoryCacheMaxBytes(Long.MAX_VALUE) shouldBe 128 * MIB
    }

    @Test
    fun `disk and demuxer budgets use binary megabytes`() {
        MemoryTier.LOW.coilDiskCacheMaxBytes shouldBe 150 * MIB
        MemoryTier.RAM_12GB.coilDiskCacheMaxBytes shouldBe 250 * MIB
        MemoryTier.HIGH.coilDiskCacheMaxBytes shouldBe 300 * MIB

        MemoryTier.LOW.mpvDemuxerMaxBytes shouldBe 24 * MIB
        MemoryTier.RAM_12GB.mpvDemuxerMaxBytes shouldBe 48 * MIB
        MemoryTier.HIGH.mpvDemuxerMaxBytes shouldBe 64 * MIB
        MemoryTier.LOW.mpvDemuxerMaxBackBytes shouldBe 12 * MIB
        MemoryTier.RAM_12GB.mpvDemuxerMaxBackBytes shouldBe 24 * MIB
        MemoryTier.HIGH.mpvDemuxerMaxBackBytes shouldBe 32 * MIB
    }

    @Test
    fun `reader and library concurrency budgets scale with physical memory`() {
        MemoryTier.LOW.recommendedReaderPreloadPages shouldBe 2
        MemoryTier.RAM_12GB.recommendedReaderPreloadPages shouldBe 4
        MemoryTier.HIGH.recommendedReaderPreloadPages shouldBe 5
        MemoryTier.LOW.maxConcurrentLibraryUpdateSources shouldBe 3
        MemoryTier.RAM_12GB.maxConcurrentLibraryUpdateSources shouldBe 5
        MemoryTier.HIGH.maxConcurrentLibraryUpdateSources shouldBe 6
    }

    private companion object {
        const val MIB = 1024L * 1024
        const val GIB = 1024 * MIB
    }
}
