package org.polyfrost.mediasession.internal.backend.windows

private const val RETRY_MS = 1_000L
private const val MAX_RETRY_MS = 15_000L

internal class CachedArt(
    val key: String,
    val size: Long,
    val bytes: ByteArray?,
    val failures: Int = 0,
    val retryAt: Long = 0L,
)

internal fun nextArt(cached: CachedArt?, key: String, size: Long, now: Long, read: (Long) -> ByteArray?): CachedArt {
    val current = cached?.takeIf { it.key == key }
    if (current?.bytes != null && current.size == size) {
        return if (current.failures == 0) current else CachedArt(key, size, current.bytes)
    }
    val bytes = if (size > 0) read(size) else null
    if (bytes == null || bytes.size.toLong() != size) {
        val failures = (current?.failures ?: 0) + 1
        val delay = (RETRY_MS shl (failures - 1).coerceAtMost(4)).coerceAtMost(MAX_RETRY_MS)
        return CachedArt(key, current?.size ?: -1L, current?.bytes, failures, now + delay)
    }
    return CachedArt(key, size, current?.bytes?.takeIf { it contentEquals bytes } ?: bytes)
}
