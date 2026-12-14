package com.vayunmathur.library.image.util

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BoundedReadTest {

    @Test
    fun `payloads at or under the cap decode whole`() {
        val exactlyAtCap = ByteArray(64) { it.toByte() }
        assertContentEquals(exactlyAtCap, ByteArrayInputStream(exactlyAtCap).readBounded(64))
        assertContentEquals(ByteArray(0), ByteArrayInputStream(ByteArray(0)).readBounded(64))
        assertContentEquals(
            ByteArray(10) { 7 },
            ByteArrayInputStream(ByteArray(10) { 7 }).readBounded(64),
        )
    }

    @Test
    fun `a stream over the cap is refused with the size seen`() {
        val tooLarge = assertFailsWith<PayloadTooLargeException> {
            ByteArrayInputStream(ByteArray(65)).readBounded(64)
        }
        assertEquals(65L, tooLarge.size)
    }

    @Test
    fun `the cap must be positive`() {
        assertFailsWith<IllegalArgumentException> {
            ByteArrayInputStream(ByteArray(1)).readBounded(0)
        }
    }
}
