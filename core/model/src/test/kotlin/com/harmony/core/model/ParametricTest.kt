package com.harmony.core.model

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParametricTest {
    private fun at(band: PeqBand, hz: Double) = Parametric.responseDb(listOf(band), hz)

    @Test
    fun eachTypeShapesTheRightSide() {
        assertEquals(6f, at(PeqBand(PeqType.PEAK, 1_000f, 6f, 1f), 1_000.0), 0.01f)
        assertEquals(6f, at(PeqBand(PeqType.LOW_SHELF, 200f, 6f, 0.7f), 20.0), 0.1f)
        assertEquals(0f, at(PeqBand(PeqType.LOW_SHELF, 200f, 6f, 0.7f), 10_000.0), 0.1f)
        assertEquals(-6f, at(PeqBand(PeqType.HIGH_SHELF, 2_000f, -6f, 0.7f), 18_000.0), 0.1f)
        val butterworth = (1 / sqrt(2.0)).toFloat()
        val highPass = PeqBand(PeqType.HIGH_PASS, 100f, q = butterworth)
        assertEquals(-3.01f, at(highPass, 100.0), 0.02f)
        assertEquals(-24.1f, at(highPass, 25.0), 0.2f) // 12 dB per octave
        assertEquals(0f, at(highPass, 5_000.0), 0.05f)
        val lowPass = PeqBand(PeqType.LOW_PASS, 5_000f, q = butterworth)
        assertEquals(-3.01f, at(lowPass, 5_000.0), 0.02f)
        assertEquals(0f, at(lowPass, 100.0), 0.05f)
    }

    @Test
    fun theAutomaticPreampAnswersTheHighestPoint() {
        val narrow = ProEq(bands = listOf(PeqBand(PeqType.PEAK, 1_037f, 9f, 12f)))
        assertEquals(-9f, narrow.effectivePreampDb, 0.02f)
        assertEquals(0f, ProEq(bands = listOf(PeqBand(gainDb = -5f))).effectivePreampDb, 0f)
        assertEquals(0f, ProEq().effectivePreampDb, 0f)
    }

    @Test
    fun settingsComeBackAsSavedAndDamageIsContained() {
        val pro = ProEq(true, listOf(PeqBand(PeqType.LOW_SHELF, 105.5f, -2.3f, 0.7f, false), PeqBand(PeqType.LOW_PASS)), false, -4.5f)
        assertEquals(pro, ProEq.decode(pro.encode()))
        assertEquals(ProEq(), ProEq.decode(ProEq().encode()))
        assertEquals(ProEq(), ProEq.decode(null))
        assertEquals(ProEq(), ProEq.decode("junk"))
        val odd = ProEq.decode("true,true,NaN|PEAK,99999,50,0,true|WHAT,1,1,1,true|PEAK,x,1,1,true")
        assertEquals(ProEq(true, listOf(PeqBand(PeqType.PEAK, 20_000f, 12f, 0.1f))), odd)
    }

    @Test
    fun readsEqualizerApoFilters() {
        val read = EqImport.parse(
            "\uFEFFPreamp: -6.1 dB\r\n# Filter 9: ON PK Fc 9 Hz Gain 9 dB Q 9\r\n" +
                "Filter 1: ON PK Fc 105 Hz Gain -2.3 dB Q 1.4\r\n" +
                "Filter 2: OFF LSC Fc 63,5 Hz Gain +3,0 dB Q 0,70\r\n" +
                "Filter  3: ON  HSC  Fc  1,234 Hz  Gain  \u22122.0 dB\r\n" +
                "Filter 4: ON HP Fc 30 Hz\r\nFilter: ON LPQ Fc 18000 Hz Q 0.5\r\n" +
                "Filter 6: ON None\r\nFilter 7: ON NO Fc 50 Hz\r\nFilter 8: ON PK Fc 80 Hz Gain 2 dB BW Oct 0.5\r\n",
        )!!
        assertEquals(
            listOf(
                PeqBand(PeqType.PEAK, 105f, -2.3f, 1.4f),
                PeqBand(PeqType.LOW_SHELF, 63.5f, 3f, 0.7f, on = false),
                PeqBand(PeqType.HIGH_SHELF, 1_234f, -2f, 0.71f),
                PeqBand(PeqType.HIGH_PASS, 30f, 0f, 0.71f),
                PeqBand(PeqType.LOW_PASS, 18_000f, 0f, 0.5f),
            ),
            read.bands,
        )
        assertEquals(-6.1f, read.preampDb!!, 0f)
        assertEquals(2, read.skipped)
        assertEquals(read.bands.map { it.type }, EqImport.parse(EqImport.export(read.bands, -6f))!!.bands.map { it.type })
    }

    @Test
    fun extraFiltersAndTheRightChannelAreCountedNotMixedIn() {
        val twelve = (1..12).joinToString("\n") { "Filter $it: ON PK Fc ${it * 100} Hz Gain 1 dB Q 1" }
        assertEquals(10 to 2, EqImport.parse(twelve)!!.let { it.bands.size to it.skipped })
        val sides = "Channel: L\nFilter 1: ON PK Fc 100 Hz Gain 1 dB Q 1\nChannel: R\nFilter 1: ON PK Fc 200 Hz Gain 1 dB Q 1"
        assertEquals(1 to 1, EqImport.parse(sides)!!.let { it.bands.size to it.skipped })
        assertNull(EqImport.parse("hello"))
        assertNull(EqImport.parse(""))
    }

    @Test
    fun aGraphicEqCurveIsFollowedByTenBands() {
        // A curve with a known shape, 7 dB down as AutoEQ writes them.
        val real = listOf(
            PeqBand(PeqType.LOW_SHELF, 105f, 5.5f, 0.7f), PeqBand(PeqType.PEAK, 220f, -3f, 0.9f),
            PeqBand(PeqType.PEAK, 1_400f, 2.5f, 1.8f), PeqBand(PeqType.PEAK, 3_100f, -5f, 2.5f),
            PeqBand(PeqType.PEAK, 5_600f, 4f, 3.5f), PeqBand(PeqType.HIGH_SHELF, 10_000f, -4f, 0.7f),
        )
        val hz = Parametric.logGrid(127)
        val curve = Parametric.curveDb(real, hz)
        val text = "GraphicEQ: " + hz.indices.joinToString("; ") { "%.0f %.1f".format(java.util.Locale.ROOT, hz[it], curve[it] - 7f) }
        val started = System.nanoTime()
        val read = EqImport.parse(text)!!
        println("fit took ${(System.nanoTime() - started) / 1_000_000} ms, ${read.bands.size} bands")
        assertTrue(read.fitted)
        assertTrue(read.bands.size in 1..10)
        val got = Parametric.curveDb(read.bands, hz)
        val level = hz.indices.map { (curve[it] - got[it]).toDouble() }.average()
        val off = hz.indices.map { abs(curve[it] - got[it] - level) }
        println("largest miss ${off.max()} dB, mean ${off.average()} dB")
        assertTrue("largest miss ${off.max()} dB", off.max() < 1.0)
        assertTrue("mean miss ${off.average()} dB", off.average() < 0.25)
    }
}
