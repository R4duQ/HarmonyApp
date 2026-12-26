package com.harmony.playback.service.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.FlacStreamMetadata
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlacSafeAudioRendererTest {
    /** The format Media3's extractor makes of a FLAC's header. */
    private fun flac(bits: Int): Format =
        FlacStreamMetadata(4608, 4608, 843, 13_388, 44_100, 2, bits, 7_807_511, ArrayList(), ArrayList())
            .getFormat(ByteArray(42), null)

    @Test fun a16BitFlacIsNotAskedForAsFloat() = assertTrue(FlacSafeAudioRenderer.is16BitFlac(flac(16)))

    @Test fun a24BitFlacKeepsItsDepth() = assertFalse(FlacSafeAudioRenderer.is16BitFlac(flac(24)))

    @Test fun otherFormatsAreLeftAlone() = assertFalse(
        FlacSafeAudioRenderer.is16BitFlac(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setPcmEncoding(C.ENCODING_PCM_16BIT).build(),
        ),
    )
}
