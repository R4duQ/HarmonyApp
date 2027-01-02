package com.harmony.feature.downloads

import android.content.Context
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Starts the APK's CPython launcher with the private, versioned standard library it expects. */
internal class BundledMixPython(private val context: Context) {
    private data class Runtime(val python: File, val ffmpeg: File, val modules: File, val libraries: File)
    private var runtime: Runtime? = null

    fun start(work: File, input: File, output: File, bitrate: Int, durationMs: Long, background: Boolean): Process {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val ready = prepare(nativeDir)
        val script = File(work, "phone_mix.py")
        context.assets.open("online_mix/phone_mix.py").use { asset ->
            script.outputStream().use { asset.copyTo(it) }
        }
        return ProcessBuilder(
            ready.python.path, "-s", "-B", script.path, ready.ffmpeg.path,
            input.path, output.path, bitrate.toString(), durationMs.toString(), if (background) "1" else "0",
        ).directory(work).redirectErrorStream(true).redirectOutput(File(work, "encoder.log")).apply {
            SpotiFlacFfmpegEnvironment.configure(
                environment(), ready.libraries, nativeDir, work, FfmpegEnvironmentProfile.ISOLATED,
            )
            val variables = environment()
            val ffmpegLibraries = variables.getValue("LD_LIBRARY_PATH")
            variables["HARMONY_FFMPEG_LD"] = ffmpegLibraries
            variables["LD_LIBRARY_PATH"] = File(ready.libraries, "python/usr/lib").path + ":" + ffmpegLibraries
            environment()["PYTHONHOME"] = ready.modules.path
        }.start()
    }

    @Synchronized
    private fun prepare(nativeDir: File): Runtime {
        runtime?.let { return it }
        val python = File(nativeDir, "libpython.so")
        val ffmpeg = File(nativeDir, "libffmpeg.so").takeIf(File::isFile) ?: File(nativeDir, "libffmpeg.bin.so")
        check(python.canExecute() && ffmpeg.canExecute() && File(nativeDir, "libc++_shared.so").isFile) {
            "The embedded audio executables are missing"
        }
        val libraries = SpotiFlacFfmpegRuntime.prepare(
            nativeDir, File(context.noBackupFilesDir, "spotiflac/ffmpeg-libraries-v1"),
        )
        val modules = File(context.noBackupFilesDir, "online-mix-python/${libraries.name}")
        val marker = File(modules, ".ready")
        if (!marker.isFile || !File(modules, "lib/python3.12/encodings/__init__.py").isFile) {
            val staging = File(modules.parentFile, ".prepare-${UUID.randomUUID()}")
            try {
                extractModules(File(nativeDir, "libpython.zip.so"), staging)
                File(staging, ".ready").writeText("1")
                if (modules.exists()) check(modules.deleteRecursively())
                check(staging.renameTo(modules))
            } finally {
                staging.deleteRecursively()
            }
        }
        return Runtime(python, ffmpeg, modules, libraries).also { runtime = it }
    }

    private fun extractModules(archive: File, staging: File) {
        ZipFile(archive).use { zip ->
            var total = 0L
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || !entry.name.startsWith("usr/lib/python3.12/")) continue
                val relative = entry.name.removePrefix("usr/")
                check(relative.split('/').none { it.isBlank() || it == "." || it == ".." || '\\' in it || ':' in it })
                val file = File(staging, relative)
                val size = entry.size
                check(size in 0..MAX_MODULE_BYTES && total <= MAX_MODULE_BYTES - size)
                check(file.parentFile!!.mkdirs() || file.parentFile!!.isDirectory)
                check(file.createNewFile())
                zip.getInputStream(entry).use { input ->
                    check(file.outputStream().use { output -> input.copyTo(output) } == size)
                }
                total += size
            }
        }
        check(File(staging, "lib/python3.12/encodings/__init__.py").isFile)
    }

    private companion object {
        const val MAX_MODULE_BYTES = 64L * 1024 * 1024
    }
}
