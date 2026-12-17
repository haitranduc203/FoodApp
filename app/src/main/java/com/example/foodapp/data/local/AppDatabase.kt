package com.example.foodapp.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.domain.model.CartOwner
import java.util.UUID

@Database(
    entities = [CartEntity::class, GuestCartMergeEntity::class, GuestSessionEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cartDao(): CartDao

    companion object {
        const val DATABASE_NAME: String = "foodapp.db"
        internal const val LEGACY_V1_GUEST_SESSION_PREFIX: String = "legacy-v1-"

        /**
         * Explicit non-destructive migration from schema v1 (unscoped `owner_key = 'guest'`) to
         * schema v2 (session-scoped `owner_key = 'guest:<sessionId>'` backed by `guest_sessions`):
         * 1. Creates `guest_sessions` with unique `idx_guest_sessions_single_active(active_slot)`.
         * 2. Backfills every existing `guest_cart_merges.guest_session_id` as `state = 'MERGED'` so
         *    previously merged v1 session IDs can never be reused.
         * 3. Quarantines any pre-existing v1 `cart_items` rows having unscoped `owner_key =
         *    'guest'` under a freshly generated `ENDED` session (`guest:legacy-v1-<uuid>`). Because
         *    v1 lacked session provenance for guest rows, quarantining them as `ENDED` avoids
         *    deleting rows, leaves zero unparseable `'guest'` keys behind, and guarantees leftover
         *    v1 data cannot automatically transfer to the wrong account.
         */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `guest_sessions` (
                            `session_id` TEXT NOT NULL,
                            `state` TEXT NOT NULL,
                            `active_slot` INTEGER,
                            `created_at` INTEGER NOT NULL,
                            `ended_at` INTEGER,
                            PRIMARY KEY(`session_id`)
                        )
                        """
                            .trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE UNIQUE INDEX IF NOT EXISTS `idx_guest_sessions_single_active`
                        ON `guest_sessions` (`active_slot`)
                        """
                            .trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `guest_sessions` (`session_id`, `state`, `active_slot`, `created_at`, `ended_at`)
                        SELECT `guest_session_id`, '${GuestSessionEntity.STATE_MERGED}', NULL, `merged_at`, `merged_at`
                        FROM `guest_cart_merges`
                        """
                            .trimIndent()
                    )

                    var legacyCount = 0L
                    var minCreatedAt = 0L
                    var maxUpdatedAt = 0L
                    db.query(
                            """
                            SELECT COUNT(*), COALESCE(MIN(`created_at`), 0), COALESCE(MAX(`updated_at`), 0)
                            FROM `cart_items`
                            WHERE `owner_key` = ?
                            """
                                .trimIndent(),
                            arrayOf(CartOwner.LEGACY_V1_GUEST_STORAGE_KEY),
                        )
                        .use { cursor ->
                            if (cursor.moveToFirst()) {
                                legacyCount = cursor.getLong(0)
                                minCreatedAt = cursor.getLong(1)
                                maxUpdatedAt = cursor.getLong(2)
                            }
                        }

                    if (legacyCount > 0L) {
                        var legacySessionId: String
                        do {
                            legacySessionId = "$LEGACY_V1_GUEST_SESSION_PREFIX${UUID.randomUUID()}"
                        } while (sessionIdExists(db, legacySessionId))

                        val endedAt = maxOf(minCreatedAt, maxUpdatedAt)
                        db.execSQL(
                            """
                            INSERT INTO `guest_sessions` (`session_id`, `state`, `active_slot`, `created_at`, `ended_at`)
                            VALUES (?, ?, NULL, ?, ?)
                            """
                                .trimIndent(),
                            arrayOf<Any>(
                                legacySessionId,
                                GuestSessionEntity.STATE_ENDED,
                                minCreatedAt,
                                endedAt,
                            ),
                        )
                        db.execSQL(
                            "UPDATE `cart_items` SET `owner_key` = ? WHERE `owner_key` = ?",
                            arrayOf<Any>(
                                "${CartOwner.GUEST_STORAGE_KEY_PREFIX}$legacySessionId",
                                CartOwner.LEGACY_V1_GUEST_STORAGE_KEY,
                            ),
                        )
                    }
                }

                private fun sessionIdExists(db: SupportSQLiteDatabase, sessionId: String): Boolean {
                    db.query(
                            "SELECT 1 FROM `guest_sessions` WHERE `session_id` = ? LIMIT 1",
                            arrayOf(sessionId),
                        )
                        .use { cursor -> if (cursor.moveToFirst()) return true }
                    db.query(
                            "SELECT 1 FROM `guest_cart_merges` WHERE `guest_session_id` = ? LIMIT 1",
                            arrayOf(sessionId),
                        )
                        .use { cursor ->
                            return cursor.moveToFirst()
                        }
                }
            }

        /**
         * Explicit non-destructive migration from schema v2 to schema v3: adds persistent
         * `pending_target_owner_key` column and index on `guest_sessions` so unmerged/conflicted
         * guest carts can be atomically detached from the active Guest slot (`active_slot = NULL`,
         * `state = 'PENDING_MERGE'`) and bound durably to their owning `user:<uid>` across logout,
         * process death, and database reopen.
         */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE `guest_sessions` ADD COLUMN `pending_target_owner_key` TEXT DEFAULT NULL"
                    )
                    db.execSQL(
                        """
                        CREATE INDEX IF NOT EXISTS `idx_guest_sessions_pending_owner`
                        ON `guest_sessions` (`pending_target_owner_key`)
                        """
                            .trimIndent()
                    )
                }
            }
    }
}
