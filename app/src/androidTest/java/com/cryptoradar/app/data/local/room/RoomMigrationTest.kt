package com.cryptoradar.app.data.local.room

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App 2.2 Room 4 -> 5 migration verification using the real exported v4 schema.
 * Creates a v4 database from app/schemas/.../4.json, inserts legacy rows, then opens
 * the v5 database through MIGRATION_4_5 and verifies data preservation + new table.
 *
 * NOTE: requires an Android device/emulator; not runnable in JVM-only local builds.
 */
@RunWith(AndroidJUnit4::class)
class RoomMigrationTest {

    private lateinit var context: Context
    private val dbName = "migration-4-5-test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun migratesV4DatabaseToV5PreservingSnapshotsAndAddingRiskAudit() = runBlocking {
        createV4Database()
        val database = Room.databaseBuilder(context, CryptoRadarDatabase::class.java, dbName)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()
        try {
            val snapshots = database.signalSnapshotDao().allSnapshots()
            assertEquals(1, snapshots.size)
            assertEquals("BTC", snapshots.first().symbol)
            assertEquals("pending", snapshots.first().backtestStatus)

            val inserted = database.riskAuditEventDao().insertAndTrim(
                RiskAuditEventEntity(
                    createdAt = 1_700_000_000_000L,
                    symbol = "BTC",
                    eventType = RiskAuditEventEntity.EVENT_TREND_SWITCH,
                    engineVersion = "S1_PLUS_V2_2",
                    inputSnapshotJson = "{}",
                    outputSnapshotJson = "{}",
                    dataQualityJson = "{}",
                    reasonCodesJson = "[]",
                    researchBundleSha256 = null,
                    settingsFingerprint = "test",
                    appVersion = "2.2",
                ),
            )
            assertTrue(inserted)
            val recent = database.riskAuditEventDao().observeRecent(10).first()
            assertEquals(1, recent.size)
            assertEquals("BTC", recent.first().symbol)
        } finally {
            database.close()
        }
    }

    private fun createV4Database() {
        val schemaText = context.assets.open(
            "com.cryptoradar.app.data.local.room.CryptoRadarDatabase/4.json",
        ).bufferedReader().use { it.readText() }
        val schema = JSONObject(schemaText).getJSONObject("database")
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                if (indices != null) {
                    for (j in 0 until indices.length()) {
                        val index = indices.getJSONObject(j)
                        db.execSQL(index.getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL(
                "INSERT INTO signal_snapshots (symbol, mode, score, triggerPrice, indicatorsJson, createdAt, backtestStatus, snapshotType, backfillAttempts) " +
                    "VALUES ('BTC', 'BOTTOM', 85, 50000.0, '{}', 1700000000000, 'pending', 'alert', 0)",
            )
            db.version = 4
        } finally {
            db.close()
        }
    }
}
