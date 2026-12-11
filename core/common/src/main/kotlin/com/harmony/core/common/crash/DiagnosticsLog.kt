package com.harmony.core.common.crash

import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A log the listener can open on the phone (Settings › Diagnostics log),
 * copy and share, since Logcat is out of reach without a computer:
 *
 *  - crashes: the stack trace, written as the app goes down ([install]);
 *  - errors Harmony caught and carried on from ([error]), with their stack;
 *  - short event lines ([line]): ids, counts and timings, never song titles,
 *    URLs or keys (callers keep to that, as for Logcat).
 *
 * One file, kept under [MAX_BYTES]: when it grows past that, the older half
 * goes. Writes are serialized; before [init] nothing is written.
 */
object DiagnosticsLog {
    const val FILE = "diagnostics.log"
    const val MAX_BYTES = 256 * 1024
    private const val MAX_ENTRY_CHARS = 32_000

    @Volatile private var file: File? = null
    @Volatile private var appVersion: String = ""
    private val installed = AtomicBoolean(false)
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "harmony-diagnostics-log").apply { isDaemon = true }
    }

    fun init(dir: File) {
        file = File(dir, FILE)
        writer.execute {
            synchronized(lock) { runCatching { dir.mkdirs() } }
        }
    }

    /** [init], and every uncaught crash written down before the previous handler ends the app. */
    fun install(dir: File, version: String) {
        init(dir)
        appVersion = version
        if (!installed.compareAndSet(false, true)) return
        line("START", "Harmony $version")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file?.let { target ->
                    writeToFile(target, Instant.now(), "CRASH", "uncaught on thread ${thread.name} (Harmony $appVersion)", error)
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun line(tag: String, message: String) = enqueueWrite(tag, message, null)

    fun error(tag: String, message: String, error: Throwable) = enqueueWrite(tag, message, error)

    fun read(): String {
        val target = file ?: return ""
        return try {
            writer.submit<String> {
                synchronized(lock) { target.takeIf { it.isFile }?.readText().orEmpty() }
            }.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ""
        } catch (_: Exception) {
            ""
        }
    }

    fun clear() {
        val target = file ?: return
        writer.execute {
            synchronized(lock) { runCatching { target.delete() } }
        }
    }

    private fun enqueueWrite(tag: String, message: String, error: Throwable?) {
        val target = file ?: return
        val timestamp = Instant.now()
        writer.execute {
            writeToFile(target, timestamp, tag, message, error)
        }
    }

    private fun writeToFile(target: File, timestamp: Instant, tag: String, message: String, error: Throwable?) {
        val entry = buildString {
            append(timestamp).append(' ').append(tag).append(' ').append(message).append('\n')
            if (error != null) append(error.stackTraceToString().take(MAX_ENTRY_CHARS)).append('\n')
        }
        synchronized(lock) {
            runCatching {
                target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                target.appendText(entry)
                if (target.length() > MAX_BYTES) {
                    val text = target.readText()
                    val keepFrom = text.indexOf('\n', text.length / 2).takeIf { it >= 0 } ?: (text.length / 2)
                    target.writeText("… older entries removed …\n" + text.substring(keepFrom + 1))
                }
            }
        }
    }
}
