package org.polyfrost.mediasession.internal.backend.windows

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ArtCacheTest {

    private val icon = ByteArray(10) { 1 }
    private val oldCover = ByteArray(50) { 2 }
    private val cover = ByteArray(60) { 3 }

    private var reads = 0

    private fun poll(cached: CachedArt?, key: String, image: ByteArray?, now: Long = 0L, served: ByteArray? = image): CachedArt =
        nextArt(cached, key, image?.size?.toLong() ?: -1L, now) {
            reads++
            served?.copyOf()
        }

    @Test
    fun iconThenCover() {
        val first = poll(null, "a", icon)
        assertArrayEquals(icon, first.bytes)
        val second = poll(first, "a", icon, 1_000)
        assertSame(first, second)
        val third = poll(second, "a", cover, 2_000)
        assertArrayEquals(cover, third.bytes)
        assertEquals(2, reads)
    }

    @Test
    fun oldCoverThenIconThenCover() {
        val previous = poll(null, "a", oldCover)
        val stale = poll(previous, "b", oldCover, 1_000)
        assertArrayEquals(oldCover, stale.bytes)
        assertEquals("b", stale.key)
        val placeholder = poll(stale, "b", icon, 2_000)
        assertArrayEquals(icon, placeholder.bytes)
        val real = poll(placeholder, "b", cover, 3_000)
        assertArrayEquals(cover, real.bytes)
        assertEquals(4, reads)
    }

    @Test
    fun coverAfterThirtySeconds() {
        var state = poll(null, "a", icon)
        for (second in 1..30) state = poll(state, "a", icon, second * 1_000L)
        assertEquals(1, reads)
        state = poll(state, "a", cover, 31_000)
        assertArrayEquals(cover, state.bytes)
        assertEquals(2, reads)
    }

    @Test
    fun truncatedRereadKeepsCover() {
        val good = poll(null, "a", oldCover)
        val truncated = poll(good, "a", cover, 1_000, served = cover.copyOf(20))
        assertSame(good.bytes, truncated.bytes)
        assertEquals(1, truncated.failures)
        assertEquals(2_000, truncated.retryAt)
        val failed = poll(truncated, "a", cover, 2_000, served = null)
        assertSame(good.bytes, failed.bytes)
        assertEquals(4_000, failed.retryAt)
        val fixed = poll(failed, "a", cover, 4_000)
        assertArrayEquals(cover, fixed.bytes)
        assertEquals(0, fixed.failures)
    }

    @Test
    fun failedOpensBackOffButKeepChecking() {
        var state: CachedArt? = null
        repeat(10) { state = poll(state, "a", null, it * 20_000L) }
        assertEquals(10, state!!.failures)
        assertEquals(9 * 20_000L + 15_000, state!!.retryAt)
        assertEquals(0, reads)
        val loaded = poll(state, "a", cover, 200_000)
        assertArrayEquals(cover, loaded.bytes)
    }

    @Test
    fun trackChangeDropsOldCover() {
        val previous = poll(null, "a", cover)
        val failed = poll(previous, "b", cover, 1_000, served = null)
        assertNull(failed.bytes)
        val sameSize = poll(previous, "b", cover, 1_000)
        assertEquals("b", sameSize.key)
        assertEquals(3, reads)
    }

    @Test
    fun equalContentKeepsArray() {
        val first = poll(null, "a", cover)
        val retried = poll(CachedArt("a", -1L, first.bytes, 1, 0L), "a", cover, 1_000)
        assertSame(first.bytes, retried.bytes)
        assertEquals(0, retried.failures)
    }
}
