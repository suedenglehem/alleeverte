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
    ],
    version = 2,
    exportSchema = true,
)
abstract class RallyPulseDatabase : RoomDatabase() {

    abstract fun sourceGroups(): SourceGroupDao
    abstract fun notifications(): CapturedNotificationDao
    abstract fun messages(): MessageDao
    abstract fun members(): MemberDao
    abstract fun processingRuns(): ProcessingRunDao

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
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration() // Phase 1 pre-release only; replaced by real migrations from v2 on.
                .build()
                .also { instance = it }
        }
    }
}
