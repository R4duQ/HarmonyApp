package com.harmony.data.analysis.discogs

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.harmony.domain.analysis.repository.SemanticVectorStore
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Thread-safe ONNX Runtime runner for Essentia's `discogs-effnet-bsdynamic-1.onnx`.
 * Reuses a single [OrtSession] for the active model file so batch indexing stays fast.
 */
@Singleton
class DiscogsEffNetRunner @Inject constructor() {

    data class DiscogsInferenceResult(
        val embedding: FloatArray,
        val topStyles: List<String>,
        val moodScores: FloatArray,
    )

    private val lock = Any()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var loadedModelPath: String? = null

    /** Opens [modelPath] and verifies the expected input and output tensor names exist. */
    fun validateModel(modelPath: String): Boolean = synchronized(lock) {
        runCatching {
            val ortEnv = environment()
            ortEnv.createSession(modelPath, createOptions()).use { candidate ->
                val inputsOk = INPUT_NAME in candidate.inputNames
                val outputsOk = OUTPUT_PREDICTIONS in candidate.outputNames &&
                    OUTPUT_EMBEDDINGS in candidate.outputNames
                inputsOk && outputsOk
            }
        }.getOrDefault(false)
    }

    /** Runs inference over `[numPatches, 128, 96]` log-mel patches and mean-pools across patches. */
    fun infer(modelPath: String, patches: DiscogsMelExtractor.MelPatches): DiscogsInferenceResult? =
        synchronized(lock) {
            if (patches.numPatches <= 0) return null
            val ortEnv = environment()
            val activeSession = ensureSession(ortEnv, modelPath)
            val shape = longArrayOf(
                patches.numPatches.toLong(),
                DiscogsMelExtractor.PATCH_FRAMES.toLong(),
                DiscogsMelExtractor.MEL_BANDS.toLong(),
            )
            OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(patches.data), shape).use { inputTensor ->
                activeSession.run(mapOf(INPUT_NAME to inputTensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val predBatch = result.get(OUTPUT_PREDICTIONS).orElse(null)?.value as? Array<FloatArray>
                        ?: return null
                    @Suppress("UNCHECKED_CAST")
                    val embBatch = result.get(OUTPUT_EMBEDDINGS).orElse(null)?.value as? Array<FloatArray>
                        ?: return null

                    val numPreds = predBatch.size
                    val numEmbs = embBatch.size
                    if (numPreds == 0 || numEmbs == 0) return null

                    val classCount = predBatch[0].size
                    val avgProbs = FloatArray(classCount)
                    for (row in predBatch) {
                        for (c in 0 until minOf(classCount, row.size)) {
                            val v = row[c]
                            if (v.isFinite()) avgProbs[c] += v
                        }
                    }
                    val invPred = 1f / numPreds
                    for (c in avgProbs.indices) avgProbs[c] *= invPred

                    val embDims = SemanticVectorStore.EMBEDDING_DIMS
                    val avgEmb = FloatArray(embDims)
                    for (row in embBatch) {
                        for (d in 0 until minOf(embDims, row.size)) {
                            val v = row[d]
                            if (v.isFinite()) avgEmb[d] += v
                        }
                    }
                    var normSq = 0.0
                    for (d in avgEmb.indices) {
                        avgEmb[d] /= numEmbs
                        val v = avgEmb[d].toDouble()
                        normSq += v * v
                    }
                    if (normSq <= 1e-12) return null
                    val invNorm = (1.0 / sqrt(normSq)).toFloat()
                    for (d in avgEmb.indices) avgEmb[d] *= invNorm

                    DiscogsInferenceResult(
                        embedding = avgEmb,
                        topStyles = DiscogsStyleTaxonomy.topStyleLabels(avgProbs),
                        moodScores = DiscogsStyleTaxonomy.deriveMoodScores(avgProbs),
                    )
                }
            }
        }

    fun closeSession() = synchronized(lock) {
        runCatching { session?.close() }
        session = null
        loadedModelPath = null
    }

    private fun environment(): OrtEnvironment = env ?: OrtEnvironment.getEnvironment().also {
        it.setTelemetry(false)
        env = it
    }

    private fun ensureSession(ortEnv: OrtEnvironment, modelPath: String): OrtSession {
        val existing = session
        if (existing != null && loadedModelPath == modelPath) return existing
        runCatching { existing?.close() }
        val created = ortEnv.createSession(modelPath, createOptions())
        session = created
        loadedModelPath = modelPath
        return created
    }

    private fun createOptions(): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(2)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }

    companion object {
        const val INPUT_NAME = "melspectrogram"
        const val OUTPUT_PREDICTIONS = "activations"
        const val OUTPUT_EMBEDDINGS = "embeddings"
    }
}
