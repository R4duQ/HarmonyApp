package com.harmony.data.shuffle

import com.harmony.domain.analysis.repository.SemanticVectorStore
import com.harmony.domain.shuffle.engine.MoodProfiles
import com.harmony.domain.shuffle.model.ShuffleConfig
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure-Kotlin semantic session tracker and hybrid steering combiner for
 * Essentia Discogs-EffNet 1280-D embeddings and 11 derived mood scores.
 *
 * Mirrors the session vibe vector update math from `native/harmonyshuffle`:
 *  - Play past half: S_t = normalize(0.60 * v + 0.40 * S_t-1)
 *  - Fast skip (<20%): S_t = normalize(S_t-1 - 0.35 * v)
 *  - Manual selection: S_t = normalize(0.85 * v + 0.15 * S_t-1)
 *
 * Feeds a unified 0..1 per-track steering array into `NativeShuffleEngine` so
 * the Rust scorer combines Discogs-EffNet's genre/instrument similarity with
 * its own 24-D acoustic cosine, Markov habits, bandit, and anti-clumping
 * dithering — zero Rust ABI breakage, and 100% graceful fallback when no
 * semantic vectors are indexed.
 */
class SemanticSessionModel {
    private val embeddings = HashMap<Long, FloatArray>()
    private val moods = HashMap<Long, FloatArray>()
    private var sessionVector: FloatArray? = null

    val hasEmbeddings: Boolean get() = embeddings.isNotEmpty()
    val size: Int get() = embeddings.size

    fun replaceAll(newEmbeddings: Map<Long, FloatArray>, newMoods: Map<Long, FloatArray>) {
        embeddings.clear()
        embeddings.putAll(newEmbeddings)
        moods.clear()
        moods.putAll(newMoods)
    }

    fun put(songId: Long, embedding: FloatArray?, moodScores: FloatArray?) {
        if (embedding != null && embedding.size == DIMS) {
            embeddings[songId] = embedding
        } else {
            embeddings.remove(songId)
        }
        if (moodScores != null && moodScores.size == SemanticVectorStore.MOOD_COUNT) {
            moods[songId] = moodScores
        } else {
            moods.remove(songId)
        }
    }

    fun currentSessionVector(): FloatArray? = sessionVector?.copyOf()

    fun onTrackStarted(songId: Long) {
        val v = embeddings[songId] ?: return
        if (sessionVector == null) sessionVector = v.copyOf()
    }

    fun onPlaybackOutcome(songId: Long, fraction: Float) {
        val v = embeddings[songId] ?: return
        val prev = sessionVector
        sessionVector = when {
            prev == null && fraction >= PLAY_THRESHOLD -> v.copyOf()
            prev == null -> null
            fraction >= PLAY_THRESHOLD -> combineAndNormalize(v, PLAY_WEIGHT, prev, 1f - PLAY_WEIGHT)
            fraction < SKIP_THRESHOLD -> combineAndNormalize(prev, 1f, v, -SKIP_REPULSION)
            else -> prev
        }
    }

    fun onManualSelect(songId: Long) {
        val v = embeddings[songId] ?: return
        val prev = sessionVector
        sessionVector = if (prev == null) {
            v.copyOf()
        } else {
            combineAndNormalize(v, MANUAL_WEIGHT, prev, 1f - MANUAL_WEIGHT)
        }
    }

    fun resetSession() {
        sessionVector = null
    }

