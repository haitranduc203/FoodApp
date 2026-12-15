package com.example.foodapp.data.repository

import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.domain.model.CartFoodInvalidReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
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

    @Test
    fun addItem_rejectsInvalidFoodsAndOutOfRangeQuantitiesWithoutTouchingDao() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx) { 1_000L }
        val validFood = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)

        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INVALID_ID),
            repo.addItem(CartOwner.Guest, validFood.copy(id = "  "), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INVALID_PRICE),
            repo.addItem(CartOwner.Guest, validFood.copy(priceVnd = 0L), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.INACTIVE),
            repo.addItem(CartOwner.Guest, validFood.copy(isActive = false), 1),
        )
        assertEquals(
            CartOperationResult.InvalidFood(CartFoodInvalidReason.OUT_OF_STOCK),
            repo.addItem(CartOwner.Guest, validFood.copy(isAvailable = false), 1),
        )
        assertEquals(
            CartOperationResult.InvalidQuantity(0),
            repo.addItem(CartOwner.Guest, validFood, 0),
        )
        assertEquals(
            CartOperationResult.InvalidQuantity(-3),
            repo.addItem(CartOwner.Guest, validFood, -3),
        )
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 0, requestedQuantity = 100),
            repo.addItem(CartOwner.Guest, validFood, 100),
        )

        coVerify(exactly = 0) { dao.insert(any()) }
        coVerify(exactly = 0) { dao.update(any()) }
        coVerify(exactly = 0) { dao.findByOwnerFoodAndNote(any(), any(), any()) }
    }

    @Test
    fun addItem_updateQuantity_updateNote_rejectsExceeding99WithoutMutatingDao() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx) { 2_000L }
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        val existing98 =
            CartEntity(
                id = 7L,
                ownerKey = CartOwner.Guest.storageKey,
                foodId = "food_001",
                foodName = food.name,
                imagePath = food.imagePath,
                unitPriceVnd = food.priceVnd,
                quantity = 98,
                normalizedNote = "",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            )

        coEvery { dao.findByOwnerFoodAndNote("guest", "food_001", "") } returns existing98
        val exceededAdd = repo.addItem(CartOwner.Guest, food, 2, "   ")
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 98, requestedQuantity = 2),
            exceededAdd,
        )

        assertEquals(
            CartOperationResult.InvalidQuantity(0),
            repo.updateItemQuantity(CartOwner.Guest, 7L, 0),
        )
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 0, requestedQuantity = 100),
            repo.updateItemQuantity(CartOwner.Guest, 7L, 100),
        )
        assertEquals(CartOperationResult.NotFound, repo.updateItemQuantity(CartOwner.Guest, 0L, 1))
        assertEquals(CartOperationResult.NotFound, repo.removeItem(CartOwner.Guest, -1L))

        // Note collision 98 + 2 = 100 -> rejected without update or delete
        val sourceQty2 = existing98.copy(id = 8L, quantity = 2, normalizedNote = "Ít cay")
        coEvery { dao.findByIdAndOwner(8L, "guest") } returns sourceQty2
        coEvery { dao.findByOwnerFoodAndNote("guest", "food_001", "") } returns existing98
        assertEquals(
            CartOperationResult.QuantityLimitExceeded(currentQuantity = 98, requestedQuantity = 2),
            repo.updateItemNote(CartOwner.Guest, 8L, "  "),
        )

        coVerify(exactly = 0) { dao.update(any()) }
        coVerify(exactly = 0) { dao.deleteByIdAndOwner(any(), any()) }
    }

    @Test
    fun mergeGuestCartToAccount_rejectsBlankAndUntrimmedSessionIdsWithoutDaoCalls() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx) { 3_000L }
        val account = CartOwner.Account("uid_a")

        assertTrue(repo.mergeGuestCartToAccount("", account) is CartMergeResult.InvalidInput)
        assertTrue(repo.mergeGuestCartToAccount("   ", account) is CartMergeResult.InvalidInput)
        assertTrue(
            repo.mergeGuestCartToAccount(" sess_1 ", account) is CartMergeResult.InvalidInput
        )
        assertTrue(repo.mergeGuestCartToAccount("sess\n1", account) is CartMergeResult.InvalidInput)

        coVerify(exactly = 0) { dao.findGuestMergeReceipt(any()) }
        coVerify(exactly = 0) { dao.getByOwner(any()) }
    }

    @Test
    fun repository_mapsUnexpectedExceptionsToStorageError_andNeverSwallowsCancellation() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val repo = CartRepositoryImpl(dao, passthroughTx) { 4_000L }
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        val account = CartOwner.Account("uid_a")

        // Non-cancellation exceptions -> StorageError
        val ioError = IllegalStateException("disk full")
        coEvery { dao.findByOwnerFoodAndNote(any(), any(), any()) } throws ioError
        coEvery { dao.findByIdAndOwner(any(), any()) } throws ioError
        coEvery { dao.deleteByIdAndOwner(any(), any()) } throws ioError
        coEvery { dao.deleteAllByOwner(any()) } throws ioError
        coEvery { dao.findGuestMergeReceipt(any()) } throws ioError

        assertEquals(
            ioError,
            (repo.addItem(CartOwner.Guest, food, 1) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.updateItemQuantity(CartOwner.Guest, 1L, 2) as CartOperationResult.StorageError)
                .cause,
        )
        assertEquals(
            ioError,
            (repo.updateItemNote(CartOwner.Guest, 1L, "abc") as CartOperationResult.StorageError)
                .cause,
        )
        assertEquals(
            ioError,
            (repo.removeItem(CartOwner.Guest, 1L) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.clearCart(CartOwner.Guest) as CartOperationResult.StorageError).cause,
        )
        assertEquals(
            ioError,
            (repo.mergeGuestCartToAccount("sess_1", account) as CartMergeResult.StorageError).cause,
        )

        // CancellationException MUST always be rethrown, NEVER swallowed!
        val cancelEx = CancellationException("cancelled by caller")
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

        assertCancels { repo.addItem(CartOwner.Guest, food, 1) }
        assertCancels { repo.updateItemQuantity(CartOwner.Guest, 1L, 2) }
        assertCancels { repo.updateItemNote(CartOwner.Guest, 1L, "Ít cay") }
        assertCancels { repo.removeItem(CartOwner.Guest, 1L) }
        assertCancels { repo.clearCart(CartOwner.Guest) }
        assertCancels { repo.mergeGuestCartToAccount("sess_1", account) }
    }
}
