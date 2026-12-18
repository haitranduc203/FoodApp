package com.example.foodapp.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.CartTransactionRunner
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.CartTotalSummary
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestSessionInactiveReason
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import dagger.hilt.android.EntryPointAccessors
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCartInstrumentedTest {

    private val targetContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val testContext: Context
        get() = InstrumentationRegistry.getInstrumentation().context

    private val calculateCartTotal = CalculateCartTotalUseCase()

    private fun sampleFood(
        id: String = "food_001",
        name: String = "Pizza phô mai Margherita",
        priceVnd: Long = 89_000L,
        imagePath: String = "file:///android_asset/food/margherita.jpg",
        isActive: Boolean = true,
        isAvailable: Boolean = true,
    ): Food =
        Food(
            id = id,
            categoryId = "cat_001",
            name = name,
            description = "Mô tả món thử nghiệm Room",
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = 4.6,
            preparationTimeMinutes = 15,
            calories = 520,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = true,
            createdAt = 1_794_704_400_000L,
            updatedAt = 1_797_159_600_000L,
        )

    private fun sequenceSessionIds(vararg ids: String): () -> String {
        val queue = ArrayDeque(ids.toList())
        return { if (queue.isNotEmpty()) queue.removeFirst() else "sess_${UUID.randomUUID()}" }
    }

    private suspend fun withInMemoryDb(
        clockMillis: () -> Long = System::currentTimeMillis,
        sessionIdGenerator: () -> String = { UUID.randomUUID().toString() },
        block: suspend (AppDatabase, CartRepositoryImpl) -> Unit,
    ) {
        val db = Room.inMemoryDatabaseBuilder(targetContext, AppDatabase::class.java).build()
        val repo = CartRepositoryImpl(db, db.cartDao(), clockMillis, sessionIdGenerator)
        try {
            block(db, repo)
        } finally {
            db.close()
        }
    }

    private suspend fun requireActiveGuest(repo: CartRepositoryImpl): CartOwner.Guest =
        (repo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value

    private suspend fun requireNewGuest(
        repo: CartRepositoryImpl,
        clearPreviousItems: Boolean = true,
    ): CartOwner.Guest =
        (repo.startNewGuestSession(clearPreviousItems) as CartOperationResult.Success).value

    /**
     * Deterministic two-transaction coordinator wrapping REAL `database.withTransaction`. Forces
     * transaction #1 to acquire Room's real SQLite transaction lock and wait until transaction #2
     * is launched and queued, with zero `delay(...)` calls.
     */
    private class GatedRoomTransactionRunner(private val database: AppDatabase) :
        CartTransactionRunner {
        private val counter = AtomicInteger(0)
        val firstTxEntered = CompletableDeferred<Unit>()
        val releaseFirstTx = CompletableDeferred<Unit>()
        val secondTxEnteredQueue = CompletableDeferred<Unit>()

        override suspend fun <T> run(block: suspend () -> T): T {
            val id = counter.incrementAndGet()
            return if (id == 1) {
                database.withTransaction {
                    firstTxEntered.complete(Unit)
                    withTimeout(10_000L) { releaseFirstTx.await() }
                    block()
                }
            } else {
                if (id == 2) {
                    secondTxEnteredQueue.complete(Unit)
                }
                database.withTransaction { block() }
            }
        }
    }

    @Test
    fun daoUniqueIndex_rejectsDuplicateOwnerFoodAndNormalizedNote_andSingleActiveGuestSlot_atSqliteLevel() =
        runBlocking {
            withInMemoryDb { db, _ ->
                val dao = db.cartDao()
                val guestOwner = CartOwner.Guest("sess_unique_1")
                val base =
                    CartEntity(
                        ownerKey = guestOwner.storageKey,
                        foodId = "food_001",
                        foodName = "Pizza phô mai Margherita",
                        imagePath = "file:///android_asset/food/margherita.jpg",
                        unitPriceVnd = 89_000L,
                        quantity = 1,
                        normalizedNote = "Ít cay",
                        createdAt = 1_000L,
                        updatedAt = 1_000L,
                    )
                val id1 = dao.insert(base)
                assertTrue(id1 > 0L)

                try {
                    dao.insert(base.copy(id = 0L, quantity = 2))
                    fail(
                        "Expected SQLiteConstraintException for duplicate (owner_key, food_id, normalized_note)"
                    )
                } catch (_: SQLiteConstraintException) {
                    // expected
                }

                // Different note, different guest session, and account named "guest" succeed
                // cleanly
                val diffNoteId = dao.insert(base.copy(id = 0L, normalizedNote = "ít cay"))
                val diffGuestSessionId =
                    dao.insert(
                        base.copy(id = 0L, ownerKey = CartOwner.Guest("sess_unique_2").storageKey)
                    )
                val diffOwnerId =
                    dao.insert(base.copy(id = 0L, ownerKey = CartOwner.Account("guest").storageKey))
                assertTrue(diffNoteId > id1)
                assertTrue(diffGuestSessionId > diffNoteId)
                assertTrue(diffOwnerId > diffGuestSessionId)

                // SQLite unique index on guest_sessions.active_slot prevents two concurrent ACTIVE
                // sessions
                dao.insertGuestSession(
                    GuestSessionEntity(
                        sessionId = "slot_1",
                        state = GuestSessionEntity.STATE_ACTIVE,
                        activeSlot = GuestSessionEntity.ACTIVE_SLOT_VALUE,
                        createdAt = 1_000L,
                        endedAt = null,
                    )
                )
                try {
                    dao.insertGuestSession(
                        GuestSessionEntity(
                            sessionId = "slot_2",
                            state = GuestSessionEntity.STATE_ACTIVE,
                            activeSlot = GuestSessionEntity.ACTIVE_SLOT_VALUE,
                            createdAt = 2_000L,
                            endedAt = null,
                        )
                    )
                    fail(
                        "Expected SQLiteConstraintException for second active_slot=1 guest session"
                    )
                } catch (_: SQLiteConstraintException) {
                    // expected
                }
                // Multiple NULL active_slot rows (ENDED / MERGED) are permitted
                dao.insertGuestSession(
                    GuestSessionEntity(
                        "ended_1",
                        GuestSessionEntity.STATE_ENDED,
                        null,
                        1_000L,
                        1_500L,
                    )
                )
                dao.insertGuestSession(
                    GuestSessionEntity(
                        "ended_2",
                        GuestSessionEntity.STATE_ENDED,
                        null,
                        2_000L,
                        2_500L,
                    )
                )
            }
        }

    @Test
    fun staleSessionCannotMoveNewGuestCart() = runBlocking {
        val clock = AtomicLong(40_000L)
        withInMemoryDb(
            clockMillis = { clock.addAndGet(100L) },
            sessionIdGenerator = sequenceSessionIds("old", "new"),
        ) { db, repo ->
            val accountA = CartOwner.Account("uid_A")
            val accountB = CartOwner.Account("uid_B")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val burger =
                sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)

            // 1. Account A has 99 food_001 with empty note
            assertTrue(repo.addItem(accountA, pizza, 99, "") is CartOperationResult.Success)

            // 2. Active guest session "old" adds 1 food_001 with empty note
            val oldGuest = requireActiveGuest(repo)
            assertEquals(CartOwner.Guest("old"), oldGuest)
            assertTrue(repo.addItem(oldGuest, pizza, 1, "") is CartOperationResult.Success)

            // 3. Merge "old" into A -> QuantityLimitExceeded, zero mutation, no merge receipt
            val firstMerge = repo.mergeGuestCartToAccount("old", accountA)
            assertEquals(
                CartMergeResult.QuantityLimitExceeded(
                    foodId = "food_001",
                    normalizedNote = "",
                    existingAccountQuantity = 99,
                    guestQuantity = 1,
                ),
                firstMerge,
            )
            assertEquals(99, repo.getCartSnapshot(accountA).single().quantity)
            assertEquals(1, repo.getCartSnapshot(oldGuest).single().quantity)
            assertNull(db.cartDao().findGuestMergeReceipt("old"))
            assertEquals(oldGuest, repo.getActiveGuestOwner())

            // 4. Clear old cart (keeps "old" active), then explicitly end "old" and start "new"
            assertEquals(CartOperationResult.Success(1), repo.clearCart(oldGuest))
            assertEquals(oldGuest, repo.getActiveGuestOwner())
            val newGuest = requireNewGuest(repo, clearPreviousItems = true)
            assertEquals(CartOwner.Guest("new"), newGuest)
            assertEquals(newGuest, repo.getActiveGuestOwner())
            assertEquals(
                GuestSessionEntity.STATE_ENDED,
                db.cartDao().findGuestSession("old")?.state,
            )

            // 5. Session "new" adds 2 food_016 with note "new guest"
            assertTrue(
                repo.addItem(newGuest, burger, 2, "new guest") is CartOperationResult.Success
            )
            val accountABefore = repo.getCartSnapshot(accountA)
            val accountBBefore = repo.getCartSnapshot(accountB)
            val newGuestBefore = repo.getCartSnapshot(newGuest)
            assertEquals(1, accountABefore.size)
            assertTrue(accountBBefore.isEmpty())
            assertEquals(1, newGuestBefore.size)
            assertEquals("food_016", newGuestBefore.single().foodId)
            assertEquals(2, newGuestBefore.single().quantity)
            assertEquals("new guest", newGuestBefore.single().note)

            // 6. Stale retry of "old" into A MUST be rejected as SessionInactive(ENDED)
            val staleRetry = repo.mergeGuestCartToAccount("old", accountA)
            assertEquals(
                CartMergeResult.SessionInactive("old", GuestSessionInactiveReason.ENDED),
                staleRetry,
            )
            assertEquals(accountABefore, repo.getCartSnapshot(accountA))
            assertEquals(accountBBefore, repo.getCartSnapshot(accountB))
            assertEquals(newGuestBefore, repo.getCartSnapshot(newGuest))
            assertTrue(repo.getCartSnapshot(oldGuest).isEmpty())
            assertNull(db.cartDao().findGuestMergeReceipt("old"))

            // 7. Subsequent valid merge of "new" into B succeeds exactly once
            val validNewMerge = repo.mergeGuestCartToAccount("new", accountB)
            assertEquals(
                CartMergeResult.Merged(
                    guestSessionId = "new",
                    targetOwner = accountB,
                    mergedLineCount = 1,
                    mergedTotalQuantity = 2,
                ),
                validNewMerge,
            )
            val accountBAfter = repo.getCartSnapshot(accountB)
            assertEquals(1, accountBAfter.size)
            assertEquals("food_016", accountBAfter.single().foodId)
            assertEquals(2, accountBAfter.single().quantity)
            assertEquals("new guest", accountBAfter.single().note)
            assertTrue(repo.getCartSnapshot(newGuest).isEmpty())
            assertNull(repo.getActiveGuestOwner())
            assertEquals(accountABefore, repo.getCartSnapshot(accountA))

            // Retrying "new" returns AlreadyMerged (for B) and SessionConflict (for A)
            assertEquals(
                CartMergeResult.AlreadyMerged("new", accountB, 1, 2),
                repo.mergeGuestCartToAccount("new", accountB),
            )
            assertEquals(
                CartMergeResult.SessionConflict("new", accountB),
                repo.mergeGuestCartToAccount("new", accountA),
            )
        }
    }

    @Test
    fun staleSessionCannotMoveNewGuestCart_acrossFileDbCloseReopen_andReceiptWriteFailure() =
        runBlocking {
            val dbName = "test_room_p201_reopen_${UUID.randomUUID().toString().take(8)}.db"
            targetContext.deleteDatabase(dbName)
            val accountA = CartOwner.Account("uid_A")
            val accountB = CartOwner.Account("uid_B")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val burger =
                sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)

            try {
                // Part A: Scenario 2.1 with full file DB close & reopen BEFORE stale retry
                val db1 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo1 =
                        CartRepositoryImpl(
                            db1,
                            db1.cartDao(),
                            System::currentTimeMillis,
                            sequenceSessionIds("old_file", "new_file"),
                        )
                    assertTrue(
                        repo1.addItem(accountA, pizza, 99, "") is CartOperationResult.Success
                    )
                    val oldGuest = requireActiveGuest(repo1)
                    assertTrue(repo1.addItem(oldGuest, pizza, 1, "") is CartOperationResult.Success)
                    assertTrue(
                        repo1.mergeGuestCartToAccount("old_file", accountA)
                            is CartMergeResult.QuantityLimitExceeded
                    )
                    val newGuest = requireNewGuest(repo1, clearPreviousItems = true)
                    assertEquals(CartOwner.Guest("new_file"), newGuest)
                    assertTrue(
                        repo1.addItem(newGuest, burger, 2, "new guest")
                            is CartOperationResult.Success
                    )
                } finally {
                    db1.close()
                }

                // Reopen brand-new AppDatabase & CartRepositoryImpl on the SAME SQLite file
                val db2 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo2 =
                        CartRepositoryImpl(
                            db2,
                            db2.cartDao(),
                            System::currentTimeMillis,
                            sequenceSessionIds("old_tx_fail", "new_after_tx_fail"),
                        )
                    // Active session survives close/reopen
                    assertEquals(CartOwner.Guest("new_file"), repo2.getActiveGuestOwner())
                    assertEquals(
                        CartMergeResult.SessionInactive(
                            "old_file",
                            GuestSessionInactiveReason.ENDED,
                        ),
                        repo2.mergeGuestCartToAccount("old_file", accountA),
                    )
                    assertEquals(99, repo2.getCartSnapshot(accountA).single().quantity)
                    assertEquals(
                        2,
                        repo2.getCartSnapshot(CartOwner.Guest("new_file")).single().quantity,
                    )
                    assertEquals(
                        "new guest",
                        repo2.getCartSnapshot(CartOwner.Guest("new_file")).single().note,
                    )
                    assertNull(db2.cartDao().findGuestMergeReceipt("old_file"))

                    // Valid merge of "new_file" into B succeeds once
                    assertEquals(
                        CartMergeResult.Merged("new_file", accountB, 1, 2),
                        repo2.mergeGuestCartToAccount("new_file", accountB),
                    )
                    assertEquals(2, repo2.getCartSnapshot(accountB).single().quantity)

                    // Part B: First merge fails mid-transaction on receipt insert -> rollback ->
                    // end & rotate to "new_after_tx_fail" -> close & reopen DB -> stale retry
                    // rejected
                    val oldTxFail = requireActiveGuest(repo2)
                    assertEquals(CartOwner.Guest("old_tx_fail"), oldTxFail)
                    assertTrue(
                        repo2.addItem(oldTxFail, pizza, 3, "Tạm lỗi") is CartOperationResult.Success
                    )
                    db2.openHelper.writableDatabase.execSQL(
                        """
                        CREATE TEMP TRIGGER fail_receipt_insert_p201
                        BEFORE INSERT ON guest_cart_merges
                        BEGIN
                            SELECT RAISE(ABORT, 'simulated_mid_tx_receipt_failure');
                        END;
                        """
                            .trimIndent()
                    )
                    val failedReceiptMerge = repo2.mergeGuestCartToAccount("old_tx_fail", accountA)
                    assertTrue(failedReceiptMerge is CartMergeResult.StorageError)
                    // Full rollback: session still ACTIVE, items still present, A untouched, no
                    // receipt
                    assertEquals(oldTxFail, repo2.getActiveGuestOwner())
                    assertEquals(3, repo2.getCartSnapshot(oldTxFail).single().quantity)
                    assertEquals(1, repo2.getCartSnapshot(accountA).size)
                    assertNull(db2.cartDao().findGuestMergeReceipt("old_tx_fail"))

                    db2.openHelper.writableDatabase.execSQL(
                        "DROP TRIGGER fail_receipt_insert_p201;"
                    )
                    val newAfterTxFail = requireNewGuest(repo2, clearPreviousItems = true)
                    assertEquals(CartOwner.Guest("new_after_tx_fail"), newAfterTxFail)
                    assertTrue(
                        repo2.addItem(newAfterTxFail, burger, 2, "after tx fail")
                            is CartOperationResult.Success
                    )
                } finally {
                    db2.close()
                }

                // Reopen a third time to verify stale retry of "old_tx_fail" is still safely
                // rejected
                val db3 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo3 = CartRepositoryImpl(db3, db3.cartDao())
                    assertEquals(CartOwner.Guest("new_after_tx_fail"), repo3.getActiveGuestOwner())
                    assertEquals(
                        CartMergeResult.SessionInactive(
                            "old_tx_fail",
                            GuestSessionInactiveReason.ENDED,
                        ),
                        repo3.mergeGuestCartToAccount("old_tx_fail", accountA),
                    )
                    assertEquals(1, repo3.getCartSnapshot(accountA).size)
                    assertEquals(
                        2,
                        repo3
                            .getCartSnapshot(CartOwner.Guest("new_after_tx_fail"))
                            .single()
                            .quantity,
                    )
                    assertNull(db3.cartDao().findGuestMergeReceipt("old_tx_fail"))
                    assertEquals(
                        CartMergeResult.Merged("new_after_tx_fail", accountB, 1, 2),
                        repo3.mergeGuestCartToAccount("new_after_tx_fail", accountB),
                    )
                    assertEquals(2, repo3.getCartSnapshot(accountB).size)
                } finally {
                    db3.close()
                }
            } finally {
                targetContext.deleteDatabase(dbName)
            }
        }

    @Test
    fun activeSessionLifecycle_clearVsEnd_noIdReuse_andValidRetryAfterFixingLimit() = runBlocking {
        val clock = AtomicLong(45_000L)
        withInMemoryDb(
            clockMillis = { clock.addAndGet(100L) },
            // Sequence intentionally attempts to reuse "s1" after it ends/merges
            sessionIdGenerator = sequenceSessionIds("s1", "s1", "s2", "s1", "s2", "s3"),
        ) { db, repo ->
            val accountA = CartOwner.Account("uid_A")
            val accountB = CartOwner.Account("uid_B")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val burger =
                sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)

            // 1. Create active session "s1" -> clearCart clears items WITHOUT ending session
            val s1 = requireActiveGuest(repo)
            assertEquals(CartOwner.Guest("s1"), s1)
            assertEquals(s1, requireActiveGuest(repo)) // stable across repeated reads!
            assertTrue(repo.addItem(s1, burger, 2, "Test") is CartOperationResult.Success)
            assertEquals(CartOperationResult.Success(1), repo.clearCart(s1))
            assertTrue(repo.getCartSnapshot(s1).isEmpty())
            assertEquals(s1, repo.getActiveGuestOwner())

            // 2. Limit > 99 fails on active session "s1", then fixing quantity allows valid retry
            assertTrue(repo.addItem(accountA, pizza, 95, "") is CartOperationResult.Success)
            val s1Pizza = (repo.addItem(s1, pizza, 10, "") as CartOperationResult.Success).value
            assertEquals(
                CartMergeResult.QuantityLimitExceeded("food_001", "", 95, 10),
                repo.mergeGuestCartToAccount("s1", accountA),
            )
            assertEquals(s1, repo.getActiveGuestOwner())
            assertNull(db.cartDao().findGuestMergeReceipt("s1"))

            // Reduce guest quantity from 10 -> 4 (95 + 4 = 99) while session "s1" is still active
            assertTrue(repo.updateItemQuantity(s1, s1Pizza.id, 4) is CartOperationResult.Success)
            assertEquals(
                CartMergeResult.Merged("s1", accountA, 1, 4),
                repo.mergeGuestCartToAccount("s1", accountA),
            )
            assertEquals(99, repo.getCartSnapshot(accountA).single().quantity)
            assertNull(repo.getActiveGuestOwner())

            // Second retry -> AlreadyMerged (no double count); different account -> SessionConflict
            assertEquals(
                CartMergeResult.AlreadyMerged("s1", accountA, 1, 4),
                repo.mergeGuestCartToAccount("s1", accountA),
            )
            assertEquals(
                CartMergeResult.SessionConflict("s1", accountA),
                repo.mergeGuestCartToAccount("s1", accountB),
            )

            // 3. Reusing already-merged ID "s1" is rejected! Next generator value "s2" succeeds.
            assertTrue(repo.getOrCreateActiveGuestOwner() is CartOperationResult.InvalidInput)
            val s2 = requireActiveGuest(repo)
            assertEquals(CartOwner.Guest("s2"), s2)
            assertTrue(repo.addItem(s2, burger, 3, "Keep") is CartOperationResult.Success)

            // 4. Attempting to rotate to reused IDs ("s1" merged, "s2" active) rolls back and keeps
            // "s2" active with its items intact!
            assertTrue(repo.startNewGuestSession() is CartOperationResult.InvalidInput)
            assertEquals(s2, repo.getActiveGuestOwner())
            assertEquals(3, repo.getCartSnapshot(s2).single().quantity)
            assertTrue(repo.startNewGuestSession() is CartOperationResult.InvalidInput)
            assertEquals(s2, repo.getActiveGuestOwner())
            assertEquals(3, repo.getCartSnapshot(s2).single().quantity)

            // Rotating to fresh "s3" succeeds and marks "s2" ENDED
            val s3 = requireNewGuest(repo)
            assertEquals(CartOwner.Guest("s3"), s3)
            assertEquals(GuestSessionEntity.STATE_ENDED, db.cartDao().findGuestSession("s2")?.state)
            // Stale "s2" cannot mutate or read "s3"
            assertEquals(
                CartOperationResult.SessionInactive("s2", GuestSessionInactiveReason.ENDED),
                repo.addItem(s2, burger, 1, "Stale"),
            )
            assertEquals(
                CartOperationResult.SessionInactive("s2", GuestSessionInactiveReason.ENDED),
                repo.clearCart(s2),
            )
            assertEquals(
                CartMergeResult.SessionInactive("s2", GuestSessionInactiveReason.ENDED),
                repo.mergeGuestCartToAccount("s2", accountB),
            )

            // 5. Empty active guest session "s3" merges cleanly and locks receipt
            assertEquals(
                CartMergeResult.Merged("s3", accountB, 0, 0),
                repo.mergeGuestCartToAccount("s3", accountB),
            )
            assertEquals(
                CartMergeResult.AlreadyMerged("s3", accountB, 0, 0),
                repo.mergeGuestCartToAccount("s3", accountB),
            )
            assertEquals(
                CartOperationResult.SessionInactive("s3", GuestSessionInactiveReason.MERGED),
                repo.addItem(s3, burger, 1, "After empty merge"),
            )
        }
    }

    @Test
    fun deterministicConcurrency_staleRetryVsSessionRotateAndMerge_sameSessionAndTwoAccounts() =
        runBlocking {
            val accountA = CartOwner.Account("uid_A")
            val accountB = CartOwner.Account("uid_B")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val burger =
                sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)

            // Race 1A: startNewGuestSession() acquires lock first, queued merge("old", A) runs
            // immediately after -> must see ENDED and leave "new" & A clean
            withInMemoryDb(sessionIdGenerator = sequenceSessionIds("old", "new")) { db, setupRepo ->
                assertTrue(
                    setupRepo.addItem(accountA, pizza, 99, "") is CartOperationResult.Success
                )
                val oldGuest = requireActiveGuest(setupRepo)
                assertTrue(setupRepo.addItem(oldGuest, pizza, 1, "") is CartOperationResult.Success)
                assertTrue(
                    setupRepo.mergeGuestCartToAccount("old", accountA)
                        is CartMergeResult.QuantityLimitExceeded
                )

                val gatedRunner = GatedRoomTransactionRunner(db)
                val raceRepo =
                    CartRepositoryImpl(
                        db.cartDao(),
                        gatedRunner,
                        System::currentTimeMillis,
                        sequenceSessionIds("new"),
                    )
                val (rotateResult, staleMergeResult) =
                    withContext(Dispatchers.IO) {
                        val dRotate = async {
                            raceRepo.startNewGuestSession(clearPreviousItems = true)
                        }
                        withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                        val dRetry = async { raceRepo.mergeGuestCartToAccount("old", accountA) }
                        withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                        gatedRunner.releaseFirstTx.complete(Unit)
                        dRotate.await() to dRetry.await()
                    }
                assertEquals(CartOperationResult.Success(CartOwner.Guest("new")), rotateResult)
                assertEquals(
                    CartMergeResult.SessionInactive("old", GuestSessionInactiveReason.ENDED),
                    staleMergeResult,
                )
                assertEquals(99, setupRepo.getCartSnapshot(accountA).single().quantity)
                assertEquals(CartOwner.Guest("new"), setupRepo.getActiveGuestOwner())
                assertNull(db.cartDao().findGuestMergeReceipt("old"))
            }

            // Race 1B (opposite ordering): fixed retry merge("old", A) acquires lock first,
            // queued startNewGuestSession() runs immediately after -> A receives once, "new" is
            // active & empty
            withInMemoryDb(sessionIdGenerator = sequenceSessionIds("old")) { db, setupRepo ->
                assertTrue(
                    setupRepo.addItem(accountA, pizza, 50, "") is CartOperationResult.Success
                )
                val oldGuest = requireActiveGuest(setupRepo)
                assertTrue(setupRepo.addItem(oldGuest, pizza, 5, "") is CartOperationResult.Success)

                val gatedRunner = GatedRoomTransactionRunner(db)
                val raceRepo =
                    CartRepositoryImpl(
                        db.cartDao(),
                        gatedRunner,
                        System::currentTimeMillis,
                        sequenceSessionIds("new_after_merge"),
                    )
                val (mergeRes, rotateRes) =
                    withContext(Dispatchers.IO) {
                        val dMerge = async { raceRepo.mergeGuestCartToAccount("old", accountA) }
                        withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                        val dRotate = async {
                            raceRepo.startNewGuestSession(clearPreviousItems = true)
                        }
                        withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                        gatedRunner.releaseFirstTx.complete(Unit)
                        dMerge.await() to dRotate.await()
                    }
                assertEquals(CartMergeResult.Merged("old", accountA, 1, 5), mergeRes)
                assertEquals(
                    CartOperationResult.Success(CartOwner.Guest("new_after_merge")),
                    rotateRes,
                )
                assertEquals(55, setupRepo.getCartSnapshot(accountA).single().quantity)
                assertTrue(setupRepo.getCartSnapshot(CartOwner.Guest("new_after_merge")).isEmpty())
                assertNotNull(db.cartDao().findGuestMergeReceipt("old"))
            }

            // Race 2 (both orderings): stale merge("old", A) vs valid merge("new", B)
            for (oldEntersFirst in listOf(true, false)) {
                withInMemoryDb(sessionIdGenerator = sequenceSessionIds("old", "new")) {
                    db,
                    setupRepo ->
                    assertTrue(
                        setupRepo.addItem(accountA, pizza, 99, "") is CartOperationResult.Success
                    )
                    val oldGuest = requireActiveGuest(setupRepo)
                    assertTrue(
                        setupRepo.addItem(oldGuest, pizza, 1, "") is CartOperationResult.Success
                    )
                    assertTrue(
                        setupRepo.mergeGuestCartToAccount("old", accountA)
                            is CartMergeResult.QuantityLimitExceeded
                    )
                    val newGuest = requireNewGuest(setupRepo, clearPreviousItems = true)
                    assertTrue(
                        setupRepo.addItem(newGuest, burger, 2, "new guest")
                            is CartOperationResult.Success
                    )

                    val gatedRunner = GatedRoomTransactionRunner(db)
                    val raceRepo =
                        CartRepositoryImpl(db.cartDao(), gatedRunner, System::currentTimeMillis)
                    val (oldRes, newRes) =
                        withContext(Dispatchers.IO) {
                            if (oldEntersFirst) {
                                val dOld = async {
                                    raceRepo.mergeGuestCartToAccount("old", accountA)
                                }
                                withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                                val dNew = async {
                                    raceRepo.mergeGuestCartToAccount("new", accountB)
                                }
                                withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                                gatedRunner.releaseFirstTx.complete(Unit)
                                dOld.await() to dNew.await()
                            } else {
                                val dNew = async {
                                    raceRepo.mergeGuestCartToAccount("new", accountB)
                                }
                                withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                                val dOld = async {
                                    raceRepo.mergeGuestCartToAccount("old", accountA)
                                }
                                withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                                gatedRunner.releaseFirstTx.complete(Unit)
                                dOld.await() to dNew.await()
                            }
                        }
                    assertEquals(
                        CartMergeResult.SessionInactive("old", GuestSessionInactiveReason.ENDED),
                        oldRes,
                    )
                    assertEquals(CartMergeResult.Merged("new", accountB, 1, 2), newRes)
                    assertEquals(99, setupRepo.getCartSnapshot(accountA).single().quantity)
                    assertEquals(2, setupRepo.getCartSnapshot(accountB).single().quantity)
                    assertNull(db.cartDao().findGuestMergeReceipt("old"))
                    assertEquals(
                        accountB.storageKey,
                        db.cartDao().findGuestMergeReceipt("new")?.targetOwnerKey,
                    )
                }
            }

            // Race 3: Two concurrent requests for the SAME session into the SAME account A
            withInMemoryDb(sessionIdGenerator = sequenceSessionIds("same_sess")) { db, setupRepo ->
                val guest = requireActiveGuest(setupRepo)
                assertTrue(
                    setupRepo.addItem(guest, burger, 3, "Đôi") is CartOperationResult.Success
                )
                val gatedRunner = GatedRoomTransactionRunner(db)
                val raceRepo =
                    CartRepositoryImpl(db.cartDao(), gatedRunner, System::currentTimeMillis)
                val (res1, res2) =
                    withContext(Dispatchers.IO) {
                        val d1 = async { raceRepo.mergeGuestCartToAccount("same_sess", accountA) }
                        withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                        val d2 = async { raceRepo.mergeGuestCartToAccount("same_sess", accountA) }
                        withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                        gatedRunner.releaseFirstTx.complete(Unit)
                        d1.await() to d2.await()
                    }
                assertEquals(CartMergeResult.Merged("same_sess", accountA, 1, 3), res1)
                assertEquals(CartMergeResult.AlreadyMerged("same_sess", accountA, 1, 3), res2)
                assertEquals(3, setupRepo.getCartSnapshot(accountA).single().quantity)
                assertTrue(setupRepo.getCartSnapshot(guest).isEmpty())
            }

            // Race 4 (both orderings): Two concurrent requests for the SAME session into A vs B
            for (accountAFirst in listOf(true, false)) {
                withInMemoryDb(sessionIdGenerator = sequenceSessionIds("ab_sess")) { db, setupRepo
                    ->
                    val guest = requireActiveGuest(setupRepo)
                    assertTrue(
                        setupRepo.addItem(guest, burger, 4, "AB") is CartOperationResult.Success
                    )
                    val gatedRunner = GatedRoomTransactionRunner(db)
                    val raceRepo =
                        CartRepositoryImpl(db.cartDao(), gatedRunner, System::currentTimeMillis)
                    val (resA, resB) =
                        withContext(Dispatchers.IO) {
                            if (accountAFirst) {
                                val dA = async {
                                    raceRepo.mergeGuestCartToAccount("ab_sess", accountA)
                                }
                                withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                                val dB = async {
                                    raceRepo.mergeGuestCartToAccount("ab_sess", accountB)
                                }
                                withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                                gatedRunner.releaseFirstTx.complete(Unit)
                                dA.await() to dB.await()
                            } else {
                                val dB = async {
                                    raceRepo.mergeGuestCartToAccount("ab_sess", accountB)
                                }
                                withTimeout(10_000L) { gatedRunner.firstTxEntered.await() }
                                val dA = async {
                                    raceRepo.mergeGuestCartToAccount("ab_sess", accountA)
                                }
                                withTimeout(10_000L) { gatedRunner.secondTxEnteredQueue.await() }
                                gatedRunner.releaseFirstTx.complete(Unit)
                                dA.await() to dB.await()
                            }
                        }
                    if (accountAFirst) {
                        assertEquals(CartMergeResult.Merged("ab_sess", accountA, 1, 4), resA)
                        assertEquals(CartMergeResult.SessionConflict("ab_sess", accountA), resB)
                        assertEquals(4, setupRepo.getCartSnapshot(accountA).single().quantity)
                        assertTrue(setupRepo.getCartSnapshot(accountB).isEmpty())
                        assertEquals(
                            accountA.storageKey,
                            db.cartDao().findGuestMergeReceipt("ab_sess")?.targetOwnerKey,
                        )
                    } else {
                        assertEquals(CartMergeResult.Merged("ab_sess", accountB, 1, 4), resB)
                        assertEquals(CartMergeResult.SessionConflict("ab_sess", accountB), resA)
                        assertEquals(4, setupRepo.getCartSnapshot(accountB).single().quantity)
                        assertTrue(setupRepo.getCartSnapshot(accountA).isEmpty())
                        assertEquals(
                            accountB.storageKey,
                            db.cartDao().findGuestMergeReceipt("ab_sess")?.targetOwnerKey,
                        )
                    }
                }
            }
        }

    @Test
    fun twoSessionCrudAndLiveFlowIsolation_collectorsNeverLeakAcrossOwners() = runBlocking {
        val clock = AtomicLong(50_000L)
        withInMemoryDb(
            clockMillis = { clock.addAndGet(100L) },
            sessionIdGenerator = sequenceSessionIds("flow_s1", "flow_s2"),
        ) { _, repo ->
            val guest1 = CartOwner.Guest("flow_s1")
            val guest2 = CartOwner.Guest("flow_s2")
            val accountA = CartOwner.Account("uid_A")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val burger =
                sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)
            val drink = sampleFood(id = "food_050", name = "Trà đào cam sả", priceVnd = 35_000L)

            val guest1History = CopyOnWriteArrayList<List<CartItem>>()
            val guest2History = CopyOnWriteArrayList<List<CartItem>>()
            val accountAHistory = CopyOnWriteArrayList<List<CartItem>>()
            val activeOwnerHistory = CopyOnWriteArrayList<CartOwner.Guest?>()

            val guest1Latest = MutableStateFlow<List<CartItem>>(emptyList())
            val guest2Latest = MutableStateFlow<List<CartItem>>(emptyList())
            val accountALatest = MutableStateFlow<List<CartItem>>(emptyList())
            val activeOwnerLatest = MutableStateFlow<CartOwner.Guest?>(null)

            val j1 =
                launch(Dispatchers.IO) {
                    repo.observeCart(guest1).collect {
                        guest1History.add(it)
                        guest1Latest.value = it
                    }
                }
            val j2 =
                launch(Dispatchers.IO) {
                    repo.observeCart(guest2).collect {
                        guest2History.add(it)
                        guest2Latest.value = it
                    }
                }
            val jA =
                launch(Dispatchers.IO) {
                    repo.observeCart(accountA).collect {
                        accountAHistory.add(it)
                        accountALatest.value = it
                    }
                }
            val jActive =
                launch(Dispatchers.IO) {
                    repo.observeActiveGuestOwner().collect {
                        activeOwnerHistory.add(it)
                        activeOwnerLatest.value = it
                    }
                }

            try {
                // Start session 1 & perform full CRUD
                assertEquals(guest1, requireActiveGuest(repo))
                withTimeout(5_000L) { activeOwnerLatest.first { it == guest1 } }

                val g1Line =
                    (repo.addItem(guest1, pizza, 2, "S1 note") as CartOperationResult.Success).value
                withTimeout(5_000L) { guest1Latest.first { it.singleOrNull()?.quantity == 2 } }
                assertTrue(
                    repo.updateItemQuantity(guest1, g1Line.id, 4) is CartOperationResult.Success
                )
                withTimeout(5_000L) { guest1Latest.first { it.singleOrNull()?.quantity == 4 } }
                assertTrue(
                    repo.updateItemNote(guest1, g1Line.id, "S1 updated")
                        is CartOperationResult.Success
                )
                withTimeout(5_000L) {
                    guest1Latest.first { it.singleOrNull()?.note == "S1 updated" }
                }

                // Mutate account A while guest1 collector is live
                assertTrue(
                    repo.addItem(accountA, drink, 3, "Only A") is CartOperationResult.Success
                )
                withTimeout(5_000L) { accountALatest.first { it.singleOrNull()?.quantity == 3 } }

                // Rotate to session 2 -> guest1 collector drops to empty, activeOwner becomes
                // guest2
                assertEquals(guest2, requireNewGuest(repo, clearPreviousItems = true))
                withTimeout(5_000L) { activeOwnerLatest.first { it == guest2 } }
                withTimeout(5_000L) { guest1Latest.first { it.isEmpty() } }

                // Stale guest1 write rejected; guest2 CRUD works without leaking to guest1 or
                // accountA
                assertEquals(
                    CartOperationResult.SessionInactive(
                        "flow_s1",
                        GuestSessionInactiveReason.ENDED,
                    ),
                    repo.addItem(guest1, pizza, 1, "Rejected"),
                )
                val g2Line =
                    (repo.addItem(guest2, burger, 5, "S2 burger") as CartOperationResult.Success)
                        .value
                withTimeout(5_000L) { guest2Latest.first { it.singleOrNull()?.quantity == 5 } }
                assertTrue(
                    repo.updateItemQuantity(guest2, g2Line.id, 2) is CartOperationResult.Success
                )
                withTimeout(5_000L) { guest2Latest.first { it.singleOrNull()?.quantity == 2 } }
                assertTrue(repo.removeItem(guest2, g2Line.id) is CartOperationResult.Success)
                withTimeout(5_000L) { guest2Latest.first { it.isEmpty() } }

                // Add again in guest2 then end session 2 without deleting rows -> collector STILL
                // drops to empty because JOIN enforces state='ACTIVE'
                assertTrue(
                    repo.addItem(guest2, burger, 1, "Leftover") is CartOperationResult.Success
                )
                withTimeout(5_000L) { guest2Latest.first { it.singleOrNull()?.quantity == 1 } }
                assertEquals(
                    CartOperationResult.Success(Unit),
                    repo.endGuestSession(guest2, clearItems = false),
                )
                withTimeout(5_000L) { activeOwnerLatest.first { it == null } }
                withTimeout(5_000L) { guest2Latest.first { it.isEmpty() } }
                assertTrue(repo.getCartSnapshot(guest2).isEmpty())

                // Verify ZERO cross-owner leaks across every single historical emission
                assertTrue(guest1History.all { list -> list.all { it.owner == guest1 } })
                assertTrue(guest2History.all { list -> list.all { it.owner == guest2 } })
                assertTrue(accountAHistory.all { list -> list.all { it.owner == accountA } })
                assertTrue(activeOwnerHistory.contains(guest1))
                assertTrue(activeOwnerHistory.contains(guest2))
                assertEquals(null, activeOwnerHistory.last())
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    listOf(j1, j2, jA, jActive).forEach { it.cancel() }
                    listOf(j1, j2, jA, jActive).forEach { it.join() }
                }
            }
        }
    }

    @Test
    fun migration1To2_preservesAccountsAndReceipts_andQuarantinesLegacyGuestWithoutCrossAccountTransfer() =
        runBlocking {
            val helper =
                MigrationTestHelper(
                    InstrumentationRegistry.getInstrumentation(),
                    AppDatabase::class.java,
                )
            val dbNameWithLegacy =
                "test_migration_v1_to_v2_legacy_${UUID.randomUUID().toString().take(8)}.db"
            val dbNameAccountsOnly =
                "test_migration_v1_to_v2_accounts_${UUID.randomUUID().toString().take(8)}.db"
            targetContext.deleteDatabase(dbNameWithLegacy)
            targetContext.deleteDatabase(dbNameAccountsOnly)

            try {
                // Case A: Real v1 DB populated with legacy unscoped "guest" rows, user:uid_A,
                // user:guest, and an existing v1 merge receipt
                helper.createDatabase(dbNameWithLegacy, 1).use { v1Db ->
                    v1Db.execSQL(
                        """
                        INSERT INTO cart_items (owner_key, food_id, food_name, image_path, unit_price_vnd, quantity, normalized_note, created_at, updated_at)
                        VALUES
                            ('guest', 'food_001', 'Pizza phô mai Margherita', 'file:///android_asset/food/margherita.jpg', 89000, 2, 'Không hành', 1700000001000, 1700000002000),
                            ('guest', 'food_016', 'Burger bò cay Jalapeño', 'file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg', 79000, 1, '', 1700000001500, 1700000003000),
                            ('user:uid_A', 'food_001', 'Pizza phô mai Margherita', 'file:///android_asset/food/margherita.jpg', 89000, 99, '', 1700000000500, 1700000000500),
                            ('user:guest', 'food_016', 'Burger bò cay Jalapeño', 'file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg', 79000, 3, 'Ít cay', 1700000000800, 1700000000800)
                        """
                            .trimIndent()
                    )
                    v1Db.execSQL(
                        """
                        INSERT INTO guest_cart_merges (guest_session_id, target_owner_key, merged_line_count, merged_total_quantity, merged_at)
                        VALUES ('v1_sess_done', 'user:uid_A', 1, 2, 1700000000900)
                        """
                            .trimIndent()
                    )
                }

                // Run explicit MIGRATION_1_2 and validate against exported 2.json schema
                val migratedSqlite =
                    helper.runMigrationsAndValidate(
                        dbNameWithLegacy,
                        2,
                        true,
                        AppDatabase.MIGRATION_1_2,
                    )
                var quarantinedSessionId: String? = null
                try {
                    // 1. ZERO legacy unscoped owner_key = 'guest' rows remain
                    migratedSqlite
                        .query("SELECT COUNT(*) FROM cart_items WHERE owner_key = 'guest'")
                        .use { c ->
                            assertTrue(c.moveToFirst())
                            assertEquals(0, c.getInt(0))
                        }

                    // 2. Quarantined legacy session exists with state='ENDED', active_slot=NULL,
                    //    and preserves both legacy rows non-destructively under guest:legacy-v1-*
                    migratedSqlite
                        .query(
                            "SELECT session_id, state, active_slot FROM guest_sessions WHERE session_id LIKE 'legacy-v1-%'"
                        )
                        .use { c ->
                            assertTrue(
                                "Expected quarantined legacy-v1 session row",
                                c.moveToFirst(),
                            )
                            quarantinedSessionId = c.getString(0)
                            assertEquals(GuestSessionEntity.STATE_ENDED, c.getString(1))
                            assertTrue(c.isNull(2))
                            assertFalse(c.moveToNext())
                        }
                    migratedSqlite
                        .query(
                            "SELECT COUNT(*) FROM cart_items WHERE owner_key = ?",
                            arrayOf("guest:$quarantinedSessionId"),
                        )
                        .use { c ->
                            assertTrue(c.moveToFirst())
                            assertEquals(2, c.getInt(0))
                        }
                } finally {
                    migratedSqlite.close()
                }

                // Open real Room v2 AppDatabase & CartRepositoryImpl on the migrated DB
                val v2Db =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbNameWithLegacy)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo =
                        CartRepositoryImpl(
                            v2Db,
                            v2Db.cartDao(),
                            System::currentTimeMillis,
                            sequenceSessionIds("v1_sess_done", "fresh_v2_sess"),
                        )
                    val accountA = CartOwner.Account("uid_A")
                    val accountB = CartOwner.Account("uid_B")
                    val accountNamedGuest = CartOwner.Account("guest")

                    // Accounts 100% preserved
                    assertEquals(99, repo.getCartSnapshot(accountA).single().quantity)
                    assertEquals(3, repo.getCartSnapshot(accountNamedGuest).single().quantity)
                    assertEquals("Ít cay", repo.getCartSnapshot(accountNamedGuest).single().note)

                    // Pre-upgrade merged receipt backfilled as MERGED, blocks reuse & replay
                    assertEquals(
                        GuestSessionEntity.STATE_MERGED,
                        v2Db.cartDao().findGuestSession("v1_sess_done")?.state,
                    )
                    assertEquals(
                        CartMergeResult.AlreadyMerged("v1_sess_done", accountA, 1, 2),
                        repo.mergeGuestCartToAccount("v1_sess_done", accountA),
                    )
                    assertEquals(
                        CartMergeResult.SessionConflict("v1_sess_done", accountA),
                        repo.mergeGuestCartToAccount("v1_sess_done", accountB),
                    )

                    // Pre-upgrade stale retry CANNOT steal quarantined legacy guest items
                    assertEquals(
                        CartMergeResult.SessionInactive(
                            "v1_failed_old",
                            GuestSessionInactiveReason.NOT_FOUND,
                        ),
                        repo.mergeGuestCartToAccount("v1_failed_old", accountA),
                    )
                    // Quarantined legacy session itself CANNOT auto-transfer into any account
                    assertEquals(
                        CartMergeResult.SessionInactive(
                            quarantinedSessionId!!,
                            GuestSessionInactiveReason.ENDED,
                        ),
                        repo.mergeGuestCartToAccount(quarantinedSessionId!!, accountB),
                    )
                    assertTrue(repo.getCartSnapshot(accountB).isEmpty())

                    // No active guest session until explicitly created; reusing v1_sess_done is
                    // rejected; fresh v2 session starts clean & merges normally into B
                    assertNull(repo.getActiveGuestOwner())
                    assertTrue(
                        repo.getOrCreateActiveGuestOwner() is CartOperationResult.InvalidInput
                    )
                    val freshGuest = requireActiveGuest(repo)
                    assertEquals(CartOwner.Guest("fresh_v2_sess"), freshGuest)
                    assertTrue(repo.getCartSnapshot(freshGuest).isEmpty())

                    val burger =
                        sampleFood(
                            id = "food_016",
                            name = "Burger bò cay Jalapeño",
                            priceVnd = 79_000L,
                        )
                    assertTrue(
                        repo.addItem(freshGuest, burger, 2, "Mới trên v2")
                            is CartOperationResult.Success
                    )
                    assertEquals(
                        CartMergeResult.Merged("fresh_v2_sess", accountB, 1, 2),
                        repo.mergeGuestCartToAccount("fresh_v2_sess", accountB),
                    )
                    assertEquals(2, repo.getCartSnapshot(accountB).single().quantity)
                } finally {
                    v2Db.close()
                }

                // Case B: v1 DB without any legacy 'guest' rows migrates without creating dummy
                // legacy-v1-* session rows
                helper.createDatabase(dbNameAccountsOnly, 1).use { v1Db ->
                    v1Db.execSQL(
                        """
                        INSERT INTO cart_items (owner_key, food_id, food_name, image_path, unit_price_vnd, quantity, normalized_note, created_at, updated_at)
                        VALUES ('user:uid_A', 'food_001', 'Pizza phô mai Margherita', 'file:///android_asset/food/margherita.jpg', 89000, 1, '', 1700000000500, 1700000000500)
                        """
                            .trimIndent()
                    )
                }
                helper
                    .runMigrationsAndValidate(
                        dbNameAccountsOnly,
                        2,
                        true,
                        AppDatabase.MIGRATION_1_2,
                    )
                    .use { migratedClean ->
                        migratedClean.query("SELECT COUNT(*) FROM guest_sessions").use { c ->
                            assertTrue(c.moveToFirst())
                            assertEquals(0, c.getInt(0))
                        }
                    }
            } finally {
                targetContext.deleteDatabase(dbNameWithLegacy)
                targetContext.deleteDatabase(dbNameAccountsOnly)
            }
        }

    @Test
    fun tc03AndTc04_sameFoodSameNormalizedNoteAccumulates_differentNotesSeparate_andTotalsMatch() =
        runBlocking {
            val clock = AtomicLong(10_000L)
            withInMemoryDb(clockMillis = { clock.addAndGet(100L) }) { _, repo ->
                val guest = requireActiveGuest(repo)
                val pizza =
                    sampleFood(
                        id = "food_001",
                        name = "Pizza phô mai Margherita",
                        priceVnd = 89_000L,
                    )
                val pepperoni =
                    sampleFood(
                        id = "food_002",
                        name = "Pizza xúc xích Pepperoni",
                        priceVnd = 119_000L,
                    )

                // TC03: null, "", and whitespace-only notes normalize identically -> accumulate
                // into 1 line
                val add1 = repo.addItem(guest, pizza, 1, null)
                assertTrue(add1 is CartOperationResult.Success)
                val add2 = repo.addItem(guest, pizza.copy(priceVnd = 89_000L), 1, "   ")
                assertTrue(add2 is CartOperationResult.Success)
                assertEquals(
                    (add1 as CartOperationResult.Success).value.id,
                    (add2 as CartOperationResult.Success).value.id,
                )
                assertEquals(2, add2.value.quantity)
                assertEquals("", add2.value.note)

                // Add pepperoni with note -> 2 × 89.000 + 1 × 119.000 = 297.000 ₫
                val addPep = repo.addItem(guest, pepperoni, 1, "  Thêm phô mai  ")
                assertTrue(addPep is CartOperationResult.Success)
                assertEquals("Thêm phô mai", (addPep as CartOperationResult.Success).value.note)

                val twoLineSnapshot = repo.getCartSnapshot(guest)
                assertEquals(2, twoLineSnapshot.size)
                assertEquals(
                    CartTotalResult.Success(
                        CartTotalSummary(lineCount = 2, totalQuantity = 3, subtotalVnd = 297_000L)
                    ),
                    calculateCartTotal(twoLineSnapshot),
                )

                // TC04: Same food_001 with distinct notes ("Ít cay" vs "ít cay" vs "") -> separate
                // lines
                val addMild = repo.addItem(guest, pizza, 2, "  Ít cay  ")
                val addLowerMild = repo.addItem(guest, pizza, 1, "ít cay")
                assertTrue(addMild is CartOperationResult.Success)
                assertTrue(addLowerMild is CartOperationResult.Success)

                val observed = repo.observeCart(guest).first()
                assertEquals(4, observed.size)
                assertEquals(
                    listOf("food_001", "food_002", "food_001", "food_001"),
                    observed.map { it.foodId },
                )
                assertEquals(
                    listOf("", "Thêm phô mai", "Ít cay", "ít cay"),
                    observed.map { it.note },
                )
                assertEquals(listOf(2, 1, 2, 1), observed.map { it.quantity })

                // Quantity boundary: reach 99, then reject 99 + 1 without modifying DB
                assertTrue(
                    repo.updateItemQuantity(guest, add1.value.id, 99) is CartOperationResult.Success
                )
                val exceeded = repo.addItem(guest, pizza, 1, "")
                assertEquals(
                    CartOperationResult.QuantityLimitExceeded(
                        currentQuantity = 99,
                        requestedQuantity = 1,
                    ),
                    exceeded,
                )
                val afterReject = repo.getCartSnapshot(guest).first { it.id == add1.value.id }
                assertEquals(99, afterReject.quantity)
            }
        }

    @Test
    fun ownerScopedMutations_andCollidingNoteMerge_withRollbackOnSqliteError() = runBlocking {
        val clock = AtomicLong(20_000L)
        withInMemoryDb(clockMillis = { clock.addAndGet(100L) }) { db, repo ->
            val guest = requireActiveGuest(repo)
            val ownerA = CartOwner.Account("uid_A")
            val ownerB = CartOwner.Account("uid_B")
            val uidNamedGuest = CartOwner.Account("guest")
            val pizzaV1 = sampleFood(id = "food_001", priceVnd = 89_000L)
            val pizzaV2 =
                sampleFood(id = "food_001", name = "Pizza Margherita Mới", priceVnd = 95_000L)

            val guestLine =
                (repo.addItem(guest, pizzaV1, 1, "") as CartOperationResult.Success).value
            val uidGuestLine =
                (repo.addItem(uidNamedGuest, pizzaV1, 2, "") as CartOperationResult.Success).value
            val aLine1 =
                (repo.addItem(ownerA, pizzaV1, 2, "Ít cay") as CartOperationResult.Success).value
            val aLine2 =
                (repo.addItem(ownerA, pizzaV2, 3, "Không hành") as CartOperationResult.Success)
                    .value
            val bLine = (repo.addItem(ownerB, pizzaV1, 4, "") as CartOperationResult.Success).value

            // Guest vs Account("guest") isolation
            assertEquals(1, repo.getCartSnapshot(guest).single().quantity)
            assertEquals(2, repo.getCartSnapshot(uidNamedGuest).single().quantity)
            assertTrue(guestLine.id != uidGuestLine.id)

            // Cross-owner mutations MUST return NotFound and leave target owner's row untouched
            assertEquals(
                CartOperationResult.NotFound,
                repo.updateItemQuantity(ownerB, aLine1.id, 10),
            )
            assertEquals(
                CartOperationResult.NotFound,
                repo.updateItemNote(ownerB, aLine1.id, "Hack"),
            )
            assertEquals(CartOperationResult.NotFound, repo.removeItem(ownerB, aLine1.id))
            assertEquals(2, repo.getCartSnapshot(ownerA).first { it.id == aLine1.id }.quantity)

            // Colliding note edit exceeding 99 -> rejected, both rows untouched
            val aLine3 =
                (repo.addItem(ownerA, pizzaV1, 98, "Rất cay") as CartOperationResult.Success).value
            assertEquals(
                CartOperationResult.QuantityLimitExceeded(
                    currentQuantity = 2,
                    requestedQuantity = 98,
                ),
                repo.updateItemNote(ownerA, aLine3.id, "  Ít cay "),
            )
            assertEquals(3, repo.getCartSnapshot(ownerA).size)

            // Real SQLite trigger rollback mid-transaction during colliding note merge
            db.openHelper.writableDatabase.execSQL(
                """
                CREATE TEMP TRIGGER fail_delete_on_note_merge
                BEFORE DELETE ON cart_items
                BEGIN
                    SELECT RAISE(ABORT, 'simulated_mid_tx_delete_failure');
                END;
                """
                    .trimIndent()
            )
            val failedMerge = repo.updateItemNote(ownerA, aLine2.id, "Ít cay")
            assertTrue(
                "Expected StorageError on SQLite trigger abort",
                failedMerge is CartOperationResult.StorageError,
            )
            val afterRollback = repo.getCartSnapshot(ownerA)
            assertEquals(3, afterRollback.size)
            assertEquals(2, afterRollback.first { it.id == aLine1.id }.quantity)
            assertEquals(89_000L, afterRollback.first { it.id == aLine1.id }.unitPriceVnd)
            assertEquals(3, afterRollback.first { it.id == aLine2.id }.quantity)

            // Drop trigger -> colliding note merge now commits atomically & picks newer updatedAt
            // snapshot (95k)
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_delete_on_note_merge;")
            val merged = repo.updateItemNote(ownerA, aLine2.id, "  Ít cay ")
            assertTrue(merged is CartOperationResult.Success)
            val mergedItem = (merged as CartOperationResult.Success).value
            assertEquals(aLine1.id, mergedItem.id)
            assertEquals(5, mergedItem.quantity)
            assertEquals(95_000L, mergedItem.unitPriceVnd)
            assertEquals("Pizza Margherita Mới", mergedItem.foodName)
            assertEquals(2, repo.getCartSnapshot(ownerA).size)

            // Clear ownerB only affects ownerB
            assertEquals(CartOperationResult.Success(1), repo.clearCart(ownerB))
            assertTrue(repo.getCartSnapshot(ownerB).isEmpty())
            assertEquals(2, repo.getCartSnapshot(ownerA).size)
            assertEquals(1, repo.getCartSnapshot(guest).size)
            assertEquals(CartOperationResult.NotFound, repo.removeItem(ownerB, bLine.id))

            // Flow reactivity: observe ownerB live emissions while ownerA also writes
            val ownerBEmission1 = repo.observeCart(ownerB).first()
            assertTrue(ownerBEmission1.isEmpty())
            val addedB =
                (repo.addItem(ownerB, pizzaV1, 2, "Không hành") as CartOperationResult.Success)
                    .value
            assertTrue(repo.addItem(ownerA, pizzaV1, 1, "Riêng A") is CartOperationResult.Success)
            val ownerBEmission2 = repo.observeCart(ownerB).first { it.size == 1 }
            assertEquals(2, ownerBEmission2.single().quantity)
            assertEquals("Không hành", ownerBEmission2.single().note)
            assertTrue(repo.updateItemQuantity(ownerB, addedB.id, 4) is CartOperationResult.Success)
            val ownerBEmission3 =
                repo.observeCart(ownerB).first { it.singleOrNull()?.quantity == 4 }
            assertEquals(4, ownerBEmission3.single().quantity)
            assertTrue(repo.removeItem(ownerB, addedB.id) is CartOperationResult.Success)
            val ownerBEmission4 = repo.observeCart(ownerB).first { it.isEmpty() }
            assertTrue(ownerBEmission4.isEmpty())
        }
    }

    @Test
    fun concurrentAddItem_isSerializedInRoomTransactionWithoutLostUpdatesOrDuplicates() =
        runBlocking {
            withInMemoryDb { _, repo ->
                val guest = requireActiveGuest(repo)
                val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)

                val results =
                    withContext(Dispatchers.IO) {
                        (1..20)
                            .map {
                                async {
                                    repo.addItem(
                                        owner = guest,
                                        food = pizza,
                                        quantity = 1,
                                        note = "  Ít cay  ",
                                    )
                                }
                            }
                            .awaitAll()
                    }
                assertTrue(results.all { it is CartOperationResult.Success })
                val rows = repo.getCartSnapshot(guest)
                assertEquals(1, rows.size)
                assertEquals(20, rows.single().quantity)

                // Concurrent boundary race: two coroutines each try to add 50 (20 + 50 = 70 OK, +
                // 50 = 120 > 99)
                val boundaryResults =
                    withContext(Dispatchers.IO) {
                        listOf(
                                async { repo.addItem(guest, pizza, 50, "Ít cay") },
                                async { repo.addItem(guest, pizza, 50, "Ít cay") },
                            )
                            .awaitAll()
                    }
                assertEquals(1, boundaryResults.count { it is CartOperationResult.Success })
                assertEquals(
                    1,
                    boundaryResults.count { it is CartOperationResult.QuantityLimitExceeded },
                )
                assertEquals(70, repo.getCartSnapshot(guest).single().quantity)
            }
        }

    @Test
    fun tc17AndTc27_guestToAccountMerge_idempotentRetry_staleRetryProtection_concurrencyAndRollback() =
        runBlocking {
            val clock = AtomicLong(30_000L)
            withInMemoryDb(
                clockMillis = { clock.addAndGet(100L) },
                sessionIdGenerator =
                    sequenceSessionIds(
                        "sess_1",
                        "sess_2",
                        "sess_overflow",
                        "sess_empty_1",
                        "sess_after_empty",
                    ),
            ) { db, repo ->
                val accountA = CartOwner.Account("uid_A")
                val accountB = CartOwner.Account("uid_B")
                val pizzaOld = sampleFood(id = "food_001", priceVnd = 89_000L)
                val pizzaNew = sampleFood(id = "food_001", priceVnd = 92_000L)
                val burger =
                    sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)
                val drink = sampleFood(id = "food_050", name = "Trà đào cam sả", priceVnd = 35_000L)

                assertTrue(repo.addItem(accountA, pizzaOld, 3, "") is CartOperationResult.Success)
                assertTrue(repo.addItem(accountB, drink, 4, "Ít đá") is CartOperationResult.Success)

                // Guest session "sess_1" adds pizzaNew (qty 2, newer timestamp) and burger (qty 1)
                val sess1 = requireActiveGuest(repo)
                assertEquals(CartOwner.Guest("sess_1"), sess1)
                assertTrue(repo.addItem(sess1, pizzaNew, 2, null) is CartOperationResult.Success)
                assertTrue(
                    repo.addItem(sess1, burger, 1, "Không hành") is CartOperationResult.Success
                )

                // 1. First merge into Account A
                val merge1 = repo.mergeGuestCartToAccount("sess_1", accountA)
                assertEquals(
                    CartMergeResult.Merged(
                        guestSessionId = "sess_1",
                        targetOwner = accountA,
                        mergedLineCount = 2,
                        mergedTotalQuantity = 3,
                    ),
                    merge1,
                )
                assertTrue(repo.getCartSnapshot(sess1).isEmpty())
                val accAAfter1 = repo.getCartSnapshot(accountA)
                assertEquals(2, accAAfter1.size)
                assertEquals(5, accAAfter1.first { it.foodId == "food_001" }.quantity)
                assertEquals(92_000L, accAAfter1.first { it.foodId == "food_001" }.unitPriceVnd)
                assertEquals(1, accAAfter1.first { it.foodId == "food_016" }.quantity)
                assertEquals(1, repo.getCartSnapshot(accountB).size)

                // 2. Idempotent retry of same session -> AlreadyMerged, zero double-counting
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_1", accountA)
                        is CartMergeResult.AlreadyMerged
                )
                assertEquals(
                    5,
                    repo.getCartSnapshot(accountA).first { it.foodId == "food_001" }.quantity,
                )

                // 3. New guest session "sess_2" adds drink qty 2; stale retry of "sess_1" MUST NOT
                // steal it
                val sess2 = requireActiveGuest(repo)
                assertEquals(CartOwner.Guest("sess_2"), sess2)
                assertTrue(repo.addItem(sess2, drink, 2, "Nhiều đá") is CartOperationResult.Success)
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_1", accountA)
                        is CartMergeResult.AlreadyMerged
                )
                assertEquals(
                    CartMergeResult.SessionConflict(
                        guestSessionId = "sess_1",
                        mergedIntoOwner = accountA,
                    ),
                    repo.mergeGuestCartToAccount("sess_1", accountB),
                )
                assertEquals(2, repo.getCartSnapshot(sess2).single().quantity)
                assertEquals(1, repo.getCartSnapshot(accountB).size)

                // 4. Fresh session "sess_2" merges cleanly under concurrent callers
                val concurrentMerge =
                    withContext(Dispatchers.IO) {
                        listOf(
                                async { repo.mergeGuestCartToAccount("sess_2", accountB) },
                                async { repo.mergeGuestCartToAccount("sess_2", accountA) },
                            )
                            .awaitAll()
                    }
                assertEquals(1, concurrentMerge.count { it is CartMergeResult.Merged })
                assertEquals(
                    1,
                    concurrentMerge.count {
                        it is CartMergeResult.AlreadyMerged || it is CartMergeResult.SessionConflict
                    },
                )
                assertTrue(repo.getCartSnapshot(sess2).isEmpty())

                // 5. Rollback on QuantityLimitExceeded (> 99) mid-merge on "sess_overflow"
                val accABurgerId =
                    repo.getCartSnapshot(accountA).first { it.foodId == "food_016" }.id
                assertTrue(
                    repo.updateItemQuantity(accountA, accABurgerId, 60)
                        is CartOperationResult.Success
                )
                val sessOverflow = requireActiveGuest(repo)
                assertEquals(CartOwner.Guest("sess_overflow"), sessOverflow)
                assertTrue(
                    repo.addItem(sessOverflow, pizzaOld, 2, "Mới") is CartOperationResult.Success
                )
                assertTrue(
                    repo.addItem(sessOverflow, burger, 50, "Không hành")
                        is CartOperationResult.Success
                )

                val accABeforeOverflow = repo.getCartSnapshot(accountA)
                val guestBeforeOverflow = repo.getCartSnapshot(sessOverflow)

                val overflowMerge = repo.mergeGuestCartToAccount("sess_overflow", accountA)
                assertEquals(
                    CartMergeResult.QuantityLimitExceeded(
                        foodId = "food_016",
                        normalizedNote = "Không hành",
                        existingAccountQuantity = 60,
                        guestQuantity = 50,
                    ),
                    overflowMerge,
                )
                assertEquals(accABeforeOverflow, repo.getCartSnapshot(accountA))
                assertEquals(guestBeforeOverflow, repo.getCartSnapshot(sessOverflow))
                assertNull(db.cartDao().findGuestMergeReceipt("sess_overflow"))

                // 6. Real SQLite trigger rollback on receipt insert -> full rollback, retry after
                // recovery succeeds on the SAME active session
                val guestBurgerId = guestBeforeOverflow.first { it.foodId == "food_016" }.id
                assertTrue(
                    repo.updateItemQuantity(sessOverflow, guestBurgerId, 5)
                        is CartOperationResult.Success
                )
                val accABeforeTrigger = repo.getCartSnapshot(accountA)
                val guestBeforeTrigger = repo.getCartSnapshot(sessOverflow)

                db.openHelper.writableDatabase.execSQL(
                    """
                    CREATE TEMP TRIGGER fail_merge_receipt_insert
                    BEFORE INSERT ON guest_cart_merges
                    BEGIN
                        SELECT RAISE(ABORT, 'simulated_receipt_io_failure');
                    END;
                    """
                        .trimIndent()
                )
                val failedTriggerMerge = repo.mergeGuestCartToAccount("sess_overflow", accountA)
                assertTrue(failedTriggerMerge is CartMergeResult.StorageError)
                assertEquals(accABeforeTrigger, repo.getCartSnapshot(accountA))
                assertEquals(guestBeforeTrigger, repo.getCartSnapshot(sessOverflow))
                assertEquals(sessOverflow, repo.getActiveGuestOwner())
                assertNull(db.cartDao().findGuestMergeReceipt("sess_overflow"))

                db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_merge_receipt_insert;")
                val recoveredMerge = repo.mergeGuestCartToAccount("sess_overflow", accountA)
                assertEquals(
                    CartMergeResult.Merged(
                        guestSessionId = "sess_overflow",
                        targetOwner = accountA,
                        mergedLineCount = 2,
                        mergedTotalQuantity = 7,
                    ),
                    recoveredMerge,
                )
                assertTrue(repo.getCartSnapshot(sessOverflow).isEmpty())
                assertEquals(
                    65,
                    repo.getCartSnapshot(accountA).first { it.foodId == "food_016" }.quantity,
                )

                // 7. Merging an empty active guest session records its receipt so a stale replay
                // cannot swallow later guest items
                val sessEmpty = requireActiveGuest(repo)
                assertEquals(CartOwner.Guest("sess_empty_1"), sessEmpty)
                val emptyMerge = repo.mergeGuestCartToAccount("sess_empty_1", accountA)
                assertEquals(
                    CartMergeResult.Merged(
                        guestSessionId = "sess_empty_1",
                        targetOwner = accountA,
                        mergedLineCount = 0,
                        mergedTotalQuantity = 0,
                    ),
                    emptyMerge,
                )
                val sessAfterEmpty = requireActiveGuest(repo)
                assertEquals(CartOwner.Guest("sess_after_empty"), sessAfterEmpty)
                assertTrue(
                    repo.addItem(sessAfterEmpty, drink, 1, "Sau khi trống")
                        is CartOperationResult.Success
                )
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_empty_1", accountA)
                        is CartMergeResult.AlreadyMerged
                )
                assertEquals(1, repo.getCartSnapshot(sessAfterEmpty).size)
            }
        }

    @Test
    fun tc05_fileBackedRoomDatabase_persistsCartActiveGuestSessionAndMergeReceiptAcrossFullCloseAndReopen() =
        runBlocking {
            val dbName = "test_room_cart_tc05_${UUID.randomUUID().toString().take(8)}.db"
            targetContext.deleteDatabase(dbName)
            val account = CartOwner.Account("uid_persist_01")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val pepperoni =
                sampleFood(id = "food_002", name = "Pizza xúc xích Pepperoni", priceVnd = 119_000L)

            try {
                // Phase 1: open file DB, write guest + account items, merge session 1, start
                // session 2, close DB completely
                val db1 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo1 =
                        CartRepositoryImpl(
                            db1,
                            db1.cartDao(),
                            System::currentTimeMillis,
                            sequenceSessionIds("sess_persist_1", "sess_persist_2"),
                        )
                    val guest1 = requireActiveGuest(repo1)
                    assertEquals(CartOwner.Guest("sess_persist_1"), guest1)
                    assertTrue(
                        repo1.addItem(guest1, pizza, 2, "Không hành") is CartOperationResult.Success
                    )
                    assertTrue(
                        repo1.addItem(account, pepperoni, 1, "Thêm phô mai")
                            is CartOperationResult.Success
                    )
                    val merged = repo1.mergeGuestCartToAccount("sess_persist_1", account)
                    assertTrue(merged is CartMergeResult.Merged)

                    // Leave a fresh active guest session with an item across DB restart
                    val guest2 = requireActiveGuest(repo1)
                    assertEquals(CartOwner.Guest("sess_persist_2"), guest2)
                    assertTrue(
                        repo1.addItem(guest2, pizza, 3, "Ít cay") is CartOperationResult.Success
                    )
                } finally {
                    db1.close()
                }
                assertTrue(
                    "Expected SQLite DB file to exist on disk",
                    targetContext.getDatabasePath(dbName).exists(),
                )

                // Phase 2: reopen brand-new AppDatabase & CartRepositoryImpl on the SAME file DB
                val db2 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo2 = CartRepositoryImpl(db2, db2.cartDao())
                    val restoredAccount = repo2.getCartSnapshot(account)
                    assertEquals(2, restoredAccount.size)
                    assertEquals(
                        CartTotalResult.Success(
                            CartTotalSummary(
                                lineCount = 2,
                                totalQuantity = 3,
                                subtotalVnd = 297_000L,
                            )
                        ),
                        calculateCartTotal(restoredAccount),
                    )
                    val restoredPizza = restoredAccount.first { it.foodId == "food_001" }
                    assertEquals("Pizza phô mai Margherita", restoredPizza.foodName)
                    assertEquals(89_000L, restoredPizza.unitPriceVnd)
                    assertEquals(2, restoredPizza.quantity)
                    assertEquals("Không hành", restoredPizza.note)

                    // Active guest session "sess_persist_2" and its items survive full reopen
                    val restoredActiveGuest = repo2.getActiveGuestOwner()
                    assertEquals(CartOwner.Guest("sess_persist_2"), restoredActiveGuest)
                    val restoredGuest = repo2.getCartSnapshot(restoredActiveGuest!!)
                    assertEquals(1, restoredGuest.size)
                    assertEquals(3, restoredGuest.single().quantity)
                    assertEquals("Ít cay", restoredGuest.single().note)

                    // Replaying "sess_persist_1" AFTER reopen MUST return AlreadyMerged and NOT
                    // steal "sess_persist_2"
                    val replayAfterReopen = repo2.mergeGuestCartToAccount("sess_persist_1", account)
                    assertTrue(replayAfterReopen is CartMergeResult.AlreadyMerged)
                    assertEquals(2, repo2.getCartSnapshot(account).size)
                    assertEquals(1, repo2.getCartSnapshot(restoredActiveGuest).size)
                } finally {
                    db2.close()
                }
            } finally {
                targetContext.deleteDatabase(dbName)
            }
        }

    @Test
    fun hiltProvision_schemaV1AndV2Assets_mainThreadProtection_andTinyDbBoundaryIsolation() =
        runBlocking {
            // 1. Verify exported Room v1 AND v2 schema JSON assets exist and match expected tables
            val schemaV1 =
                JSONObject(
                    testContext.assets
                        .open("com.example.foodapp.data.local.AppDatabase/1.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                )
            val dbV1 = schemaV1.getJSONObject("database")
            assertEquals(1, dbV1.getInt("version"))
            val v1Tables =
                (0 until dbV1.getJSONArray("entities").length())
                    .map { dbV1.getJSONArray("entities").getJSONObject(it).getString("tableName") }
                    .toSet()
            assertEquals(setOf("cart_items", "guest_cart_merges"), v1Tables)

            val schemaV2 =
                JSONObject(
                    testContext.assets
                        .open("com.example.foodapp.data.local.AppDatabase/2.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                )
            val dbV2 = schemaV2.getJSONObject("database")
            assertEquals(2, dbV2.getInt("version"))
            val v2Tables =
                (0 until dbV2.getJSONArray("entities").length())
                    .map { dbV2.getJSONArray("entities").getJSONObject(it).getString("tableName") }
                    .toSet()
            assertEquals(setOf("cart_items", "guest_cart_merges", "guest_sessions"), v2Tables)

            val schemaV3 =
                JSONObject(
                    testContext.assets
                        .open("com.example.foodapp.data.local.AppDatabase/3.json")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                )
            val dbV3 = schemaV3.getJSONObject("database")
            assertEquals(3, dbV3.getInt("version"))
            val v3Tables =
                (0 until dbV3.getJSONArray("entities").length())
                    .map { dbV3.getJSONArray("entities").getJSONObject(it).getString("tableName") }
                    .toSet()
            assertEquals(setOf("cart_items", "guest_cart_merges", "guest_sessions"), v3Tables)

            // 2. Verify real Hilt SingletonComponent provides AppDatabase, CartDao, CartRepository,
            // UseCase
            val ep1 =
                EntryPointAccessors.fromApplication(
                    targetContext,
                    CartFoundationDebugEntryPoint::class.java,
                )
            val ep2 =
                EntryPointAccessors.fromApplication(
                    targetContext,
                    CartFoundationDebugEntryPoint::class.java,
                )
            val appDb = ep1.appDatabase()
            val cartRepo = ep1.cartRepository()
            assertSame(appDb, ep2.appDatabase())
            assertSame(cartRepo, ep2.cartRepository())
            assertTrue(cartRepo is CartRepositoryImpl)
            assertEquals(AppDatabase.DATABASE_NAME, appDb.openHelper.databaseName)
            assertNotNull(ep1.cartDao())
            assertNotNull(ep1.calculateCartTotalUseCase())

            // 3. Verify AppDatabase does NOT enable allowMainThreadQueries while suspend
            // CartRepository is main-safe
            val mainThreadRawQueryBlocked =
                withContext(Dispatchers.Main) {
                    try {
                        appDb.query("SELECT 1", null).close()
                        false
                    } catch (e: IllegalStateException) {
                        e.message?.contains("main thread", ignoreCase = true) == true
                    }
                }
            assertTrue(
                "AppDatabase must forbid synchronous main-thread queries",
                mainThreadRawQueryBlocked,
            )

            // 4. TC27 legacy SharedPreferences boundary: populate BOTH legacy CartList &
            // CartList_v2 plus an unrelated preference -> open an isolated file-backed Room DB
            // fixture (independent of any prior app/E2E data on the device) and verify fresh Room
            // cart starts EMPTY (neither key is imported) while SharedPreferences keys are never
            // wiped or written back.
            val legacyPrefsName = "test_tc27_legacy_${UUID.randomUUID().toString().take(8)}"
            val legacyPrefs =
                targetContext.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
            val isolatedDbName = "test_tc27_boundary_${UUID.randomUUID().toString().take(8)}.db"
            val isolatedDb =
                Room.databaseBuilder(targetContext, AppDatabase::class.java, isolatedDbName).build()
            val isolatedCartRepo = CartRepositoryImpl(isolatedDb, isolatedDb.cartDao())
            try {
                val legacyCartListJson =
                    """[{"Title":"Legacy Pizza","Price":9.99,"numberInCart":2}]"""
                val legacyCartV2Json =
                    """[{"foodId":"food_001","foodName":"Pizza","unitPriceVnd":89000,"quantity":2}]"""
                legacyPrefs
                    .edit()
                    .putString("CartList", legacyCartListJson)
                    .putString("CartList_v2", legacyCartV2Json)
                    .putString("unrelated_user_setting", "must_remain_intact")
                    .commit()

                // Calling suspend CartRepository from Dispatchers.Main succeeds off-main-thread
                // and confirms zero legacy SharedPreferences data was imported into a fresh Room DB
                val activeGuestOnFreshDb =
                    withContext(Dispatchers.Main) { isolatedCartRepo.getActiveGuestOwner() }
                assertTrue(
                    "New Room cart must start empty regardless of legacy SharedPreferences data",
                    activeGuestOnFreshDb == null ||
                        withContext(Dispatchers.Main) {
                            isolatedCartRepo.getCartSnapshot(activeGuestOnFreshDb).isEmpty()
                        },
                )
                // Also verify Hilt-provided CartRepository remains responsive off main thread
                withContext(Dispatchers.Main) { cartRepo.getActiveGuestOwner() }
                assertEquals(legacyCartListJson, legacyPrefs.getString("CartList", null))
                assertEquals(legacyCartV2Json, legacyPrefs.getString("CartList_v2", null))
                assertEquals(
                    "must_remain_intact",
                    legacyPrefs.getString("unrelated_user_setting", null),
                )
            } finally {
                isolatedDb.close()
                targetContext.deleteDatabase(isolatedDbName)
                legacyPrefs.edit().clear().commit()
            }
        }

    @Test
    fun conditionalPriceUpdateAndConflictGuards_onRealRoomSqlite_preserveLineIdentityAndAtomicity() =
        runBlocking {
            val clock = AtomicLong(1_000L)
            withInMemoryDb(clockMillis = { clock.getAndAdd(100L) }) { _, repo ->
                val guest = requireActiveGuest(repo)
                val pizza89 = sampleFood(id = "food_001", priceVnd = 89_000L)
                val pizza95 = pizza89.copy(priceVnd = 95_000L)
                val pizza99 = pizza89.copy(priceVnd = 99_000L)

                val lineA =
                    (repo.addItem(guest, pizza89, 2, "Ít cay") as CartOperationResult.Success).value
                val lineB =
                    (repo.addItem(guest, pizza95, 1, "Không hành") as CartOperationResult.Success)
                        .value

                // Duplicate add with rejectIfExistingPriceDiffers=true blocks silent price
                // overwrite
                val addConflict =
                    repo.addItem(
                        owner = guest,
                        food = pizza95,
                        quantity = 1,
                        note = "  Ít cay  ",
                        rejectIfExistingPriceDiffers = true,
                    )
                assertEquals(
                    CartOperationResult.PriceChangedConflict(lineA.id, 89_000L, 95_000L),
                    addConflict,
                )

                // Colliding note merge across mismatched prices is rejected atomically
                val mergeConflict =
                    repo.updateItemNote(
                        owner = guest,
                        cartItemId = lineB.id,
                        newNote = "Ít cay",
                        rejectIfMergedPriceDiffers = true,
                    )
                assertEquals(
                    CartOperationResult.PriceChangedConflict(lineA.id, 89_000L, 95_000L),
                    mergeConflict,
                )
                assertEquals(2, repo.getCartSnapshot(guest).size)

                // Conditional in-place price update rejects stale expected price
                val staleExpected = repo.updateItemPriceSnapshot(guest, lineA.id, 80_000L, pizza95)
                assertEquals(
                    CartOperationResult.PriceChangedConflict(lineA.id, 89_000L, 95_000L),
                    staleExpected,
                )

                // Conditional in-place price update preserves id, owner, qty, note, createdAt
                val updated =
                    (repo.updateItemPriceSnapshot(guest, lineA.id, 89_000L, pizza95)
                            as CartOperationResult.Success)
                        .value
                assertEquals(lineA.id, updated.id)
                assertEquals(guest, updated.owner)
                assertEquals(2, updated.quantity)
                assertEquals("Ít cay", updated.note)
                assertEquals(lineA.createdAt, updated.createdAt)
                assertEquals(95_000L, updated.unitPriceVnd)

                // Subsequent stale expected price 89k now fails with PriceChangedConflict(95k ->
                // 99k)
                val secondConflict = repo.updateItemPriceSnapshot(guest, lineA.id, 89_000L, pizza99)
                assertEquals(
                    CartOperationResult.PriceChangedConflict(lineA.id, 95_000L, 99_000L),
                    secondConflict,
                )
            }
        }

    @Test
    fun task412_p201_realRoom_atomicFirstGuestCreation_rejectsConcurrentOwnerAndHandlesReopen() =
        runBlocking {
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val dbName = "task412_p201_atomic_first_${System.nanoTime()}.db"
            try {
                // 1. Concurrent first-guest add requests on real SQLite: exactly 1 succeeds,
                //    the other receives SessionInactive(ALREADY_ACTIVE), single active guest row!
                val db1 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                val winnerOwner: CartOwner.Guest
                try {
                    val repo = CartRepositoryImpl(db1, db1.cartDao())
                    val startGate = kotlinx.coroutines.CompletableDeferred<Unit>()
                    val r1 =
                        async(Dispatchers.IO) {
                            startGate.await()
                            repo.addItemToNewFirstGuestIfNone(pizza, 1, "REQ_1")
                        }
                    val r2 =
                        async(Dispatchers.IO) {
                            startGate.await()
                            repo.addItemToNewFirstGuestIfNone(pizza, 1, "REQ_2")
                        }
                    startGate.complete(Unit)
                    val results = listOf(r1.await(), r2.await())
                    val successes = results.filterIsInstance<CartOperationResult.Success<*>>()
                    val rejections = results.filterIsInstance<CartOperationResult.SessionInactive>()
                    assertEquals(1, successes.size)
                    assertEquals(1, rejections.size)
                    assertEquals(
                        GuestSessionInactiveReason.ALREADY_ACTIVE,
                        rejections.single().reason,
                    )

                    winnerOwner = repo.getActiveGuestOwner()!!
                    val rows = repo.getCartSnapshot(winnerOwner)
                    assertEquals(1, rows.size)
                    assertEquals(1, rows.single().quantity)

                    // 2. Same active session accumulates normally via addItem
                    val merged =
                        repo.addItem(winnerOwner, pizza, 2, rows.single().note)
                            as CartOperationResult.Success
                    assertEquals(3, merged.value.quantity)

                    // 3. Guest B replaces active session with OTHER x 2; a stale
                    //    addItemToNewFirstGuestIfNone MUST be rejected leaving B untouched!
                    val guestB =
                        (repo.startNewGuestSession(clearPreviousItems = true)
                                as CartOperationResult.Success)
                            .value
                    assertTrue(
                        repo.addItem(guestB, pizza, 2, "OTHER") is CartOperationResult.Success
                    )
                    val staleFirstAdd =
                        repo.addItemToNewFirstGuestIfNone(pizza, 1, "ORIGINAL_REQUEST")
                    assertEquals(
                        CartOperationResult.SessionInactive(
                            guestSessionId = guestB.sessionId,
                            reason = GuestSessionInactiveReason.ALREADY_ACTIVE,
                        ),
                        staleFirstAdd,
                    )
                    val rowsB = repo.getCartSnapshot(guestB)
                    assertEquals(listOf("OTHER" to 2), rowsB.map { it.note to it.quantity })
                } finally {
                    db1.close()
                }

                // 4. Reopen disk DB: Guest B's OTHER x 2 persists cleanly and write-aborted
                //    first-add on fresh empty DB creates zero orphan sessions
                val db2 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build()
                try {
                    val repo2 = CartRepositoryImpl(db2, db2.cartDao())
                    val persistedOwner = repo2.getActiveGuestOwner()!!
                    assertEquals(
                        listOf("OTHER" to 2),
                        repo2.getCartSnapshot(persistedOwner).map { it.note to it.quantity },
                    )
                    // End Guest B -> no active owner -> aborted first-add BEFORE session creation
                    // creates NO orphan session
                    assertTrue(
                        repo2.endGuestSession(persistedOwner, clearItems = true)
                            is CartOperationResult.Success
                    )
                    assertNull(repo2.getActiveGuestOwner())
                    val abortedBeforeCreate =
                        repo2.addItemToNewFirstGuestIfNone(
                            food = pizza,
                            quantity = 1,
                            note = "ABORTED_BEFORE_CREATE",
                            isWriteStillValid = { false },
                        )
                    assertEquals(CartOperationResult.WriteAborted, abortedBeforeCreate)
                    assertNull(repo2.getActiveGuestOwner())

                    // Aborted AFTER session creation inside the same Room transaction (callback
                    // returns true on check #1, false on check #2) MUST roll back the newly
                    // created guest session leaving ZERO orphan sessions, and a subsequent valid
                    // first-add MUST succeed cleanly!
                    var checkCount = 0
                    val abortedAfterCreate =
                        repo2.addItemToNewFirstGuestIfNone(
                            food = pizza,
                            quantity = 1,
                            note = "ABORTED_AFTER_CREATE",
                            isWriteStillValid = { ++checkCount == 1 },
                        )
                    assertEquals(2, checkCount)
                    assertEquals(CartOperationResult.WriteAborted, abortedAfterCreate)
                    assertNull(repo2.getActiveGuestOwner())

                    val freshFirstAdd =
                        repo2.addItemToNewFirstGuestIfNone(
                            food = pizza,
                            quantity = 1,
                            note = "FRESH_AFTER_ROLLBACK",
                            isWriteStillValid = { true },
                        )
                    assertTrue(freshFirstAdd is CartOperationResult.Success)
                    val freshOwner = repo2.getActiveGuestOwner()!!
                    assertEquals(
                        listOf("FRESH_AFTER_ROLLBACK" to 1),
                        repo2.getCartSnapshot(freshOwner).map { it.note to it.quantity },
                    )
                } finally {
                    db2.close()
                }
            } finally {
                targetContext.deleteDatabase(dbName)
            }
        }

    @Test
    fun migration2To3And1To3_preservesExistingData_andEnforcesPersistentPendingMergeOwnership():
        Unit = runBlocking {
        val helper =
            MigrationTestHelper(
                InstrumentationRegistry.getInstrumentation(),
                AppDatabase::class.java,
            )
        val dbName = "migration_2_3_${UUID.randomUUID()}.db"
        try {
            // 1. Seed schema v2 with an active guest session, account cart, and prior merge receipt
            helper.createDatabase(dbName, 2).apply {
                execSQL(
                    """
                    INSERT INTO guest_sessions (session_id, state, active_slot, created_at, ended_at)
                    VALUES ('sess_v2_active', 'ACTIVE', 1, 1000, NULL)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO guest_sessions (session_id, state, active_slot, created_at, ended_at)
                    VALUES ('sess_v2_merged', 'MERGED', NULL, 500, 600)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO guest_cart_merges (guest_session_id, target_owner_key, merged_line_count, merged_total_quantity, merged_at)
                    VALUES ('sess_v2_merged', 'user:uid_a', 1, 2, 600)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO cart_items (owner_key, food_id, food_name, image_path, unit_price_vnd, quantity, normalized_note, created_at, updated_at)
                    VALUES ('guest:sess_v2_active', 'food_001', 'Pizza', 'file:///android_asset/food/margherita.jpg', 95000, 2, 'PRIVATE_V2', 1000, 1000)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO cart_items (owner_key, food_id, food_name, image_path, unit_price_vnd, quantity, normalized_note, created_at, updated_at)
                    VALUES ('user:uid_a', 'food_002', 'Burger', 'file:///android_asset/food/burger.jpg', 59000, 1, '', 900, 900)
                    """
                        .trimIndent()
                )
                close()
            }

            // 2. Run explicit non-destructive MIGRATION_2_3 and validate schema v3
            helper.runMigrationsAndValidate(dbName, 3, true, AppDatabase.MIGRATION_2_3).close()

            // 3. Reopen with Room v3 and verify all v2 data preserved + PENDING_MERGE isolation
            // works
            val migratedDb =
                Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName)
                    .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                    .build()
            try {
                val repo = CartRepositoryImpl(migratedDb, migratedDb.cartDao())
                val activeV2 = repo.getActiveGuestOwner()
                assertEquals(CartOwner.Guest("sess_v2_active"), activeV2)
                assertEquals(1, repo.getCartSnapshot(CartOwner.Account("uid_a")).size)
                assertNotNull(migratedDb.cartDao().findGuestMergeReceipt("sess_v2_merged"))

                // Park active v2 guest under uid_a & start fresh Guest -> verify durable isolation
                val parked =
                    (repo.parkActiveGuestSessionForAccount(
                            CartOwner.Account("uid_a"),
                            startFreshGuest = true,
                        ) as CartOperationResult.Success)
                        .value
                assertEquals(CartOwner.Guest("sess_v2_active"), parked)
                val newActive = repo.getActiveGuestOwner()!!
                assertFalse(newActive == parked)
                assertTrue(repo.getCartSnapshot(newActive).isEmpty())

                // Only uid_a sees/owns the parked session; uid_b is strictly blocked
                assertEquals(
                    listOf(CartOwner.Guest("sess_v2_active")),
                    (repo.getPendingGuestOwnersForAccount(CartOwner.Account("uid_a"))
                            as CartOperationResult.Success)
                        .value,
                )
                assertTrue(
                    (repo.getPendingGuestOwnersForAccount(CartOwner.Account("uid_b"))
                            as CartOperationResult.Success)
                        .value
                        .isEmpty()
                )
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_v2_active", CartOwner.Account("uid_b"))
                        is CartMergeResult.SessionConflict
                )
                assertTrue(
                    repo.discardPendingGuestSessionForAccount(
                        "sess_v2_active",
                        CartOwner.Account("uid_b"),
                    ) is CartOperationResult.SessionInactive
                )
                // uid_a merges cleanly ONCE
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_v2_active", CartOwner.Account("uid_a"))
                        is CartMergeResult.Merged
                )
                assertEquals(2, repo.getCartSnapshot(CartOwner.Account("uid_a")).size)
            } finally {
                migratedDb.close()
            }
        } finally {
            targetContext.deleteDatabase(dbName)
        }
    }
}
