package com.harmony.desktop.connect

import java.io.InputStream

/** [length] bytes of silence, made as they are read rather than held in memory. */
class ZeroInput(private var length: Long) : InputStream() {
    override fun read(): Int = if (length-- > 0) 0 else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (length <= 0) return -1
        val n = minOf(len.toLong(), length).toInt()
        java.util.Arrays.fill(b, off, off + n, 0)
        length -= n
        return n
    }
}
