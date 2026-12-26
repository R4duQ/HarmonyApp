package com.harmony.data.shuffle

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.harmony.core.model.MoodFilter
import com.harmony.domain.analysis.repository.SemanticVectorStore
import com.harmony.domain.shuffle.model.ShuffleConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.sqrt
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SemanticVectorAndSessionTest {

    private fun randomUnitVector(seed: Int): FloatArray {
        val rng = Random(seed)
        val v = FloatArray(SemanticVectorEntity.EMBEDDING_DIMS) { (rng.nextFloat() * 2f - 1f) }
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        for (i in v.indices) v[i] /= norm
        return v
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    @Test
    fun int8QuantizationRoundTripPreservesCosineSimilarity() {
        val v1 = randomUnitVector(1)
        val v2 = randomUnitVector(2)
        val blob1 = SemanticVectorEntity.encodeEmbedding(v1)
        val blob2 = SemanticVectorEntity.encodeEmbedding(v2)
        assertEquals(4 + 1280, blob1.size)

        val d1 = SemanticVectorEntity.decodeEmbedding(blob1)
        val d2 = SemanticVectorEntity.decodeEmbedding(blob2)
        assertNotNull(d1)
        assertNotNull(d2)
        assertTrue("Expected cosine > 0.999, got ${cosine(v1, d1!!)}", cosine(v1, d1) > 0.999f)
        assertTrue("Expected cosine > 0.999, got ${cosine(v2, d2!!)}", cosine(v2, d2) > 0.999f)
    }

    @Test
    fun migration3To4CreatesSemanticVectorsAndStoresRows() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val dbName = "semantic_mig_test.db"
        ctx.deleteDatabase(dbName)

        // Create a minimal v3 database, then run MIGRATION_3_4 directly.
        val callback = object : SupportSQLiteOpenHelper.Callback(3) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `acoustic_vectors` (`songId` INTEGER NOT NULL, `fileHash` TEXT NOT NULL, `extractorVersion` INTEGER NOT NULL, `vector` BLOB, `measuredAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_acoustic_vectors_measuredAt` ON `acoustic_vectors` (`measuredAt`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `markov_transitions` (`fromSongId` INTEGER NOT NULL, `toSongId` INTEGER NOT NULL, `weight` REAL NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`fromSongId`, `toSongId`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_markov_transitions_weight_updatedAt` ON `markov_transitions` (`weight`, `updatedAt`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `zone_bandit` (`context` INTEGER NOT NULL, `arm` INTEGER NOT NULL, `pulls` REAL NOT NULL, `rewards` REAL NOT NULL, PRIMARY KEY(`context`, `arm`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `taste_edges` (`kind` INTEGER NOT NULL, `fromKey` TEXT NOT NULL, `toKey` TEXT NOT NULL, `weight` REAL NOT NULL, `seenAt` INTEGER NOT NULL, PRIMARY KEY(`kind`, `fromKey`, `toKey`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_taste_edges_seenAt` ON `taste_edges` (`seenAt`)")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx).name(dbName).callback(callback).build(),
        )
        helper.writableDatabase.close()

        val db = Room.databaseBuilder(ctx, SmartShuffleDatabase::class.java, dbName)
            .addMigrations(*SmartShuffleDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val store: SemanticVectorStore = SemanticVectorStoreImpl(db)
            val emb = randomUnitVector(99)
            val moods = FloatArray(11) { it / 10f }
            store.put(42L, "hash42", emb, listOf("Ambient", "Downtempo"), moods)
            assertEquals(1, store.countMeasured())
            val keys = store.keys()
            assertEquals("hash42" to SemanticVectorStore.SEMANTIC_VERSION, keys[42L])
            val row = db.semanticVectors().all().single()
            assertEquals("Ambient|Downtempo", row.topStyles)
            assertTrue(cosine(emb, SemanticVectorEntity.decodeEmbedding(row.embedding)!!) > 0.999f)
            store.clear()
            assertEquals(0, store.countMeasured())
        } finally {
            db.close()
            ctx.deleteDatabase(dbName)
        }
    }

    @Test
    fun semanticSessionModelTracksPlaysSkipsMixAnchorAndHybridMood() {
        val model = SemanticSessionModel()
        val dims = SemanticSessionModel.DIMS
        val basisA = FloatArray(dims).also { it[0] = 1f }
        val basisB = FloatArray(dims).also { it[1] = 1f }
        val moodsA = FloatArray(11).also { it[MoodFilter.CALM.ordinal] = 0.95f }
        val moodsB = FloatArray(11).also { it[MoodFilter.CALM.ordinal] = 0.05f }

        model.replaceAll(
            mapOf(1L to basisA, 2L to basisB),
            mapOf(1L to moodsA, 2L to moodsB),
        )

        // Start on song 1 -> session vector anchors to A.
        model.onTrackStarted(1L)
        assertTrue(cosine(basisA, model.currentSessionVector()!!) > 0.99f)

        // Fast skip (<20%) on song 2 pushes session vector AWAY from B.
        model.onPlaybackOutcome(2L, 0.10f)
        assertTrue(cosine(basisB, model.currentSessionVector()!!) < -0.2f)

        // Playing song 2 past half pulls session vector toward B.
        model.onPlaybackOutcome(2L, 0.85f)
        assertTrue(cosine(basisB, model.currentSessionVector()!!) > 0.2f)

        // Mix anchored on song 1 (70% seed + 30% session) scores song 1 higher than song 2.
        val (mixScores, mixWeight) = model.computeSteering(
            rowIds = longArrayOf(1L, 2L),
            perceptual = emptyMap(),
            config = ShuffleConfig(),
            currentSongId = 2L,
            mixSeedSongId = 1L,
        )
        assertNotNull(mixScores)
        assertTrue(mixWeight > 0.5f)
        assertTrue(mixScores!![0] > mixScores[1])

        // Hybrid mood scoring blends 70% Discogs + 30% perceptual.
        val neutralPerceptual = FloatArray(11) { 0.5f }
        val (moodScores, _) = model.computeSteering(
            rowIds = longArrayOf(1L, 2L),
            perceptual = mapOf(1L to neutralPerceptual, 2L to neutralPerceptual),
            config = ShuffleConfig(moodFilter = MoodFilter.CALM),
            currentSongId = null,
            mixSeedSongId = null,
        )
        assertNotNull(moodScores)
        assertTrue("Expected song 1 (Calm) to score higher than song 2", moodScores!![0] > moodScores[1])
    }
}
