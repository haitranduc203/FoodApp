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
    }
}
