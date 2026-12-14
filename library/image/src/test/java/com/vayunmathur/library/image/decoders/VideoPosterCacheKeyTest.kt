package com.vayunmathur.library.image.decoders

import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VideoPosterCacheKeyTest {

    private fun request(
        data: Any = "content://media/external/video/media/42",
        videoFrameMillis: Long = 0L,
        size: Size? = null,
    ) = ImageRequest(data = data, videoFrameMillis = videoFrameMillis, size = size)

    @Test
    fun `the same request always yields the same key`() {
        val first = request(size = Size(320, 180))
        val second = request(size = Size(320, 180))
        assertEquals(videoPosterCacheKey(first), videoPosterCacheKey(second))
    }

    @Test
    fun `frame time, size and data each change the key`() {
        val base = videoPosterCacheKey(request())
        assertNotEquals(base, videoPosterCacheKey(request(videoFrameMillis = 1_500L)))
        assertNotEquals(base, videoPosterCacheKey(request(size = Size(320, 180))))
        assertNotEquals(
            videoPosterCacheKey(request(size = Size(320, 180))),
            videoPosterCacheKey(request(size = Size(640, 180))),
        )
        assertNotEquals(base, videoPosterCacheKey(request(data = "content://media/external/video/media/43")))
    }

    @Test
    fun `the key carries the format version, and bumping it invalidates`() {
        val key = videoPosterCacheKey(request())
        assertTrue(key.startsWith("v${VIDEO_POSTER_CACHE_VERSION}_"), key)
        assertNotEquals(
            videoPosterCacheKey(1, "content://video/1", 0L, null),
            videoPosterCacheKey(2, "content://video/1", 0L, null),
        )
    }

    @Test
    fun `an unsized request keys as orig rather than colliding with a sized one`() {
        assertNotEquals(
            videoPosterCacheKey(VIDEO_POSTER_CACHE_VERSION, "content://video/1", 0L, null),
            videoPosterCacheKey(VIDEO_POSTER_CACHE_VERSION, "content://video/1", 0L, Size(0, 0)),
        )
    }

    @Test
    fun `eviction drops the oldest until both caps hold`() {
        // 150 bytes across five entries listed oldest first.
        assertEquals(0, posterEvictionCount(listOf(10, 20, 30, 40, 50), 5, 150))
        assertEquals(2, posterEvictionCount(listOf(10, 20, 30, 40, 50), 3, 1_000))
        // Bytes cap: dropping the three oldest leaves 90, inside the 100 byte cap.
        assertEquals(3, posterEvictionCount(listOf(10, 20, 30, 40, 50), 100, 100))
    }

    @Test
    fun `eviction handles empty sets and zero caps`() {
        assertEquals(0, posterEvictionCount(emptyList(), 10, 100))
        assertEquals(3, posterEvictionCount(listOf(1L, 2L, 3L), 0, 100))
        assertEquals(3, posterEvictionCount(listOf(1L, 2L, 3L), 10, 0))
    }
}
