package com.cryptoradar.app.data.local.room

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [AlertHistoryEntity::class, SignalSnapshotEntity::class, RiskAuditEventEntity::class],
    version = 5,
    exportSchema = true,
)
abstract class CryptoRadarDatabase : RoomDatabase() {
    abstract fun signalSnapshotDao(): SignalSnapshotDao
    abstract fun alertHistoryDao(): AlertHistoryDao
    abstract fun riskAuditEventDao(): RiskAuditEventDao
}

/** Preserves the v1 alert_history table and adds the new signal snapshot table and indexes. */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS signal_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                symbol TEXT NOT NULL,
                mode TEXT NOT NULL,
                score INTEGER NOT NULL,
                triggerPrice REAL NOT NULL,
                indicatorsJson TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                price7d REAL,
                price30d REAL,
                backtestStatus TEXT NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_signal_snapshots_symbol_mode_createdAt ON signal_snapshots(symbol, mode, createdAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_signal_snapshots_score_createdAt ON signal_snapshots(score, createdAt)")
    }
}

/**
 * Adds the drift-monitor columns (A-06.2): the regime the snapshot was
 * attributed to and the snapshot type (alert vs drift population). Existing rows
 * keep their data and default to type 'alert'.
 */
val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE signal_snapshots ADD COLUMN marketRegime TEXT")
        db.execSQL("ALTER TABLE signal_snapshots ADD COLUMN snapshotType TEXT NOT NULL DEFAULT 'alert'")
    }
}

/**
 * Adds the bounded backfill attempt counter and an index for the two hot
 * observation queries (`snapshotType` + `score` + `createdAt`).
 *
 * Existing rows keep their resolved prices and start at 0 attempts, so nothing
 * that is still due stops being backfilled after the upgrade.
 */
val MIGRATION_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE signal_snapshots ADD COLUMN backfillAttempts INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_signal_snapshots_snapshotType_score_createdAt " +
                "ON signal_snapshots(snapshotType, score, createdAt)",
        )
    }
}

/**
 * App 2.2: adds the bounded local risk audit table (no changes to existing tables).
 * Explicit migration only - destructive fallback stays disabled.
 */
val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS risk_audit_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                createdAt INTEGER NOT NULL,
                symbol TEXT NOT NULL,
                eventType TEXT NOT NULL,
                engineVersion TEXT NOT NULL,
                inputSnapshotJson TEXT NOT NULL,
                outputSnapshotJson TEXT NOT NULL,
                dataQualityJson TEXT NOT NULL,
                reasonCodesJson TEXT NOT NULL,
                researchBundleSha256 TEXT,
                settingsFingerprint TEXT NOT NULL,
                appVersion TEXT NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_risk_audit_events_symbol_createdAt ON risk_audit_events(symbol, createdAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_risk_audit_events_createdAt ON risk_audit_events(createdAt)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_risk_audit_events_eventType_createdAt ON risk_audit_events(eventType, createdAt)")
    }
}
