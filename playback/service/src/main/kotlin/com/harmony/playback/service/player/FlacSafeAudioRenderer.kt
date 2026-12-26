package com.harmony.playback.service.player

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * Asks for a 16-bit FLAC's samples as 16-bit. Media3 asks every decoder for
 * float when the sink plays it; Samsung's (c2.sec.flac.decoder) then says float
 * and still writes 16-bit samples, which play as full-scale noise at double
 * speed. Nothing is lost: the equalizer takes 16-bit and works in float.
 */
@UnstableApi
internal class FlacSafeAudioRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    codecSelector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    audioSink: AudioSink,
) : MediaCodecAudioRenderer(
    context, codecAdapterFactory, codecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink,
) {
    public override fun getMediaFormat(
        format: Format,
        codecMimeType: String,
        codecMaxInputSize: Int,
        codecOperatingRate: Float,
    ): MediaFormat = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate).apply {
        if (is16BitFlac(format)) setInteger(MediaFormat.KEY_PCM_ENCODING, C.ENCODING_PCM_16BIT)
    }

    companion object {
        /** The FLAC extractor reads the file's own bit depth into [Format.pcmEncoding]. */
        fun is16BitFlac(format: Format): Boolean =
            format.sampleMimeType == MimeTypes.AUDIO_FLAC && format.pcmEncoding == C.ENCODING_PCM_16BIT
    }
}
