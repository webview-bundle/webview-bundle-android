package dev.wvb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ResponseBodyStreamTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun readsFirstPartThenNextPartsUntilNull() {
        val parts = ArrayDeque(listOf(bytes(3, 4), bytes(), bytes(5)))
        var closed = 0
        val stream = ResponseBodyInputStream(bytes(1, 2), false, { parts.removeFirstOrNull() }, { closed++ })

        assertArrayEquals(bytes(1, 2, 3, 4, 5), stream.readBytes())
        assertEquals(1, closed)
        assertEquals(-1, stream.read())
        stream.close()
        assertEquals(1, closed)
    }

    @Test
    fun doneBodyNeverCallsNext() {
        var closed = 0
        val stream = ResponseBodyInputStream(bytes(1, 2), true, { error("next called") }, { closed++ })

        assertArrayEquals(bytes(1, 2), stream.readBytes())
        stream.close()
        assertEquals(1, closed)
    }

    @Test
    fun closeBeforeEndReleasesOnceAndStopsReading() {
        var calls = 0
        var closed = 0
        val stream = ResponseBodyInputStream(bytes(1), false, { calls++; bytes(9) }, { closed++ })

        assertEquals(1, stream.read())
        stream.close()
        stream.close()
        assertEquals(-1, stream.read())
        assertEquals(0, calls)
        assertEquals(1, closed)
    }

    @Test
    fun partFailureClosesAndThrowsIOException() {
        var closed = 0
        val stream = ResponseBodyInputStream(bytes(), false, { throw IllegalStateException("boom") }, { closed++ })

        val error = assertThrows(IOException::class.java) { stream.read() }
        assertEquals("boom", error.message)
        assertEquals(1, closed)
    }

    @Test
    fun skippablePrefixIsSkippedBeforeBody() {
        val body = ResponseBodyInputStream(bytes(7, 8), true, { null }, {})
        val stream = SkippablePrefixInputStream(5, body)

        assertEquals(0, stream.available())
        assertEquals(3, stream.skip(3))
        assertEquals(2, stream.skip(10))
        assertArrayEquals(bytes(7, 8), stream.readBytes())
    }

    @Test
    fun skippablePrefixReadsAsZeros() {
        val stream = SkippablePrefixInputStream(2, bytes(7).inputStream())

        assertArrayEquals(bytes(0, 0, 7), stream.readBytes())
    }

    @Test
    fun contentRangeStartParsesTheFirstBytePosition() {
        assertEquals(1024L, contentRangeStart(mapOf("Content-Range" to "bytes 1024-2047/4096")))
        assertEquals(0L, contentRangeStart(mapOf("content-range" to "bytes 0-9/10")))
        assertNull(contentRangeStart(mapOf("content-range" to "bytes */10")))
        assertNull(contentRangeStart(mapOf("content-type" to "video/mp4")))
    }
}
