package com.harmony.feature.downloads

import java.io.File

/**
 * The audio converters in the app's native library folder. Harmony's own
 * (third_party/audio-converter: FLAC, ALAC and MP3 only, built for 16 KB
 * pages, nothing to unpack) comes first; yt-dlp's FFmpeg needs its libraries
 * unpacked (about 200 MiB) and is kept for what only it can do (Amazon's
 * encrypted MP4, YouTube audio) and as a fallback.
 */
internal object SpotiFlacConverters {
    const val HARMONY_CONVERTER = "libharmony_flac.so"
    private val YTDLP_FFMPEG = listOf("libffmpeg.so", "libffmpeg.bin.so")

    fun harmonyConverter(nativeDir: File): File? = runnable(File(nativeDir, HARMONY_CONVERTER))

    fun ytdlpFfmpeg(nativeDir: File): File? = YTDLP_FFMPEG.firstNotNullOfOrNull { runnable(File(nativeDir, it)) }

    private fun runnable(file: File): File? = file.takeIf { it.isFile && it.length() > 0L }
        ?.also { if (!it.canExecute()) runCatching { it.setExecutable(true, false) } }
}
