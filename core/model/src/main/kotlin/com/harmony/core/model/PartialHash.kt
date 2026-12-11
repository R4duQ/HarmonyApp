package com.harmony.core.model

import java.io.InputStream
import java.lang.ref.SoftReference
import java.security.MessageDigest

/**
 * The library's file identity hash (songs.fileHash): SHA-256 over the first
 * 64 KiB of the file and then its size in decimal. The phone's scanner
 * (FileHasher) and the computer (sending a song to the phone) both use this
 * one recipe, so a song the phone already has is recognised by its content,
 * never by its title or file name.
 */
object PartialHash {
    const val HEAD_BYTES = 64 * 1024

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val scratchBuffer = ThreadLocal<SoftReference<ByteArray>>()

    /** [input] read from its start (at most [HEAD_BYTES] are read); [sizeBytes] the whole file's size. */
    fun of(input: InputStream?, sizeBytes: Long): String =
        of(input, sizeBytes, null)

    /**
     * Same as [of], optionally reusing a caller-supplied scratch [buffer] (at least [HEAD_BYTES] bytes)
     * during batch scans. When [buffer] is null or too small, a per-thread reusable buffer is used.
     */
    fun of(input: InputStream?, sizeBytes: Long, buffer: ByteArray?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        if (input != null) {
            val buf = if (buffer != null && buffer.size >= HEAD_BYTES) buffer else threadBuffer()
            var read = 0
            while (read < HEAD_BYTES) {
                val n = input.read(buf, read, HEAD_BYTES - read)
                if (n <= 0) break
                read += n
            }
            digest.update(buf, 0, read)
        }
        digest.update(sizeBytes.toString().toByteArray(Charsets.UTF_8))
        return toHex(digest.digest())
    }

    private fun threadBuffer(): ByteArray {
        val existing = scratchBuffer.get()?.get()
        if (existing != null && existing.size >= HEAD_BYTES) return existing
        return ByteArray(HEAD_BYTES).also { scratchBuffer.set(SoftReference(it)) }
    }

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }
}
