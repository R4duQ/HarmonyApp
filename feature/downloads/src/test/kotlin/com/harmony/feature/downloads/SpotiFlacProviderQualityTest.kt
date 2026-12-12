package com.harmony.feature.downloads

import org.junit.Assert.*
import org.junit.Test

class SpotiFlacProviderQualityTest {
    private val hiRes = SpotiFlacOutputFormat.FLAC_HI_RES_96
    // Official extension manifest shapes inspected 2026-09-13. Order matters:
    // Go 4.9.5 replaces unrecognized tokens with the first advertised option.
    private val tidal = listOf(
        SpotiFlacQualityOption("DOLBY_ATMOS", "spatial"),
        SpotiFlacQualityOption("HI_RES_LOSSLESS", "lossless"),
        SpotiFlacQualityOption("LOSSLESS", "lossless"),
        SpotiFlacQualityOption("HIGH", "lossy"),
        SpotiFlacQualityOption("LOW", "lossy"),
    )
    private val qobuz = listOf("HI_RES_LOSSLESS", "HI_RES", "LOSSLESS").map { SpotiFlacQualityOption(it, "lossless") }
    private val amazon = listOf(
        SpotiFlacQualityOption("best", "lossless"), SpotiFlacQualityOption("opus", "lossy"),
        SpotiFlacQualityOption("eac3", "spatial"), SpotiFlacQualityOption("ac4", "spatial"),
    )

    @Test fun tidalHiResDoesNotTriggerTheNativeAtmosFallback() {
        fun nativeRouter(requested: String) = tidal.firstOrNull { it.id == requested }?.id ?: tidal.first().id
        assertEquals("DOLBY_ATMOS", nativeRouter("HI_RES")) // Previous request reproduced.
        val selected = requireNotNull(SpotiFlacProviderQuality.select("tidal-web", hiRes, tidal))
        assertEquals("HI_RES_LOSSLESS", selected)
        assertEquals("HI_RES_LOSSLESS", nativeRouter(selected))
    }

    @Test fun qobuzPrefersIts96kHzTier() {
        assertEquals("HI_RES", SpotiFlacProviderQuality.select("qobuz-web", hiRes, qobuz))
    }

    @Test fun amazonUsesItsOwnBestLosslessToken() {
        assertEquals("best", SpotiFlacProviderQuality.select("amazon", hiRes, amazon))
    }

    @Test fun cdOnlyProvidersStillReturnAPlayableNativeSource() {
        assertEquals("LOSSLESS", SpotiFlacProviderQuality.select("deezer", hiRes, listOf(SpotiFlacQualityOption("LOSSLESS"))))
        assertEquals("LOSSLESS", SpotiFlacProviderQuality.select("tidal-web", hiRes, listOf(SpotiFlacQualityOption("LOSSLESS"))))
    }

    @Test fun cdAndMp3KeepRequestingStandardLossless() {
        for (format in listOf(SpotiFlacOutputFormat.FLAC_LOSSLESS, SpotiFlacOutputFormat.MP3_320)) {
            assertEquals("LOSSLESS", SpotiFlacProviderQuality.select("tidal-web", format, tidal))
            assertEquals("LOSSLESS", SpotiFlacProviderQuality.select("qobuz-web", format, qobuz))
            assertEquals("best", SpotiFlacProviderQuality.select("amazon", format, amazon))
        }
    }

    @Test fun deezerFlacWithoutKindIsAnExplicitLosslessOption() {
        val options = listOf(SpotiFlacQualityOption("flac"))
        for (format in SpotiFlacOutputFormat.entries) {
            assertEquals("flac", SpotiFlacProviderQuality.select("deezer", format, options))
        }
        assertNull(SpotiFlacProviderQuality.select("deezer", hiRes, listOf(SpotiFlacQualityOption("flac", "lossy"))))
    }

    @Test fun legacyManifestsUseProviderSpecificLosslessDefaults() {
        assertEquals("HI_RES_LOSSLESS", SpotiFlacProviderQuality.select("tidal-web", hiRes, null))
        assertEquals("HI_RES", SpotiFlacProviderQuality.select("qobuz-web", hiRes, emptyList()))
        assertEquals("best", SpotiFlacProviderQuality.select("amazon", hiRes, null))
        assertEquals("LOSSLESS", SpotiFlacProviderQuality.select("deezer", hiRes, null))
    }

    @Test fun neverSelectsFirstSpatialOrLossyOptionWithoutALosslessCapability() {
        assertNull(SpotiFlacProviderQuality.select("tidal-web", hiRes, listOf(tidal.first(), tidal.last())))
        assertNull(SpotiFlacProviderQuality.select("amazon", hiRes, amazon.drop(1)))
        assertNull(SpotiFlacProviderQuality.select("new-provider", hiRes, null))
    }

