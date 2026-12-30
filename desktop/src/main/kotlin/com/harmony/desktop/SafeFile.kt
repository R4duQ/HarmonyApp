package com.harmony.desktop

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

private val LOG = Logger.getLogger("com.harmony.files")

/** Writes [text] beside the file and swaps it in: after a crash the file is the old one or the new one, never a part. */
internal fun File.writeSafely(text: String) {
    absoluteFile.parentFile?.mkdirs()
    val tmp = File(absoluteFile.parentFile, "$name.${UUID.randomUUID()}.tmp")
    try {
        FileChannel.open(tmp.toPath(), CREATE_NEW, WRITE).use { out ->
            val bytes = ByteBuffer.wrap(text.toByteArray())
            while (bytes.hasRemaining()) out.write(bytes)
            // On the disk before the swap, or a power cut could leave an empty file under the good name.
            out.force(true)
        }
        try {
            Files.move(tmp.toPath(), toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), toPath(), REPLACE_EXISTING)
        }
    } finally {
        tmp.delete()
    }
}

/** Keeps a file that can't be read under another name, so the next save doesn't write over what may be saved from it. */
internal fun File.setAsideDamaged() {
    val copy = File(absoluteFile.parentFile, "$name.damaged-${System.currentTimeMillis()}")
    runCatching { Files.copy(toPath(), copy.toPath()) }
    LOG.warning("$name can't be read; kept as ${copy.name}")
}

/** Writes [file] in the background, a moment after the last change, so no screen waits on the disk. */
internal class LateFile(private val file: File, private val delayMs: Long = 300) {
    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "harmony-${file.name}").apply { isDaemon = true } }
    private var text: (() -> String)? = null
    private var write: ScheduledFuture<*>? = null

    @Synchronized
    fun save(text: () -> String) {
        this.text = text
        write?.cancel(false)
        write = writer.schedule(::writeNow, delayMs, TimeUnit.MILLISECONDS)
    }

    /** Writes what is waiting, now (the app is closing). */
    fun flush() {
        runCatching { writer.submit(::writeNow).get() }
    }

    private fun writeNow() {
        val t = synchronized(this) { text.also { text = null } } ?: return
        runCatching { file.writeSafely(t()) }.onFailure { e ->
            LOG.warning("couldn't save ${file.name}: ${e.message}")
            // Tried again with the next change, or when the app closes.
            synchronized(this) { if (text == null) text = t }
        }
    }
}
