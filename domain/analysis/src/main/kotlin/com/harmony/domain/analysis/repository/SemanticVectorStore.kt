package com.harmony.domain.analysis.repository

/**
 * Where the background indexer stores each song's optional Essentia
 * Discogs-EffNet semantic embedding (1280-D unit vector), top style labels,
 * and derived mood scores (implemented in :data:shuffle, SmartShuffleDatabase).
 *
 * A song needs measuring when the model is installed and it has no entry, its
 * file changed (another [fileHash]), or [modelVersion] is older than
 * [SEMANTIC_VERSION].
 */
interface SemanticVectorStore {
    /** songId -> (fileHash, modelVersion) of what is stored. */
    suspend fun keys(): Map<Long, Pair<String, Int>>

    /**
     * Stores the measurement. [embedding] null means the song was processed
     * and had nothing usable (too short or silent): recorded so it is not
     * decoded repeatedly.
     */
    suspend fun put(
        songId: Long,
        fileHash: String,
        embedding: FloatArray?,
        topStyles: List<String>,
        moodScores: FloatArray?,
    )

    /** Number of songs with a non-null semantic embedding stored. */
    suspend fun countMeasured(): Int

    /** Deletes all stored semantic vectors (e.g. when the model is removed). */
    suspend fun clear()

    companion object {
        const val SEMANTIC_VERSION = 1
        const val EMBEDDING_DIMS = 1280
        const val MOOD_COUNT = 11
    }
}