    @Test fun availableCapabilitiesOverrideKnownProviderDefaults() {
        val changed = listOf(SpotiFlacQualityOption("DOLBY_ATMOS", "spatial"), SpotiFlacQualityOption("HI_RES", "lossless"))
        assertEquals("HI_RES", SpotiFlacProviderQuality.select("tidal-web", hiRes, changed))
        assertEquals("HI_RES_LOSSLESS", SpotiFlacProviderQuality.select("qobuz-web", hiRes, qobuz.take(1)))
    }

    @Test fun handlesMissingKindAndPreservesTheProvidersExactToken() {
        assertEquals("hi_res_lossless", SpotiFlacProviderQuality.select("tidal-web", hiRes, listOf(
            SpotiFlacQualityOption("DOLBY_ATMOS"), SpotiFlacQualityOption("hi_res_lossless"),
        )))
    }

    @Test fun explicitlyNonLosslessOptionsAreExcludedEvenWithKnownNames() {
        assertNull(SpotiFlacProviderQuality.select("tidal-web", hiRes, listOf(SpotiFlacQualityOption("HI_RES_LOSSLESS", "spatial"))))
    }

    // -- A song's Dolby version --------------------------------------------------

    private val anyDolby: (com.harmony.domain.library.dolby.DolbyCodec) -> Boolean = { true }

    @Test fun dolbyAsksTidalForAtmosAndAmazonForDolbyDigitalPlus() {
        assertEquals(listOf("DOLBY_ATMOS"), SpotiFlacProviderQuality.selectDolby("tidal-web", tidal, anyDolby))
        // Amazon: Dolby Digital Plus first, then AC-4.
        assertEquals(listOf("eac3", "ac4"), SpotiFlacProviderQuality.selectDolby("amazon", amazon, anyDolby))
    }

    @Test fun amazonsAc4OnlyOnAPhoneThatDecodesAc4() {
        val ac4Only: (com.harmony.domain.library.dolby.DolbyCodec) -> Boolean = { it == com.harmony.domain.library.dolby.DolbyCodec.AC4 }
        assertEquals(listOf("ac4"), SpotiFlacProviderQuality.selectDolby("amazon", amazon, ac4Only))
        val eac3Only: (com.harmony.domain.library.dolby.DolbyCodec) -> Boolean = { it != com.harmony.domain.library.dolby.DolbyCodec.AC4 }
        assertEquals(listOf("eac3"), SpotiFlacProviderQuality.selectDolby("amazon", amazon, eac3Only))
        assertEquals(listOf("ac4"), SpotiFlacProviderQuality.selectDolby("amazon", amazon.filterNot { it.id == "eac3" }, anyDolby))
    }

    @Test fun atmosOnlyAsksAmazonForAc4First() {
        assertEquals(listOf("ac4", "eac3"), SpotiFlacProviderQuality.selectDolby("amazon", amazon, anyDolby, atmosOnly = true))
        assertEquals(listOf("DOLBY_ATMOS"), SpotiFlacProviderQuality.selectDolby("tidal-web", tidal, anyDolby, atmosOnly = true))
        // Without an AC-4 decoder, only Dolby Digital Plus that may carry Atmos objects.
        val noAc4: (com.harmony.domain.library.dolby.DolbyCodec) -> Boolean = { it != com.harmony.domain.library.dolby.DolbyCodec.AC4 }
        assertEquals(listOf("eac3"), SpotiFlacProviderQuality.selectDolby("amazon", amazon, noAc4, atmosOnly = true))
    }

    @Test fun dolbyOnlyWhenThePhoneHasTheDecoder() {
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("tidal-web", tidal, canDecode = { false }))
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("amazon", amazon, canDecode = { false }))
    }

    @Test fun dolbyNeverFromSourcesWithoutIt() {
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("qobuz-web", qobuz, anyDolby))
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("deezer", listOf(SpotiFlacQualityOption("LOSSLESS", "lossless")), anyDolby))
        // A package that stopped offering it.
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("tidal-web", tidal.drop(1), anyDolby))
        assertEquals(emptyList<String>(), SpotiFlacProviderQuality.selectDolby("tidal-web", null, anyDolby))
    }

    @Test fun aSongsOwnDownloadStillNeverGetsAtmos() {
        for (format in SpotiFlacOutputFormat.entries) {
            assertNotEquals("DOLBY_ATMOS", SpotiFlacProviderQuality.select("tidal-web", format, tidal))
            assertNotEquals("eac3", SpotiFlacProviderQuality.select("amazon", format, amazon))
        }
    }
}
