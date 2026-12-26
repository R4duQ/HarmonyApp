package com.harmony.data.analysis.discogs

import com.harmony.core.model.MoodFilter
import com.harmony.domain.analysis.repository.SemanticVectorStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class DiscogsEffNetPipelineTest {

    private fun sineWave(freqHz: Double, sampleRate: Int, seconds: Double, amp: Float = 0.5f): FloatArray {
        val n = (sampleRate * seconds).toInt()
        return FloatArray(n) { i -> (amp * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat() }
    }

    private fun peakMelBand(patches: DiscogsMelExtractor.MelPatches): Int {
        val sum = FloatArray(DiscogsMelExtractor.MEL_BANDS)
        for (frame in 0 until DiscogsMelExtractor.PATCH_FRAMES) {
            val base = frame * DiscogsMelExtractor.MEL_BANDS
            for (b in 0 until DiscogsMelExtractor.MEL_BANDS) sum[b] += patches.data[base + b]
        }
        var best = 0
        for (b in 1 until sum.size) if (sum[b] > sum[best]) best = b
        return best
    }

    @Test
    fun melExtractorResamplesAndProducesValidEssentiaPatches() {
        val ex44 = DiscogsMelExtractor(44_100)
        val low = sineWave(440.0, 44_100, 5.0)
        ex44.process(low, low.size)
        val lowPatches = ex44.finish()
        assertNotNull(lowPatches)
        lowPatches!!
        assertEquals(lowPatches.numPatches * 128 * 96, lowPatches.data.size)
        assertTrue(lowPatches.data.all { it.isFinite() && it >= 0f })

        val ex48 = DiscogsMelExtractor(48_000)
        val high = sineWave(4000.0, 48_000, 5.0)
        ex48.process(high, high.size)
        val highPatches = ex48.finish()
        assertNotNull(highPatches)
        highPatches!!
        assertEquals(highPatches.numPatches * 128 * 96, highPatches.data.size)
        assertTrue(highPatches.data.all { it.isFinite() && it >= 0f })

        val lowBand = peakMelBand(lowPatches)
        val highBand = peakMelBand(highPatches)
        assertTrue("Expected 440 Hz peak band ($lowBand) < 4000 Hz peak band ($highBand)", lowBand < highBand)

        // Short audio returns null.
        val tooShort = DiscogsMelExtractor(16_000)
        val shortPcm = sineWave(440.0, 16_000, 1.0)
        tooShort.process(shortPcm, shortPcm.size)
        assertNull(tooShort.finish())

        // Silence returns null.
        val silent = DiscogsMelExtractor(16_000)
        val zeros = FloatArray(16_000 * 4)
        silent.process(zeros, zeros.size)
        assertNull(silent.finish())
    }

    @Test
    fun taxonomyCovers400ClassesAndMapsMoodsAccurately() {
        assertEquals(400, DiscogsStyleTaxonomy.CLASSES.size)

        fun probsFor(needle: String): FloatArray {
            val idx = DiscogsStyleTaxonomy.CLASSES.indexOfFirst { it.equals(needle, ignoreCase = true) }
            assertTrue("Missing class $needle", idx >= 0)
            return FloatArray(400).also { it[idx] = 0.9f }
        }

        val ambientMoods = DiscogsStyleTaxonomy.deriveMoodScores(probsFor("Electronic---Ambient"))
        assertEquals(MoodFilter.entries.size, ambientMoods.size)
        assertTrue(ambientMoods[MoodFilter.CALM.ordinal] > 0.7f)
        assertTrue(ambientMoods[MoodFilter.RELAXING.ordinal] > 0.7f)
        assertTrue(ambientMoods[MoodFilter.AGGRESSIVE.ordinal] < 0.05f)

        val thrashMoods = DiscogsStyleTaxonomy.deriveMoodScores(probsFor("Rock---Thrash"))
        assertTrue(thrashMoods[MoodFilter.AGGRESSIVE.ordinal] > 0.7f)
        assertTrue(thrashMoods[MoodFilter.WORKOUT.ordinal] > 0.7f)

        val discoMoods = DiscogsStyleTaxonomy.deriveMoodScores(probsFor("Electronic---Disco"))
        assertTrue(discoMoods[MoodFilter.PARTY.ordinal] > 0.7f)
        assertTrue(discoMoods[MoodFilter.HAPPY.ordinal] > 0.7f)

        val darkMoods = DiscogsStyleTaxonomy.deriveMoodScores(probsFor("Electronic---Dark Ambient"))
        assertTrue(darkMoods[MoodFilter.DARK.ordinal] > 0.7f)

        val labels = DiscogsStyleTaxonomy.topStyleLabels(probsFor("Electronic---Deep House"))
        assertEquals(listOf("Deep House"), labels)
    }

    @Test
    fun realOnnxModelRunsEndToEndWhenProvided() {
        val modelPath = System.getProperty("harmony.discogs.model")
            ?: System.getenv("HARMONY_DISCOGS_MODEL")
        assumeTrue(
            "Pass -Dharmony.discogs.model=/path/to/discogs-effnet-bsdynamic-1.onnx to run live ONNX test",
            !modelPath.isNullOrBlank() && File(modelPath).isFile,
        )

        val runner = DiscogsEffNetRunner()
        try {
            assertTrue("Model validation failed for $modelPath", runner.validateModel(modelPath!!))

            // Signal A: calm slow low-frequency pad.
            val pad = FloatArray(44_100 * 6) { i ->
                val t = i / 44_100.0
                (0.35 * sin(2.0 * PI * 110.0 * t) + 0.20 * sin(2.0 * PI * 165.0 * t) + 0.10 * sin(2.0 * PI * 220.0 * t)).toFloat()
            }
            val exA = DiscogsMelExtractor(44_100).also { it.process(pad, pad.size) }
            val patchesA = exA.finish()!!

            // Signal B: fast percussive noisy beat.
            val rng = Random(42)
            val beat = FloatArray(44_100 * 6) { i ->
                val t = i / 44_100.0
                val env = if ((i % 11_025) < 1_800) 1.0 else 0.15
                val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.45
                val kick = sin(2.0 * PI * 65.0 * t) * 0.5
                ((noise + kick) * env).toFloat()
            }
            val exB = DiscogsMelExtractor(44_100).also { it.process(beat, beat.size) }
            val patchesB = exB.finish()!!

            val resA = runner.infer(modelPath, patchesA)
            val resB = runner.infer(modelPath, patchesB)
            assertNotNull(resA)
            assertNotNull(resB)
            resA!!; resB!!

            assertEquals(SemanticVectorStore.EMBEDDING_DIMS, resA.embedding.size)
            assertEquals(SemanticVectorStore.EMBEDDING_DIMS, resB.embedding.size)
            assertEquals(SemanticVectorStore.MOOD_COUNT, resA.moodScores.size)
            assertTrue("Expected non-empty top styles for signal A", resA.topStyles.isNotEmpty())

            val normA = sqrt(resA.embedding.sumOf { (it * it).toDouble() })
            val normB = sqrt(resB.embedding.sumOf { (it * it).toDouble() })
            assertEquals(1.0, normA, 0.01)
            assertEquals(1.0, normB, 0.01)

            var cosine = 0.0
            for (d in resA.embedding.indices) cosine += resA.embedding[d] * resB.embedding[d]
            println("Live Discogs-EffNet test: stylesA=${resA.topStyles}, stylesB=${resB.topStyles}, cosine=${"%.4f".format(cosine)}")
            assertTrue("Contrasting signals should produce distinct embeddings (cosine=$cosine)", cosine < 0.99)
        } finally {
            runner.closeSession()
        }
    }
}
