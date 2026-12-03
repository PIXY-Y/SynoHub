package com.synohub.core.dsm

import java.io.FilterInputStream
import java.io.InputStream

/** Counts the file payload consumed by the multipart writer, not an estimate based on elapsed time. */
internal fun progressInputStream(input: InputStream, clock: () -> Long = System::nanoTime, report: (Long, Long) -> Unit): InputStream =
    object : FilterInputStream(input) {
        private var bytes = 0L
        private var lastBytes = 0L
        private var lastNanos = clock()
        private fun count(n: Int) {
            if (n > 0) bytes += n
            val now = clock()
            val elapsed = now - lastNanos
            if (elapsed >= 250_000_000L || n == -1) {
                report(bytes, if (elapsed > 0 && n > 0) ((bytes - lastBytes) * 1e9 / elapsed).toLong() else 0L)
                lastNanos = now
                lastBytes = bytes
            }
        }
        override fun read(): Int = super.read().also { count(if (it < 0) -1 else 1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::count)
    }
