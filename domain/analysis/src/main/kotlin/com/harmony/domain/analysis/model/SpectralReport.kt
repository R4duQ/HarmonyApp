package com.harmony.domain.analysis.model

/**
 * The result of inspecting one file's spectrum.
 *
 * The point of this is answering a question tags can't: is this FLAC actually
 * lossless, or is it an MP3 that someone re-encoded and renamed? A lossy
 * encoder discards everything above its cutoff, and that gap survives
 * re-encoding to FLAC — the container says lossless, the audio doesn't.
 */
data class SpectralReport(
    val fileName: String,
    val mimeType: String?,
    /** Declared by the container. */
    val sampleRate: Int,
    val channelCount: Int,
    /** Bits per sample, 0 when the container doesn't say. */
    val bitDepth: Int,
    /** Average over the file, in kbps. */
    val bitrateKbps: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
    /** True when the CONTAINER claims a lossless codec. */
    val claimsLossless: Boolean,

    /**
     * Averaged magnitude spectrum, dB relative to peak, low to high.
     * Bin i covers frequency i * sampleRate / (2 * size).
     */
    val spectrum: FloatArray,
    /** Highest frequency with meaningful energy, Hz. */
    val cutoffHz: Int,
    /**
     * How abruptly energy dies at [cutoffHz], in dB across roughly 1 kHz.
     * A lossy encoder's brick-wall filter is steep; natural rolloff isn't.
     */
    val cutoffSharpnessDb: Float,
    val verdict: Verdict,
    /** Plain-language reasoning shown under the verdict. */
    val explanation: String,
) {
    enum class Verdict {
        /** Spectrum consistent with the container's lossless claim. */
        GENUINE_LOSSLESS,
        /** Lossless container, but a lossy encoder's fingerprint. */
        LIKELY_TRANSCODE,
        /** Lossy file that is what it says it is. */
        LOSSY_AS_LABELLED,
        /** Not enough signal to judge — very short, quiet, or odd content. */
        INCONCLUSIVE,
    }

    /** Frequency in Hz at the centre of spectrum bin [index]. */
    fun binToHz(index: Int): Float {
        if (spectrum.isEmpty()) return 0f
        return index * sampleRate / (2f * spectrum.size)
    }

    // FloatArray needs identity-free equals/hashCode for a data class.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectralReport) return false
        return fileName == other.fileName &&
            mimeType == other.mimeType &&
            sampleRate == other.sampleRate &&
            channelCount == other.channelCount &&
            bitDepth == other.bitDepth &&
            bitrateKbps == other.bitrateKbps &&
            durationMs == other.durationMs &&
            fileSizeBytes == other.fileSizeBytes &&
            claimsLossless == other.claimsLossless &&
            spectrum.contentEquals(other.spectrum) &&
            cutoffHz == other.cutoffHz &&
            cutoffSharpnessDb == other.cutoffSharpnessDb &&
            verdict == other.verdict &&
            explanation == other.explanation
    }

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + (mimeType?.hashCode() ?: 0)
        result = 31 * result + sampleRate
        result = 31 * result + channelCount
        result = 31 * result + bitDepth
        result = 31 * result + bitrateKbps
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + fileSizeBytes.hashCode()
        result = 31 * result + claimsLossless.hashCode()
        result = 31 * result + spectrum.contentHashCode()
        result = 31 * result + cutoffHz
        result = 31 * result + cutoffSharpnessDb.hashCode()
        result = 31 * result + verdict.hashCode()
        result = 31 * result + explanation.hashCode()
        return result
    }
}
