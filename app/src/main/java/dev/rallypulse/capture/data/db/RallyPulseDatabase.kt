package dev.rallypulse.capture.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Schema v1 (capture layer only). exportSchema=true — migration JSONs land in
 * schemas/ and every future schema change gets a Migration object (PRD 17.13).
 */
@Database(
    entities = [
        SourceGroupEntity::class,
        CapturedNotificationEntity::class,
        MessageEntity::class,
        MemberEntity::class,
        ProcessingRunEntity::class,
        ExtractedEventEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class RallyPulseDatabase : RoomDatabase() {

    abstract fun sourceGroups(): SourceGroupDao
    abstract fun notifications(): CapturedNotificationDao
    abstract fun messages(): MessageDao
    abstract fun members(): MemberDao
    abstract fun processingRuns(): ProcessingRunDao
    abstract fun extractedEvents(): ExtractedEventDao

    companion object {
        const val NAME = "rallypulse.db"

        /**
         * v1 → v2: group-discovery columns on captured_notifications (PRD 5.3).
         *
         * Idempotent on purpose: v1 builds shipped in the field (Phase 0 → 1
         * transition) already created these columns inside schema v1, so the
         * migration must add them only when missing — an unconditional ALTER
         * crashes with "duplicate column name" on devices upgrading from that
         * v1 (field-observed crash on the P30, 2026-12-07).
         */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                addColumnIfMissing(db, "captured_notifications", "observedTitleRaw", "TEXT")
                addColumnIfMissing(db, "captured_notifications", "observedTitleKey", "TEXT")
            }
        }

        /**
         * v2 → v3: Phase 2 extraction store. Plain CREATE (no column changes on
         * existing tables) — a new table only, so the migration is trivially safe.
         */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS extracted_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        messageId INTEGER NOT NULL,
                        intent TEXT NOT NULL,
                        intentRaw TEXT NOT NULL,
                        person TEXT,
                        dateStart TEXT,
                        timeStart TEXT,
                        timeEnd TEXT,
                        confidence REAL NOT NULL,
                        requiresReview INTEGER NOT NULL,
                        reason TEXT,
                        provider TEXT NOT NULL,
                        modelId TEXT,
                        extractedAtMs INTEGER NOT NULL,
                        humanStatus TEXT NOT NULL DEFAULT 'UNREVIEWED'
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_extracted_events_messageId ON extracted_events(messageId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_extracted_events_requiresReview ON extracted_events(requiresReview)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_extracted_events_intent ON extracted_events(intent)")
            }
        }

        /**
         * v3 → v4: stable sender identity on members (user decision 2026-12-08:
         * bend the PRD, take every identity signal the notification exposes).
         * Plain ADD COLUMN via the idempotent helper — existing rows keep working.
         */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                addColumnIfMissing(db, "members", "personKey", "TEXT")
                addColumnIfMissing(db, "members", "personUri", "TEXT")
            }
        }

        private fun addColumnIfMissing(
            db: androidx.sqlite.db.SupportSQLiteDatabase,
            table: String,
            column: String,
            type: String,
        ) {
            val existing = db.query("PRAGMA table_info($table)").use { c ->
                val nameIdx = c.getColumnIndex("name")
                buildList { while (c.moveToNext()) add(c.getString(nameIdx)) }
            }
            if (column !in existing) {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $type")
            }
        }

        @Volatile
        private var instance: RallyPulseDatabase? = null

        fun get(context: Context): RallyPulseDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, RallyPulseDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                // No destructive fallback: a schema miss must crash loudly in dev
                // rather than silently wipe the club corpus (2026-12-08: corpus is
                // precious — re-collection costs days of passive capture).
                .build()
                .also { instance = it }
        }
    }
}
