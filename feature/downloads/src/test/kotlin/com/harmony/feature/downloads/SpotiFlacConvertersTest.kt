package com.harmony.feature.downloads

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotiFlacConvertersTest {
    private val dir: File = Files.createTempDirectory("native").toFile()

    @After fun tearDown() { dir.deleteRecursively() }

    private fun lib(name: String, bytes: Int = 8) = File(dir, name).apply { writeBytes(ByteArray(bytes)) }

    @Test
    fun harmonysOwnConverterIsFoundByItsName() {
        val converter = lib(SpotiFlacConverters.HARMONY_CONVERTER)
        assertEquals(converter, SpotiFlacConverters.harmonyConverter(dir))
    }

    @Test
    fun aMissingOrEmptyConverterIsNotOffered() {
        assertNull(SpotiFlacConverters.harmonyConverter(dir))
        lib(SpotiFlacConverters.HARMONY_CONVERTER, bytes = 0)
        assertNull("an empty file would fail to start every conversion", SpotiFlacConverters.harmonyConverter(dir))
        assertNull(SpotiFlacConverters.ytdlpFfmpeg(dir))
    }

    @Test
    fun ytdlpsFfmpegIsFoundUnderEitherName() {
        val bin = lib("libffmpeg.bin.so")
        assertEquals(bin, SpotiFlacConverters.ytdlpFfmpeg(dir))
        val so = lib("libffmpeg.so")
        assertEquals("libffmpeg.so is preferred as before", so, SpotiFlacConverters.ytdlpFfmpeg(dir))
    }
}
