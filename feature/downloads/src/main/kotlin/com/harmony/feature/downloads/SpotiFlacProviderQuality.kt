package com.harmony.feature.downloads

import com.harmony.domain.library.dolby.DolbyCodec

/** Only the public capability fields from an installed extension's manifest. */
internal data class SpotiFlacQualityOption(val id: String, val kind: String = "")

internal object SpotiFlacProviderQuality {
    /**
     * Go 4.9.5 substitutes the manifest's FIRST option for an unknown token.
     * That can be Atmos, so a generic HI_RES token must never reach every provider.
     */
    fun select(
        providerId: String,
        format: SpotiFlacOutputFormat,
        advertised: List<SpotiFlacQualityOption>?,
    ): String? {
        val options = advertised?.takeIf { it.isNotEmpty() } ?: legacyOptions(providerId)
        val lossless = options.filter { option ->
            // Deezer advertises a single "flac" option without a kind.
            val knownLossless = option.id.uppercase() in setOf("FLAC", "LOSSLESS", "HI_RES", "HI_RES_LOSSLESS", "BEST")
            val safeKind = option.kind.isBlank() || option.kind.equals("lossless", ignoreCase = true)
            safeKind && (knownLossless || option.kind.equals("lossless", ignoreCase = true))
        }
        val preferences = when {
            format != SpotiFlacOutputFormat.FLAC_HI_RES_96 -> listOf("LOSSLESS", "HI_RES", "HI_RES_LOSSLESS", "BEST")
            providerId == "qobuz-web" -> listOf("HI_RES", "HI_RES_LOSSLESS", "BEST", "LOSSLESS")
            else -> listOf("HI_RES_LOSSLESS", "HI_RES", "BEST", "LOSSLESS")
        }
        return preferences.firstNotNullOfOrNull { preferred ->
            lossless.firstOrNull { it.id.equals(preferred, ignoreCase = true) }?.id
        } ?: lossless.firstOrNull()?.id
    }

    private fun legacyOptions(providerId: String): List<SpotiFlacQualityOption> = when (providerId) {
        "tidal-web" -> listOf("HI_RES_LOSSLESS", "LOSSLESS")
        "qobuz-web" -> listOf("HI_RES", "HI_RES_LOSSLESS", "LOSSLESS")
        "amazon" -> listOf("best")
        "deezer" -> listOf("LOSSLESS")
        else -> emptyList()
    }.map { SpotiFlacQualityOption(it, "lossless") }

    /**
     * The qualities that ask [providerId] for the song's Dolby version, in the
     * order to try them, or none when it has none this phone can play. Tidal's
     * Atmos is Dolby Digital Plus with Atmos objects. Amazon has Dolby Digital
     * Plus ("eac3", checked by decoding it in full) and AC-4 ("ac4", which no
     * FFmpeg decodes, so Harmony decrypts it itself and checks every frame:
     * Mp4Cenc, Ac4FrameCheck); its AC-4 is asked for only when Dolby Digital
     * Plus is not there or not kept.
     *
     * [atmosOnly] (Downloads' Dolby Atmos mode) asks Amazon for AC-4 first, its
     * Atmos; its Dolby Digital Plus comes second and is kept only when the file
     * carries Atmos objects.
     */
    fun selectDolby(
        providerId: String,
        advertised: List<SpotiFlacQualityOption>?,
        canDecode: (DolbyCodec) -> Boolean,
        atmosOnly: Boolean = false,
    ): List<String> {
        // Accept options marked "spatial" or without a kind field (never explicitly lossless/lossy).
        val spatial = advertised.orEmpty().filter {
            it.kind.isBlank() || it.kind.equals("spatial", ignoreCase = true)
        }
        fun offered(id: String, codec: DolbyCodec) =
            spatial.firstOrNull { it.id.equals(id, ignoreCase = true) }?.id?.takeIf { canDecode(codec) }
        return when (providerId) {
            "tidal-web" -> listOfNotNull(offered("DOLBY_ATMOS", DolbyCodec.EAC3_JOC))
            "amazon" -> if (atmosOnly) {
                listOfNotNull(offered("ac4", DolbyCodec.AC4), offered("eac3", DolbyCodec.EAC3_JOC))
            } else {
                listOfNotNull(offered("eac3", DolbyCodec.EAC3), offered("ac4", DolbyCodec.AC4))
            }
            else -> emptyList()
        }
    }
}
