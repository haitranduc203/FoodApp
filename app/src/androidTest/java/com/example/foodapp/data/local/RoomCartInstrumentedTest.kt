package com.example.foodapp.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.Helper.ManagmentCart
import com.example.foodapp.Helper.TinyDB
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.CartTotalSummary
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import dagger.hilt.android.EntryPointAccessors
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private suspend fun withInMemoryDb(
        clockMillis: () -> Long = System::currentTimeMillis,
        block: suspend (AppDatabase, CartRepositoryImpl) -> Unit,
    ) {
        val db = Room.inMemoryDatabaseBuilder(targetContext, AppDatabase::class.java).build()
        val repo = CartRepositoryImpl(db, db.cartDao(), clockMillis)
        try {
            block(db, repo)
        } finally {
            db.close()
        }
    }

    @Test
    fun daoUniqueIndex_rejectsDuplicateOwnerFoodAndNormalizedNote_atSqliteLevel() = runBlocking {
        withInMemoryDb { db, _ ->
            val dao = db.cartDao()
            val base =
                CartEntity(
                    ownerKey = CartOwner.Guest.storageKey,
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

            // Different note and different owner succeed cleanly
            val diffNoteId = dao.insert(base.copy(id = 0L, normalizedNote = "ít cay"))
            val diffOwnerId =
                dao.insert(base.copy(id = 0L, ownerKey = CartOwner.Account("guest").storageKey))
            assertTrue(diffNoteId > id1)
            assertTrue(diffOwnerId > diffNoteId)
        }
    }

    @Test
    fun tc03AndTc04_sameFoodSameNormalizedNoteAccumulates_differentNotesSeparate_andTotalsMatch() =
        runBlocking {
            val clock = AtomicLong(10_000L)
            withInMemoryDb(clockMillis = { clock.addAndGet(100L) }) { _, repo ->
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
                val add1 = repo.addItem(CartOwner.Guest, pizza, 1, null)
                assertTrue(add1 is CartOperationResult.Success)
                val add2 = repo.addItem(CartOwner.Guest, pizza.copy(priceVnd = 89_000L), 1, "   ")
                assertTrue(add2 is CartOperationResult.Success)
                assertEquals(
                    (add1 as CartOperationResult.Success).value.id,
                    (add2 as CartOperationResult.Success).value.id,
                )
                assertEquals(2, add2.value.quantity)
                assertEquals("", add2.value.note)

                // Add pepperoni with note -> 2 × 89.000 + 1 × 119.000 = 297.000 ₫
                val addPep = repo.addItem(CartOwner.Guest, pepperoni, 1, "  Thêm phô mai  ")
                assertTrue(addPep is CartOperationResult.Success)
                assertEquals("Thêm phô mai", (addPep as CartOperationResult.Success).value.note)

                val twoLineSnapshot = repo.getCartSnapshot(CartOwner.Guest)
                assertEquals(2, twoLineSnapshot.size)
                assertEquals(
                    CartTotalResult.Success(
                        CartTotalSummary(lineCount = 2, totalQuantity = 3, subtotalVnd = 297_000L)
                    ),
                    calculateCartTotal(twoLineSnapshot),
                )

                // TC04: Same food_001 with distinct notes ("Ít cay" vs "ít cay" vs "") -> separate
                // lines
                val addMild = repo.addItem(CartOwner.Guest, pizza, 2, "  Ít cay  ")
                val addLowerMild = repo.addItem(CartOwner.Guest, pizza, 1, "ít cay")
                assertTrue(addMild is CartOperationResult.Success)
                assertTrue(addLowerMild is CartOperationResult.Success)

                val observed = repo.observeCart(CartOwner.Guest).first()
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
                    repo.updateItemQuantity(CartOwner.Guest, add1.value.id, 99)
                        is CartOperationResult.Success
                )
                val exceeded = repo.addItem(CartOwner.Guest, pizza, 1, "")
                assertEquals(
                    CartOperationResult.QuantityLimitExceeded(
                        currentQuantity = 99,
                        requestedQuantity = 1,
                    ),
                    exceeded,
                )
                val afterReject =
                    repo.getCartSnapshot(CartOwner.Guest).first { it.id == add1.value.id }
                assertEquals(99, afterReject.quantity)
            }
        }

    @Test
    fun ownerScopedMutations_andCollidingNoteMerge_withRollbackOnSqliteError() = runBlocking {
        val clock = AtomicLong(20_000L)
        withInMemoryDb(clockMillis = { clock.addAndGet(100L) }) { db, repo ->
            val ownerA = CartOwner.Account("uid_A")
            val ownerB = CartOwner.Account("uid_B")
            val uidNamedGuest = CartOwner.Account("guest")
            val pizzaV1 = sampleFood(id = "food_001", priceVnd = 89_000L)
            val pizzaV2 =
                sampleFood(id = "food_001", name = "Pizza Margherita Mới", priceVnd = 95_000L)

            val guestLine =
                (repo.addItem(CartOwner.Guest, pizzaV1, 1, "") as CartOperationResult.Success).value
            val uidGuestLine =
                (repo.addItem(uidNamedGuest, pizzaV1, 2, "") as CartOperationResult.Success).value
            val aLine1 =
                (repo.addItem(ownerA, pizzaV1, 2, "Ít cay") as CartOperationResult.Success).value
            val aLine2 =
                (repo.addItem(ownerA, pizzaV2, 3, "Không hành") as CartOperationResult.Success)
                    .value
            val bLine = (repo.addItem(ownerB, pizzaV1, 4, "") as CartOperationResult.Success).value

            // Guest vs Account("guest") isolation
            assertEquals(1, repo.getCartSnapshot(CartOwner.Guest).single().quantity)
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
            // Rollback must restore target quantity to 2 (NOT 5) and keep source row intact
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
            assertEquals(1, repo.getCartSnapshot(CartOwner.Guest).size)
            assertEquals(CartOperationResult.NotFound, repo.removeItem(ownerB, bLine.id))

            // Flow reactivity: observe ownerB live emissions while ownerA also writes -> ownerB
            // sees only its own updates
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
                val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)

                val results =
                    withContext(Dispatchers.IO) {
                        (1..20)
                            .map {
                                async {
                                    repo.addItem(
                                        owner = CartOwner.Guest,
                                        food = pizza,
                                        quantity = 1,
                                        note = "  Ít cay  ",
                                    )
                                }
                            }
                            .awaitAll()
                    }
                assertTrue(results.all { it is CartOperationResult.Success })
                val rows = repo.getCartSnapshot(CartOwner.Guest)
                assertEquals(1, rows.size)
                assertEquals(20, rows.single().quantity)

                // Concurrent boundary race: two coroutines each try to add 50 (20 + 50 = 70 OK, +
                // 50 = 120 > 99)
                val boundaryResults =
                    withContext(Dispatchers.IO) {
                        listOf(
                                async { repo.addItem(CartOwner.Guest, pizza, 50, "Ít cay") },
                                async { repo.addItem(CartOwner.Guest, pizza, 50, "Ít cay") },
                            )
                            .awaitAll()
                    }
                assertEquals(1, boundaryResults.count { it is CartOperationResult.Success })
                assertEquals(
                    1,
                    boundaryResults.count { it is CartOperationResult.QuantityLimitExceeded },
                )
                assertEquals(70, repo.getCartSnapshot(CartOwner.Guest).single().quantity)
            }
        }

    @Test
    fun tc17AndTc27_guestToAccountMerge_idempotentRetry_staleRetryProtection_concurrencyAndRollback() =
        runBlocking {
            val clock = AtomicLong(30_000L)
            withInMemoryDb(clockMillis = { clock.addAndGet(100L) }) { db, repo ->
                val accountA = CartOwner.Account("uid_A")
                val accountB = CartOwner.Account("uid_B")
                val pizzaOld = sampleFood(id = "food_001", priceVnd = 89_000L)
                val pizzaNew = sampleFood(id = "food_001", priceVnd = 92_000L)
                val burger =
                    sampleFood(id = "food_016", name = "Burger bò cay Jalapeño", priceVnd = 79_000L)
                val drink = sampleFood(id = "food_050", name = "Trà đào cam sả", priceVnd = 35_000L)

                // Account A has pizzaOld (qty 3, t=30100); Account B has drink (qty 4)
                assertTrue(repo.addItem(accountA, pizzaOld, 3, "") is CartOperationResult.Success)
                assertTrue(repo.addItem(accountB, drink, 4, "Ít đá") is CartOperationResult.Success)

                // Guest session "sess_1" adds pizzaNew (qty 2, newer t=30300) and burger (qty 1)
                assertTrue(
                    repo.addItem(CartOwner.Guest, pizzaNew, 2, null) is CartOperationResult.Success
                )
                assertTrue(
                    repo.addItem(CartOwner.Guest, burger, 1, "Không hành")
                        is CartOperationResult.Success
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
                assertTrue(repo.getCartSnapshot(CartOwner.Guest).isEmpty())
                val accAAfter1 = repo.getCartSnapshot(accountA)
                assertEquals(2, accAAfter1.size)
                assertEquals(5, accAAfter1.first { it.foodId == "food_001" }.quantity)
                assertEquals(92_000L, accAAfter1.first { it.foodId == "food_001" }.unitPriceVnd)
                assertEquals(1, accAAfter1.first { it.foodId == "food_016" }.quantity)
                // Account B completely untouched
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
                assertTrue(
                    repo.addItem(CartOwner.Guest, drink, 2, "Nhiều đá")
                        is CartOperationResult.Success
                )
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
                // Guest cart STILL holds drink qty 2 untouched!
                assertEquals(2, repo.getCartSnapshot(CartOwner.Guest).single().quantity)
                assertEquals(1, repo.getCartSnapshot(accountB).size)

                // 4. Fresh session "sess_2" merges cleanly into Account B (concurrent race with
                // another caller)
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
                assertTrue(repo.getCartSnapshot(CartOwner.Guest).isEmpty())

                // 5. Rollback on QuantityLimitExceeded (> 99) mid-merge:
                //    Account A has food_016 ("Không hành") qty 1 -> raise to 60.
                //    Guest adds food_001 ("Mới") qty 2 (valid!) + food_016 ("Không hành") qty 50
                // (60+50=110 > 99).
                val accABurgerId =
                    repo.getCartSnapshot(accountA).first { it.foodId == "food_016" }.id
                assertTrue(
                    repo.updateItemQuantity(accountA, accABurgerId, 60)
                        is CartOperationResult.Success
                )
                assertTrue(
                    repo.addItem(CartOwner.Guest, pizzaOld, 2, "Mới") is CartOperationResult.Success
                )
                assertTrue(
                    repo.addItem(CartOwner.Guest, burger, 50, "Không hành")
                        is CartOperationResult.Success
                )

                val accABeforeOverflow = repo.getCartSnapshot(accountA)
                val guestBeforeOverflow = repo.getCartSnapshot(CartOwner.Guest)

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
                // FULL rollback: Account A did NOT receive food_001 ("Mới"), Guest kept BOTH rows,
                // no receipt!
                assertEquals(accABeforeOverflow, repo.getCartSnapshot(accountA))
                assertEquals(guestBeforeOverflow, repo.getCartSnapshot(CartOwner.Guest))
                assertEquals(null, db.cartDao().findGuestMergeReceipt("sess_overflow"))

                // 6. Real SQLite trigger rollback on receipt insert -> full rollback, retry after
                // recovery succeeds!
                val guestBurgerId = guestBeforeOverflow.first { it.foodId == "food_016" }.id
                assertTrue(
                    repo.updateItemQuantity(CartOwner.Guest, guestBurgerId, 5)
                        is CartOperationResult.Success
                )
                val accABeforeTrigger = repo.getCartSnapshot(accountA)
                val guestBeforeTrigger = repo.getCartSnapshot(CartOwner.Guest)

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
                assertEquals(guestBeforeTrigger, repo.getCartSnapshot(CartOwner.Guest))
                assertEquals(null, db.cartDao().findGuestMergeReceipt("sess_overflow"))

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
                assertTrue(repo.getCartSnapshot(CartOwner.Guest).isEmpty())
                assertEquals(
                    65,
                    repo.getCartSnapshot(accountA).first { it.foodId == "food_016" }.quantity,
                )

                // 7. Merging an empty guest session records its receipt so a stale replay cannot
                // swallow later guest items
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
                assertTrue(
                    repo.addItem(CartOwner.Guest, drink, 1, "Sau khi trống")
                        is CartOperationResult.Success
                )
                assertTrue(
                    repo.mergeGuestCartToAccount("sess_empty_1", accountA)
                        is CartMergeResult.AlreadyMerged
                )
                assertEquals(1, repo.getCartSnapshot(CartOwner.Guest).size)
            }
        }

    @Test
    fun tc05_fileBackedRoomDatabase_persistsCartAndMergeReceiptAcrossFullCloseAndReopen() =
        runBlocking {
            val dbName = "test_room_cart_tc05_${UUID.randomUUID().toString().take(8)}.db"
            targetContext.deleteDatabase(dbName)
            val account = CartOwner.Account("uid_persist_01")
            val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
            val pepperoni =
                sampleFood(id = "food_002", name = "Pizza xúc xích Pepperoni", priceVnd = 119_000L)

            try {
                // Phase 1: open file DB, write guest + account items, merge session, close DB
                // completely
                val db1 =
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName).build()
                try {
                    val repo1 = CartRepositoryImpl(db1, db1.cartDao())
                    assertTrue(
                        repo1.addItem(CartOwner.Guest, pizza, 2, "Không hành")
                            is CartOperationResult.Success
                    )
                    assertTrue(
                        repo1.addItem(account, pepperoni, 1, "Thêm phô mai")
                            is CartOperationResult.Success
                    )
                    val merged = repo1.mergeGuestCartToAccount("sess_persist_1", account)
                    assertTrue(merged is CartMergeResult.Merged)
                    // Also leave a fresh guest item for persistence check across restart
                    assertTrue(
                        repo1.addItem(CartOwner.Guest, pizza, 3, "Ít cay")
                            is CartOperationResult.Success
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
                    Room.databaseBuilder(targetContext, AppDatabase::class.java, dbName).build()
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

                    val restoredGuest = repo2.getCartSnapshot(CartOwner.Guest)
                    assertEquals(1, restoredGuest.size)
                    assertEquals(3, restoredGuest.single().quantity)
                    assertEquals("Ít cay", restoredGuest.single().note)

                    // Replaying "sess_persist_1" AFTER reopen MUST return AlreadyMerged and NOT
                    // steal restoredGuest!
                    val replayAfterReopen = repo2.mergeGuestCartToAccount("sess_persist_1", account)
                    assertTrue(replayAfterReopen is CartMergeResult.AlreadyMerged)
                    assertEquals(2, repo2.getCartSnapshot(account).size)
                    assertEquals(1, repo2.getCartSnapshot(CartOwner.Guest).size)
                } finally {
                    db2.close()
                }
            } finally {
                targetContext.deleteDatabase(dbName)
            }
        }

    @Test
    fun hiltProvision_schemaV1Asset_mainThreadProtection_andTinyDbBoundaryIsolation() =
        runBlocking {
            // 1. Verify exported Room v1 schema JSON exists and matches expected tables & unique
            // index
            val schemaText =
                testContext.assets
                    .open("com.example.foodapp.data.local.AppDatabase/1.json")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            val schemaJson = JSONObject(schemaText)
            val dbObj = schemaJson.getJSONObject("database")
            assertEquals(1, dbObj.getInt("version"))
            val entities = dbObj.getJSONArray("entities")
            val tableNames =
                (0 until entities.length())
                    .map { entities.getJSONObject(it).getString("tableName") }
                    .toSet()
            assertEquals(setOf("cart_items", "guest_cart_merges"), tableNames)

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

            // 4. TC27 TinyDB boundary: populate fake legacy CartList & CartList_v2 in isolated
            // prefs ->
            //    verify Room cart stays EMPTY (no auto-import) and legacy ManagmentCart still
            // works!
            val legacyPrefsName = "test_tc27_tinydb_${UUID.randomUUID().toString().take(8)}"
            val legacyPrefs =
                targetContext.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
            try {
                legacyPrefs
                    .edit()
                    .putString(
                        ManagmentCart.LEGACY_CART_STORAGE_KEY,
                        """[{"Title":"Legacy Pizza","Price":9.99,"numberInCart":2}]""",
                    )
                    .commit()
                val tinyDb = TinyDB(legacyPrefs)
                tinyDb.putListCartItems(
                    ManagmentCart.CART_STORAGE_KEY_V2,
                    arrayListOf(CartItem("food_001", "Pizza", "", 89_000L, 2)),
                )
                assertEquals(1, tinyDb.getListCartItems(ManagmentCart.CART_STORAGE_KEY_V2).size)

                // Calling suspend CartRepository from Dispatchers.Main succeeds off-main-thread and
                // returns empty Room cart
                val roomGuestSnapshot =
                    withContext(Dispatchers.Main) { cartRepo.getCartSnapshot(CartOwner.Guest) }
                assertTrue(
                    "New Room cart must start empty regardless of TinyDB data",
                    roomGuestSnapshot.isEmpty(),
                )
                // Legacy TinyDB CartList_v2 remains completely untouched by Room
                assertEquals(1, tinyDb.getListCartItems(ManagmentCart.CART_STORAGE_KEY_V2).size)
                assertFalse(
                    legacyPrefs.getString(ManagmentCart.LEGACY_CART_STORAGE_KEY, "").isNullOrBlank()
                )
            } finally {
                legacyPrefs.edit().clear().commit()
            }
        }
}
