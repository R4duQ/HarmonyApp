package com.harmony.core.database

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.harmony.core.database.di.DatabaseModule
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * The shipped migrations, checked on the JVM (MigrationTest does the same on a
 * device). A database is built exactly as an older version left it, from that
 * version's exported schema, then opened by the current Room database with the
 * migrations. Opening runs them and then Room's own check: every table, index,
 * view and FTS table compared with what the entities say, so a typo in a
 * migration's SQL fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SchemaMigrationTest {
    private val context = RuntimeEnvironment.getApplication()
    private val name = "migration-unit.db"

    @After fun tidy() { context.deleteDatabase(name) }

    /** The database [version]'s schema describes, with [seed] run in it. */
    private fun createAt(version: Int, seed: (SupportSQLiteDatabase) -> Unit = {}) {
        val schema = JSONObject(File(SCHEMAS, "$version.json").readText()).getJSONObject("database")
        val statements = buildList {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                add(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                entity.optJSONArray("indices")?.let { indices ->
                    for (j in 0 until indices.length()) add(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
                entity.optJSONArray("contentSyncTriggers")?.let { triggers ->
                    for (j in 0 until triggers.length()) add(triggers.getString(j))
                }
            }
            schema.optJSONArray("views")?.let { views ->
                for (i in 0 until views.length()) {
                    val view = views.getJSONObject(i)
                    add(view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) add(setup.getString(i))
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(
                object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) { statements.forEach(db::execSQL); seed(db) }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("new database")
                },
            ).build(),
        )
        helper.writableDatabase
        helper.close()
    }

    /** Opens it as the app does now; Room migrates, then checks the result against the entities. */
    private fun openCurrent(): HarmonyDatabase = Room.databaseBuilder(context, HarmonyDatabase::class.java, name)
        .addMigrations(
            DatabaseModule.MIGRATION_1_2,
            DatabaseModule.MIGRATION_2_3,
            DatabaseModule.MIGRATION_3_4,
            DatabaseModule.MIGRATION_4_5,
            DatabaseModule.MIGRATION_5_6,
            DatabaseModule.MIGRATION_6_7,
        )
        .allowMainThreadQueries()
        .build()

    @Test
    fun from5AddsTheDownloadQueueAndKeepsEverythingElse() {
        createAt(5) { db ->
            db.execSQL("INSERT INTO playlists (id, name, createdAt) VALUES (7, 'Kept', 1)")
        }
        val db = openCurrent()
        db.openHelper.writableDatabase.query("SELECT name FROM playlists WHERE id = 7").use { c ->
            c.moveToFirst()
            assertEquals("Kept", c.getString(0))
        }
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM download_jobs").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
        db.close()
    }

    @Test
    fun from6AddsPerformanceIndexesAndKeepsData() {
        createAt(6) { db ->
            db.execSQL("INSERT INTO playlists (id, name, createdAt) VALUES (9, 'Preserved', 42)")
        }
        val db = openCurrent()
        db.openHelper.writableDatabase.query("SELECT name FROM playlists WHERE id = 9").use { c ->
            c.moveToFirst()
            assertEquals("Preserved", c.getString(0))
        }
        db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name IN (" +
                "'index_songs_album', 'index_songs_albumArtist', 'index_songs_storageVolume', 'index_songs_lastModified', " +
                "'index_albums_name', 'index_albums_albumArtist', 'index_playlists_createdAt', 'index_favorites_addedAt')",
        ).use { c ->
            c.moveToFirst()
            assertEquals(8, c.getInt(0))
        }
        db.close()
    }

    @Test
    fun fromTheFirstBuildAllTheWay() {
        createAt(1)
        openCurrent().apply { openHelper.writableDatabase; close() }
    }

    private companion object {
        val SCHEMAS = File(System.getProperty("user.dir"), "schemas/com.harmony.core.database.HarmonyDatabase")
    }
}
