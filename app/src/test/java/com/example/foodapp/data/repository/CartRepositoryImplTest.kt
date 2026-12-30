package com.example.foodapp.data.repository

import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.domain.model.CartFoodInvalidReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestSessionInactiveReason
import com.example.foodapp.testutil.TestMenuFixtures
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CartRepositoryImplTest {

    private val passthroughTx =
        object : CartTransactionRunner {
            override suspend fun <T> run(block: suspend () -> T): T = block()
        }

    private fun activeSession(id: String) =
        GuestSessionEntity(
            sessionId = id,
            state = GuestSessionEntity.STATE_ACTIVE,
            activeSlot = GuestSessionEntity.ACTIVE_SLOT_VALUE,
            createdAt = 1_000L,
            endedAt = null,
        )

    @Test
    fun addItem_rejectsInvalidFoodsAndOutOfRangeQuantitiesWithoutTouchingDao() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 1_000L })
        val guest = CartOwner.Guest("sess_1")
        val validFood = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)

        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INVALID_ID),
            repo.addItem(guest, validFood.copy(id = "  "), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INVALID_PRICE),
            repo.addItem(guest, validFood.copy(priceVnd = 0L), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INACTIVE),
            repo.addItem(guest, validFood.copy(isActive = false), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.OUT_OF_STOCK),
            repo.addItem(guest, validFood.copy(isAvailable = false), 1),
        )
        assertEquals(CartOperationResult.InvalidQuantity(0), repo.addItem(guest, validFood, 0))
        assertEquals(CartOperationResult.InvalidQuantity(-3), repo.addItem(guest, validFood, -3))
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 0, requestedQuantity = 100),
            repo.addItem(guest, validFood, 100),
        )

        coVerify(exactly = 0) { dao.insert(any()) }
        coVerify(exactly = 0) { dao.update(any()) }
        coVerify(exactly = 0) { dao.findByOwnerFoodAndNote(any(), any(), any()) }
        coVerify(exactly = 0) { dao.findGuestSession(any()) }
    }

    @Test
    fun addItem_updateQuantity_updateNote_rejectsExceeding99WithoutMutatingDao() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 2_000L })
        val guest = CartOwner.Guest("sess_1")
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        val existing98 =
            CartEntity(
                id = 7L,
                ownerKey = guest.storageKey,
                foodId = "food_001",
                foodName = food.name,
                imagePath = food.imagePath,
                unitPriceVnd = food.priceVnd,
                quantity = 98,
                normalizedNote = "",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            )

        coEvery { dao.findGuestSession("sess_1") } returns activeSession("sess_1")
        coEvery { dao.findByOwnerFoodAndNote("guest:sess_1", "food_001", "") } returns existing98
        val exceededAdd = repo.addItem(guest, food, 2, "   ")
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 98, requestedQuantity = 2),
            exceededAdd,
        )

        assertEquals(CartOperationResult.InvalidQuantity(0), repo.updateItemQuantity(guest, 7L, 0))
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 0, requestedQuantity = 100),
            repo.updateItemQuantity(guest, 7L, 100),
        )
        assertEquals(CartOperationResult.NotFound, repo.updateItemQuantity(guest, 0L, 1))
        assertEquals(CartOperationResult.NotFound, repo.removeItem(guest, -1L))

        // Note collision 98 + 2 = 100 -> rejected without update or delete
        val sourceQty2 = existing98.copy(id = 8L, quantity = 2, normalizedNote = "Ít cay")
        coEvery { dao.findByIdAndOwner(8L, "guest:sess_1") } returns sourceQty2
        coEvery { dao.findByOwnerFoodAndNote("guest:sess_1", "food_001", "") } returns existing98
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 98, requestedQuantity = 2),
            repo.updateItemNote(guest, 8L, "  "),
        )

        coVerify(exactly = 0) { dao.update(any()) }
        coVerify(exactly = 0) { dao.deleteByIdAndOwner(any(), any()) }
    }

    @Test
    fun inactiveGuestSession_isRejectedAcrossAllMutationsAndMergeWithoutTouchingCartDao() =
        runTest {
            val dao = mockk<CartDao>(relaxed = true)
            val repo = CartRepositoryImpl(dao, passthroughTx, { 2_500L })
            val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val accountA = CartOwner.Account("uid_a")

            val unknown = CartOwner.Guest("unknown_sess")
            val ended = CartOwner.Guest("ended_sess")
            val merged = CartOwner.Guest("merged_sess")

            coEvery { dao.findGuestSession("unknown_sess") } returns null
            coEvery { dao.findGuestSession("ended_sess") } returns
                GuestSessionEntity(
                    "ended_sess",
                    GuestSessionEntity.STATE_ENDED,
                    null,
                    1_000L,
                    2_000L,
                )
            coEvery { dao.findGuestSession("merged_sess") } returns
                GuestSessionEntity(
                    "merged_sess",
                    GuestSessionEntity.STATE_MERGED,
                    null,
                    1_000L,
                    2_000L,
                )
            coEvery { dao.findGuestMergeReceipt("unknown_sess") } returns null
            coEvery { dao.findGuestMergeReceipt("ended_sess") } returns null

            val cases =
                listOf(
                    unknown to GuestSessionInactiveReason.NOT_FOUND,
                    ended to GuestSessionInactiveReason.ENDED,
                    merged to GuestSessionInactiveReason.MERGED,
                )
            for ((owner, expectedReason) in cases) {
                val expectedOp =
                    CartOperationResult.SessionInactive(owner.sessionId, expectedReason)
                assertEquals(expectedOp, repo.addItem(owner, food, 1, ""))
                assertEquals(expectedOp, repo.updateItemQuantity(owner, 1L, 2))
                assertEquals(expectedOp, repo.updateItemNote(owner, 1L, "note"))
                assertEquals(expectedOp, repo.removeItem(owner, 1L))
                assertEquals(expectedOp, repo.clearCart(owner))
                assertEquals(expectedOp, repo.endGuestSession(owner))
            }

            assertEquals(
                CartMergeResult.SessionInactive(
                    "unknown_sess",
                    GuestSessionInactiveReason.NOT_FOUND,
                ),
                repo.mergeGuestCartToAccount("unknown_sess", accountA),
            )
            assertEquals(
                CartMergeResult.SessionInactive("ended_sess", GuestSessionInactiveReason.ENDED),
                repo.mergeGuestCartToAccount("ended_sess", accountA),
            )

            coVerify(exactly = 0) { dao.insert(any()) }
            coVerify(exactly = 0) { dao.update(any()) }
            coVerify(exactly = 0) { dao.deleteByIdAndOwner(any(), any()) }
            coVerify(exactly = 0) { dao.deleteAllByOwner(any()) }
            coVerify(exactly = 0) { dao.insertGuestMergeReceipt(any()) }
        }

    @Test
    fun guestSessionCreation_rejectsReusingEndedOrMergedOrInvalidSessionIds() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        coEvery { dao.findActiveGuestSession() } returns null

        // Case 1: ID already exists in guest_sessions (ENDED)
        coEvery { dao.findGuestSession("old") } returns
            GuestSessionEntity("old", GuestSessionEntity.STATE_ENDED, null, 1_000L, 2_000L)
        val repoReuseEnded = CartRepositoryImpl(dao, passthroughTx, { 3_000L }, { "old" })
        assertTrue(repoReuseEnded.getOrCreateActiveGuestOwner() is CartOperationResult.InvalidInput)
        assertTrue(repoReuseEnded.startNewGuestSession() is CartOperationResult.InvalidInput)

        // Case 2: ID already exists in guest_cart_merges
        coEvery { dao.findGuestSession("receipt_only") } returns null
        coEvery { dao.findGuestMergeReceipt("receipt_only") } returns
            GuestCartMergeEntity("receipt_only", "user:uid_a", 1, 1, 1_500L)
        val repoReuseReceipt =
            CartRepositoryImpl(dao, passthroughTx, { 3_000L }, { "receipt_only" })
        assertTrue(
            repoReuseReceipt.getOrCreateActiveGuestOwner() is CartOperationResult.InvalidInput
        )

        // Case 3: Blank generated ID
        val repoBlank = CartRepositoryImpl(dao, passthroughTx, { 3_000L }, { "   " })
        assertTrue(repoBlank.startNewGuestSession() is CartOperationResult.InvalidInput)

        coVerify(exactly = 0) { dao.insertGuestSession(any()) }
    }

    @Test
    fun mergeGuestCartToAccount_rejectsBlankAndUntrimmedSessionIdsWithoutDaoCalls() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 3_000L })
        val account = CartOwner.Account("uid_a")

        assertTrue(repo.mergeGuestCartToAccount("", account) is CartMergeResult.InvalidInput)
        assertTrue(repo.mergeGuestCartToAccount("   ", account) is CartMergeResult.InvalidInput)
        assertTrue(
            repo.mergeGuestCartToAccount(" sess_1 ", account) is CartMergeResult.InvalidInput
        )
        assertTrue(repo.mergeGuestCartToAccount("sess\n1", account) is CartMergeResult.InvalidInput)

        coVerify(exactly = 0) { dao.findGuestMergeReceipt(any()) }
        coVerify(exactly = 0) { dao.findGuestSession(any()) }
        coVerify(exactly = 0) { dao.getByOwner(any()) }
    }

    @Test
    fun repository_mapsUnexpectedExceptionsToStorageError_andNeverSwallowsCancellation() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 4_000L }, { "sess_new" })
        val guest = CartOwner.Guest("sess_1")
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        val account = CartOwner.Account("uid_a")

        // Non-cancellation exceptions -> StorageError
        val ioError = IllegalStateException("disk full")
        coEvery { dao.findActiveGuestSession() } throws ioError
        coEvery { dao.findGuestSession(any()) } throws ioError
        coEvery { dao.findByOwnerFoodAndNote(any(), any(), any()) } throws ioError
        coEvery { dao.findByIdAndOwner(any(), any()) } throws ioError
        coEvery { dao.deleteByIdAndOwner(any(), any()) } throws ioError
        coEvery { dao.deleteAllByOwner(any()) } throws ioError
        coEvery { dao.findGuestMergeReceipt(any()) } throws ioError

        assertEquals(
            ioError,
            (repo.getOrCreateActiveGuestOwner() as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.startNewGuestSession() as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.endGuestSession(guest) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.addItem(guest, food, 1) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.updateItemQuantity(guest, 1L, 2) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.updateItemNote(guest, 1L, "abc") as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.removeItem(guest, 1L) as CartOperationResult.StorageError).cause,
        )
        assertEquals(ioError, (repo.clearCart(guest) as CartOperationResult.StorageError).cause)
        assertEquals(
            ioError,
            (repo.mergeGuestCartToAccount("sess_1", account) as CartMergeResult.StorageError).cause,
        )

        // CancellationException MUST always be rethrown, NEVER swallowed!
        val cancelEx = CancellationException("cancelled by caller")
        coEvery { dao.findActiveGuestSession() } throws cancelEx
        coEvery { dao.findGuestSession(any()) } throws cancelEx
        coEvery { dao.findByOwnerFoodAndNote(any(), any(), any()) } throws cancelEx
        coEvery { dao.findByIdAndOwner(any(), any()) } throws cancelEx
        coEvery { dao.deleteByIdAndOwner(any(), any()) } throws cancelEx
        coEvery { dao.deleteAllByOwner(any()) } throws cancelEx
        coEvery { dao.findGuestMergeReceipt(any()) } throws cancelEx

        suspend fun assertCancels(block: suspend () -> Any) {
            try {
                block()
                fail("Expected CancellationException to propagate")
            } catch (_: CancellationException) {
                // expected
            }
        }

        assertCancels { repo.getOrCreateActiveGuestOwner() }
        assertCancels { repo.startNewGuestSession() }
        assertCancels { repo.endGuestSession(guest) }
        assertCancels { repo.addItem(guest, food, 1) }
        assertCancels { repo.updateItemQuantity(guest, 1L, 2) }
        assertCancels { repo.updateItemNote(guest, 1L, "Ít cay") }
        assertCancels { repo.removeItem(guest, 1L) }
        assertCancels { repo.clearCart(guest) }
        assertCancels { repo.mergeGuestCartToAccount("sess_1", account) }
        assertCancels { repo.updateItemPriceSnapshot(guest, 1L, 89_000L, food) }
    }

    @Test
    fun updateItemPriceSnapshot_andPriceConflictGuards_enforceConditionalInPlaceUpdate() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 9_000L })
        val guest = CartOwner.Guest("sess_price")
        val updatedFood = TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L)
        val existingRow =
            CartEntity(
                id = 42L,
                ownerKey = guest.storageKey,
                foodId = "food_001",
                foodName = "Old Name",
                imagePath = "file:///android_asset/food/old.jpg",
                unitPriceVnd = 89_000L,
                quantity = 3,
                normalizedNote = "Ít cay",
                createdAt = 1_000L,
                updatedAt = 2_000L,
            )

        coEvery { dao.findGuestSession("sess_price") } returns activeSession("sess_price")
        coEvery { dao.findByIdAndOwner(42L, guest.storageKey) } returns existingRow
        coEvery { dao.update(any()) } returns 1

        // Conditional mismatch rejects without mutating DAO
        val conflict = repo.updateItemPriceSnapshot(guest, 42L, 80_000L, updatedFood)
        assertEquals(CartOperationResult.PriceChangedConflict(42L, 89_000L, 95_000L), conflict)
        coVerify(exactly = 0) { dao.update(any()) }

        // Conditional match updates in place preserving id, owner, qty, note, createdAt
        val ok = repo.updateItemPriceSnapshot(guest, 42L, 89_000L, updatedFood)
        val item = (ok as CartOperationResult.Success).value
        assertEquals(42L, item.id)
        assertEquals(guest, item.owner)
        assertEquals(3, item.quantity)
        assertEquals("Ít cay", item.note)
        assertEquals(1_000L, item.createdAt)
        assertEquals(9_000L, item.updatedAt)
        assertEquals(95_000L, item.unitPriceVnd)
        coVerify(exactly = 1) { dao.update(any()) }
        coVerify(exactly = 0) { dao.deleteByIdAndOwner(any(), any()) }
        coVerify(exactly = 0) { dao.insert(any()) }

        // addItem with rejectIfExistingPriceDiffers=true blocks silent overwrite
        coEvery { dao.findByOwnerFoodAndNote(guest.storageKey, "food_001", "Ít cay") } returns
            existingRow
        val addConflict =
            repo.addItem(
                owner = guest,
                food = updatedFood,
                quantity = 1,
                note = "Ít cay",
                rejectIfExistingPriceDiffers = true,
            )
        assertEquals(CartOperationResult.PriceChangedConflict(42L, 89_000L, 95_000L), addConflict)

        // updateItemNote with rejectIfMergedPriceDiffers=true blocks colliding merge across prices
        val sourceDifferentPrice =
            existingRow.copy(id = 43L, unitPriceVnd = 95_000L, normalizedNote = "Khác")
        coEvery { dao.findByIdAndOwner(43L, guest.storageKey) } returns sourceDifferentPrice
        val noteConflict =
            repo.updateItemNote(
                owner = guest,
                cartItemId = 43L,
                newNote = "Ít cay",
                rejectIfMergedPriceDiffers = true,
            )
        assertEquals(CartOperationResult.PriceChangedConflict(42L, 89_000L, 95_000L), noteConflict)
    }

    @Test
    fun adjustItemQuantity_enforcesRelativeDeltaGuardsAndPreCommitAbort() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx, { 12_000L })
        val guest = CartOwner.Guest("sess_adjust")
        val rowAt98 =
            CartEntity(
                id = 51L,
                ownerKey = guest.storageKey,
                foodId = "food_001",
                foodName = "Pizza Margherita",
                imagePath = "file:///android_asset/food/margherita.jpg",
                unitPriceVnd = 89_000L,
                quantity = 98,
                normalizedNote = "",
                createdAt = 1_000L,
                updatedAt = 2_000L,
            )

        coEvery { dao.findGuestSession("sess_adjust") } returns activeSession("sess_adjust")
        coEvery { dao.findByIdAndOwner(51L, guest.storageKey) } returns rowAt98
        coEvery { dao.update(any()) } returns 1

        // 98 + 1 -> 99 succeeds using authoritative Room quantity
        val incOk =
            repo.adjustItemQuantity(
                owner = guest,
                cartItemId = 51L,
                delta = 1,
                expectedFoodId = "food_001",
                expectedUnitPriceVnd = 89_000L,
            )
        assertEquals(99, (incOk as CartOperationResult.Success).value.quantity)

        // 99 + 1 -> rejected with QuantityLimitExceeded
        coEvery { dao.findByIdAndOwner(51L, guest.storageKey) } returns rowAt98.copy(quantity = 99)
        val limitHit =
            repo.adjustItemQuantity(
                owner = guest,
                cartItemId = 51L,
                delta = 1,
                expectedFoodId = "food_001",
                expectedUnitPriceVnd = 89_000L,
            )
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 99, requestedQuantity = 1),
            limitHit,
        )

        // 1 - 1 -> InvalidQuantity(0), never writes 0
        coEvery { dao.findByIdAndOwner(51L, guest.storageKey) } returns rowAt98.copy(quantity = 1)
        val decZero = repo.adjustItemQuantity(owner = guest, cartItemId = 51L, delta = -1)
        assertEquals(CartOperationResult.InvalidQuantity(0), decZero)

        // Price mismatch -> PriceChangedConflict
        val priceMismatch =
            repo.adjustItemQuantity(
                owner = guest,
                cartItemId = 51L,
                delta = 1,
                expectedFoodId = "food_001",
                expectedUnitPriceVnd = 95_000L,
            )
        assertEquals(CartOperationResult.PriceChangedConflict(51L, 89_000L, 95_000L), priceMismatch)

        // Pre-commit guard false -> WriteAborted without DAO mutation
        val aborted =
            repo.adjustItemQuantity(
                owner = guest,
                cartItemId = 51L,
                delta = 1,
                expectedFoodId = "food_001",
                expectedUnitPriceVnd = 89_000L,
                isWriteStillValid = { false },
            )
        assertEquals(CartOperationResult.WriteAborted, aborted)
        coVerify(exactly = 1) { dao.update(any()) }
    }

    @Test
    fun task1121_p201_removeItem_readsAndDeletesAtomicallyInsideSingleTransaction() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        var txCount = 0
        val countingTx =
            object : CartTransactionRunner {
                override suspend fun <T> run(block: suspend () -> T): T {
                    txCount++
                    return block()
                }
            }
        val repo = CartRepositoryImpl(dao, countingTx, { 15_000L })
        val owner = CartOwner.Account("uid_p201")
        val rowInDb =
            CartEntity(
                id = 77L,
                ownerKey = owner.storageKey,
                foodId = "food_008",
                foodName = "Pizza 4 Phô Mai",
                imagePath = "file:///android_asset/food/food_008_four_cheese_pizza.jpg",
                unitPriceVnd = 95_000L,
                quantity = 1,
                normalizedNote = "Không hành",
                createdAt = 1_000L,
                updatedAt = 9_000L,
            )

        // Atomic read + delete returns exact deleted snapshot inside a single transaction
        coEvery { dao.findByIdAndOwner(77L, owner.storageKey) } returns rowInDb
        coEvery { dao.deleteByIdAndOwner(77L, owner.storageKey) } returns 1

        val deletedResult = repo.removeItem(owner, 77L)
        val deletedItem = (deletedResult as CartOperationResult.Success).value
        assertEquals(1, txCount)
        assertEquals(77L, deletedItem.id)
        assertEquals(owner, deletedItem.owner)
        assertEquals("food_008", deletedItem.foodId)
        assertEquals("Pizza 4 Phô Mai", deletedItem.foodName)
        assertEquals(95_000L, deletedItem.unitPriceVnd)
        assertEquals(1, deletedItem.quantity)
        assertEquals("Không hành", deletedItem.note)
        coVerify(exactly = 1) { dao.findByIdAndOwner(77L, owner.storageKey) }
        coVerify(exactly = 1) { dao.deleteByIdAndOwner(77L, owner.storageKey) }

        // Missing row returns NotFound without executing delete
        coEvery { dao.findByIdAndOwner(78L, owner.storageKey) } returns null
        assertEquals(CartOperationResult.NotFound, repo.removeItem(owner, 78L))
        coVerify(exactly = 0) { dao.deleteByIdAndOwner(78L, owner.storageKey) }
    }
}
