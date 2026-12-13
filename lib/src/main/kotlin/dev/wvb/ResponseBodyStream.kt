package dev.wvb

import java.io.IOException
import java.io.InputStream

/**
 * Reads a response body as a stream: [first], then the parts [next] returns as the
 * stream is consumed, until it returns `null`. With [done], [first] is the whole body
 * and [next] is never called.
 *
 * The WebView reads a response body on a background thread, so [next] may block
 * (`HttpResponse.nextBlocking()`). Only about one part is held in memory at a time.
 * [onClose] runs once, when the body ends or fails or the stream is closed.
 *
 * Reads and [close] are synchronized, so a close from another thread waits for a
 * read in progress, and no part is read after the stream is closed.
 */
internal class ResponseBodyInputStream(
    first: ByteArray,
    done: Boolean,
    private val next: () -> ByteArray?,
    private val onClose: () -> Unit,
) : InputStream() {
    private var part = first
    private var pos = 0
    private var done = done
    private var closed = false
    private var released = false

    /** Makes sure a part with unread bytes is at hand, returning `false` at the end of the body. */
    private fun fill(): Boolean {
        while (pos >= part.size) {
            if (done || closed) {
                release()
                return false
            }
            val nextPart = try {
                next()
            } catch (e: Exception) {
                close()
                throw if (e is IOException) e else IOException(e.message, e)
            }
            if (nextPart == null) {
                done = true
                release()
                return false
            }
            part = nextPart
            pos = 0
        }
        return true
    }

    @Synchronized
    override fun read(): Int = if (fill()) part[pos++].toInt() and 0xff else -1

    @Synchronized
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, part.size - pos)
        System.arraycopy(part, pos, b, off, n)
        pos += n
        return n
    }

    @Synchronized
    override fun available(): Int = if (closed) 0 else part.size - pos

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        part = EMPTY
        pos = 0
        release()
    }

    private fun release() {
        if (released) return
        released = true
        onClose()
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }
}

/**
 * Reads as [prefix] zero bytes, meant to be skipped, followed by [body].
 *
 * For a `206 Partial Content` response, the WebView skips the range start of the
 * stream it is given itself, so the partial body is placed after a skippable prefix
 * of that length. `available()` is left at `0`: the WebView fails the request when
 * it reports the prefix.
 */
internal class SkippablePrefixInputStream(
    private var prefix: Long,
    private val body: InputStream,
) : InputStream() {
    override fun skip(n: Long): Long {
        if (prefix == 0L) return body.skip(n)
        val skipped = minOf(n, prefix).coerceAtLeast(0L)
        prefix -= skipped
        return skipped
    }

    override fun read(): Int {
        if (prefix == 0L) return body.read()
        prefix--
        return 0
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (prefix == 0L) return body.read(b, off, len)
        if (len == 0) return 0
        val n = minOf(len.toLong(), prefix).toInt()
        java.util.Arrays.fill(b, off, off + n, 0)
        prefix -= n
        return n
    }

    override fun close() = body.close()
}