    /**
     * Computes `(scores, weight)` for `NativeShuffleEngine.setSteering(...)`.
     * When no semantic embeddings are loaded, returns the exact legacy
     * energy/mood steering behavior.
     */
    fun computeSteering(
        rowIds: LongArray,
        perceptual: Map<Long, FloatArray>,
        config: ShuffleConfig,
        currentSongId: Long?,
        mixSeedSongId: Long?,
    ): Pair<FloatArray?, Float> {
        if (rowIds.isEmpty()) return null to 0f

        val target = config.energyTarget
        val mood = config.moodFilter
        val moodOrdinal = mood?.ordinal

        val anchor = if (hasEmbeddings) {
            buildAnchor(currentSongId, mixSeedSongId)
        } else {
            null
        }
        val useSemantic = anchor != null

        if (!useSemantic && target == null && mood == null) {
            return null to 0f
        }

        val scores = FloatArray(rowIds.size) { i ->
            val id = rowIds[i]
            val p = perceptual[id]
            var sum = 0f
            var weightSum = 0f

            if (useSemantic) {
                val trackVec = embeddings[id]
                val semScore = if (trackVec != null) {
                    ((dot(anchor!!, trackVec) + 1f) * 0.5f).coerceIn(0f, 1f)
                } else {
                    0.5f
                }
                sum += semScore * SEMANTIC_PART_WEIGHT
                weightSum += SEMANTIC_PART_WEIGHT
            }

            if (target != null) {
                val energyScore = if (p != null) (1f - abs(p[0] - target)).coerceIn(0f, 1f) else 0.5f
                sum += energyScore * ENERGY_PART_WEIGHT
                weightSum += ENERGY_PART_WEIGHT
            }

            if (mood != null && moodOrdinal != null) {
                val pScore = if (p != null) MoodProfiles.score(mood, p) else 0.5f
                val dScores = moods[id]
                val moodScore = if (dScores != null && moodOrdinal in dScores.indices) {
                    0.70f * dScores[moodOrdinal] + 0.30f * pScore
                } else {
                    pScore
                }
                sum += moodScore * MOOD_PART_WEIGHT
                weightSum += MOOD_PART_WEIGHT
            }

            if (weightSum > 0f) (sum / weightSum).coerceIn(0f, 1f) else 0.5f
        }

        val weight = when {
            useSemantic && target == null && mood == null ->
                if (mixSeedSongId != null) MIX_SEMANTIC_WEIGHT else SMART_SEMANTIC_WEIGHT
            target != null && mood != null ->
                (BrainWeights.ENERGY_STEERING + BrainWeights.MOOD_STEERING) / 2f + if (useSemantic) 0.25f else 0f
            mood != null ->
                BrainWeights.MOOD_STEERING + if (useSemantic) 0.25f else 0f
            target != null ->
                BrainWeights.ENERGY_STEERING + if (useSemantic) 0.25f else 0f
            else -> 0f
        }
        return scores to weight
    }

    private fun buildAnchor(currentSongId: Long?, mixSeedSongId: Long?): FloatArray? {
        if (mixSeedSongId != null) {
            val seedVec = embeddings[mixSeedSongId]
            val sessVec = sessionVector
            return when {
                seedVec != null && sessVec != null -> combineAndNormalize(seedVec, MIX_SEED_SHARE, sessVec, 1f - MIX_SEED_SHARE)
                seedVec != null -> seedVec
                sessVec != null -> sessVec
                else -> currentSongId?.let(embeddings::get)
            }
        }
        return sessionVector ?: currentSongId?.let(embeddings::get)
    }

    companion object {
        const val DIMS = SemanticVectorStore.EMBEDDING_DIMS
        private const val PLAY_THRESHOLD = 0.5f
        private const val SKIP_THRESHOLD = 0.2f
        private const val PLAY_WEIGHT = 0.60f
        private const val SKIP_REPULSION = 0.35f
        private const val MANUAL_WEIGHT = 0.85f
        private const val MIX_SEED_SHARE = 0.70f

        private const val SEMANTIC_PART_WEIGHT = 1.0f
        private const val ENERGY_PART_WEIGHT = 1.0f
        private const val MOOD_PART_WEIGHT = 1.15f

        const val SMART_SEMANTIC_WEIGHT = 0.85f
        const val MIX_SEMANTIC_WEIGHT = 1.10f

        internal fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            val n = minOf(a.size, b.size)
            for (i in 0 until n) s += a[i] * b[i]
            return s
        }

        internal fun combineAndNormalize(a: FloatArray, wa: Float, b: FloatArray, wb: Float): FloatArray {
            val out = FloatArray(a.size)
            var normSq = 0.0
            for (i in out.indices) {
                val v = a[i] * wa + b[i] * wb
                out[i] = v
                normSq += v.toDouble() * v.toDouble()
            }
            if (normSq <= 1e-12) return a.copyOf()
            val inv = (1.0 / sqrt(normSq)).toFloat()
            for (i in out.indices) out[i] *= inv
            return out
        }
    }
}
