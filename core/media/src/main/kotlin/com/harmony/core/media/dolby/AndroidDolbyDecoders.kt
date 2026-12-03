package com.harmony.core.media.dolby

import android.media.MediaCodecList
import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyDecoders
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks the phone which Dolby decoders it has. Android itself ships none: they
 * come with the phone (most Samsung, Xiaomi, OnePlus, Motorola, Sony phones
 * have Dolby Digital Plus; Atmos objects need its JOC decoder, which those
 * usually include). Pixel phones have none, so there every song plays from
 * its FLAC.
 *
 * An E-AC-3 decoder without JOC still plays an Atmos (E-AC-3 JOC) file: the
 * stream carries a 5.1 bed that any E-AC-3 decoder reads, which is how Media3
 * plays it too. AC-4 needs its own decoder.
 */
@Singleton
class AndroidDolbyDecoders @Inject constructor() : DolbyDecoders {

    private val supported: Set<String> by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .filterNot { it.isEncoder }
                .flatMap { it.supportedTypes.map(String::lowercase) }
                .filter { it in DOLBY_TYPES }
                .toSet()
        }.getOrDefault(emptySet())
    }

    override fun canDecode(codec: DolbyCodec): Boolean = codec.decoderMimeTypes.any { it in supported }

    private companion object {
        val DOLBY_TYPES = DolbyCodec.entries.flatMap { it.decoderMimeTypes }.toSet()
    }
}
