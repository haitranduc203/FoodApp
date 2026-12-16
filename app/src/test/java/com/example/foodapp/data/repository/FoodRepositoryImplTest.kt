package com.example.foodapp.data.repository

import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FoodRepositoryImplTest {

    @Test
    fun foodsState_multipleCollectorsShareSingleListenerAndRemoveExactInstanceAfterTimeout() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val foodsRef = mockk<DatabaseReference>()
            val registeredListeners = mutableListOf<ValueEventListener>()
            val removedSlot = slot<ValueEventListener>()

            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { foodsRef.addValueEventListener(capture(registeredListeners)) } answers
                {
                    registeredListeners.last()
                }
            every { foodsRef.removeEventListener(capture(removedSlot)) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val collector1 = mutableListOf<DataStreamState<List<Food>>>()
            val collector2 = mutableListOf<DataStreamState<List<Food>>>()
            val job1 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.foodsState.collect { collector1.add(it) }
                }
            val job2 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.foodsState.collect { collector2.add(it) }
                }
            runCurrent()

            assertEquals(1, registeredListeners.size)
            assertFalse(removedSlot.isCaptured)
            verify(exactly = 0) { foodsRef.addListenerForSingleValueEvent(any()) }

            val firstSnapshot =
                mockCollectionSnapshot(
                    listOf("food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 89_000L))
                )
            registeredListeners.single().onDataChange(firstSnapshot)
            runCurrent()

            val firstSuccess = repository.foodsState.value as DataStreamState.Success
            assertEquals(1, firstSuccess.data.size)
            assertEquals(89_000L, firstSuccess.data.single().priceVnd)
            assertEquals(firstSuccess, collector1.last())
            assertEquals(firstSuccess, collector2.last())

            val updatedSnapshot =
                mockCollectionSnapshot(
                    listOf("food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 95_000L))
                )
            registeredListeners.single().onDataChange(updatedSnapshot)
            runCurrent()
            assertEquals(
                95_000L,
                (collector1.last() as DataStreamState.Success).data.single().priceVnd,
            )
            assertEquals(
                95_000L,
                (collector2.last() as DataStreamState.Success).data.single().priceVnd,
            )

            job1.cancel()
            advanceTimeBy(10_000L)
            runCurrent()
            assertFalse(removedSlot.isCaptured)

            job2.cancel()
            advanceTimeBy(4_999L)
            runCurrent()
            assertFalse(removedSlot.isCaptured)

            advanceTimeBy(2L)
            runCurrent()
            assertTrue(removedSlot.isCaptured)
            assertSame(registeredListeners.single(), removedSlot.captured)
            verify(exactly = 1) { foodsRef.addValueEventListener(any()) }
            verify(exactly = 1) { foodsRef.removeEventListener(any<ValueEventListener>()) }
        }

    @Test
    fun foodsState_onCancelledError_removesExactListenerAndRetryResubscribesFreshListener() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val foodsRef = mockk<DatabaseReference>()
            val registeredListeners = mutableListOf<ValueEventListener>()
            val removedListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { foodsRef.addValueEventListener(capture(registeredListeners)) } answers
                {
                    registeredListeners.last()
                }
            every { foodsRef.removeEventListener(capture(removedListeners)) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()
            assertEquals(1, registeredListeners.size)

            registeredListeners[0].onCancelled(
                DatabaseError.fromCode(DatabaseError.PERMISSION_DENIED)
            )
            runCurrent()

            val errorState = repository.foodsState.value
            assertTrue(errorState is DataStreamState.Error)
            assertTrue((errorState as DataStreamState.Error).cause is DatabaseException)
            assertEquals(1, removedListeners.size)
            assertSame(registeredListeners[0], removedListeners[0])

            repository.retryFoods()
            runCurrent()
            assertEquals(2, registeredListeners.size)
            assertEquals(DataStreamState.Loading, repository.foodsState.value)

            registeredListeners[1].onDataChange(
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap(id = "food_001")))
            )
            runCurrent()

            val recovered = repository.foodsState.value as DataStreamState.Success
            assertEquals(listOf("food_001"), recovered.data.map { it.id })

            job.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            assertEquals(2, removedListeners.size)
            assertSame(registeredListeners[1], removedListeners[1])
        }

    @Test
    fun foodsState_distinguishesEmptyNodeFromAllInvalidSchemaAndSkipsSingleCorruptChild() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val foodsRef = mockk<DatabaseReference>()
            val listenerSlot = slot<ValueEventListener>()

            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { foodsRef.addValueEventListener(capture(listenerSlot)) } answers
                {
                    listenerSlot.captured
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )
            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            // 1. Genuinely missing node -> Success(emptyList())
            val emptySnapshot =
                mockk<DataSnapshot>().also {
                    every { it.exists() } returns false
                    every { it.value } returns null
                    every { it.children } returns emptyList()
                }
            listenerSlot.captured.onDataChange(emptySnapshot)
            runCurrent()
            assertEquals(DataStreamState.Success(emptyList<Food>()), repository.foodsState.value)

            // 2. Non-empty node where ALL children fail schema -> SchemaMappingException Error
            val allInvalidSnapshot =
                mockCollectionSnapshot(
                    listOf("0" to mapOf("Id" to 0L, "Title" to "Old USD Pizza", "Price" to 9.99))
                )
            listenerSlot.captured.onDataChange(allInvalidSnapshot)
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Error)
            assertTrue(
                (repository.foodsState.value as DataStreamState.Error).cause
                    is SchemaMappingException
            )

            // 3. One corrupt child alongside a valid child -> skips corrupt child, emits valid list
            val mixedSnapshot =
                mockCollectionSnapshot(
                    listOf(
                        "0" to "corrupt_scalar_child",
                        "food_001" to sampleRawFoodMap(id = "food_001"),
                    )
                )
            listenerSlot.captured.onDataChange(mixedSnapshot)
            runCurrent()
            val mixedSuccess = repository.foodsState.value as DataStreamState.Success
            assertEquals(listOf("food_001"), mixedSuccess.data.map { it.id })

            job.cancel()
        }

    @Test
    fun p201_fractionalPricesAndFees_areRejectedWithoutTruncationAndRecoverOnSameListener() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val foodsRef = mockk<DatabaseReference>()
            val settingsRef = mockk<DatabaseReference>()
            val foodListeners = mutableListOf<ValueEventListener>()
            val settingsListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { firebaseDatabase.getReference("StoreSettings") } returns settingsRef
            every { foodsRef.addValueEventListener(capture(foodListeners)) } answers
                {
                    foodListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { settingsRef.addValueEventListener(capture(settingsListeners)) } answers
                {
                    settingsListeners.last()
                }
            every { settingsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            val settingsJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()

            // Mixed collection: food_001 has 81234.75 -> skipped; food_002 stays valid
            foodListeners
                .single()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf(
                            "food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 81234.75),
                            "food_002" to sampleRawFoodMap(id = "food_002", priceVnd = 99_000L),
                        )
                    )
                )
            runCurrent()
            val partial = repository.foodsState.value as DataStreamState.Success
            assertEquals(listOf("food_002"), partial.data.map { it.id })

            // All records invalid (only food_001 with 81234.75) -> Error
            foodListeners
                .single()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf("food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 81234.75))
                    )
                )
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Error)
            assertTrue(
                (repository.foodsState.value as DataStreamState.Error).cause
                    is SchemaMappingException
            )

            // Fix back to valid 89000L -> recovers on the SAME live listener (no duplicate
            // listener)
            foodListeners
                .single()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf("food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 89_000L))
                    )
                )
            runCurrent()
            val fixedFood = (repository.foodsState.value as DataStreamState.Success).data.single()
            assertEquals("food_001", fixedFood.id)
            assertEquals(89_000L, fixedFood.priceVnd)
            assertEquals(1, foodListeners.size)

            // StoreSettings with fractional shippingFeeVnd 15000.75 -> SchemaMappingException Error
            settingsListeners
                .single()
                .onDataChange(
                    mockRawSnapshot(
                        exists = true,
                        value = sampleRawSettingsMap(isAcceptingOrders = false),
                    )
                )
            runCurrent()
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            settingsListeners
                .single()
                .onDataChange(
                    mockRawSnapshot(
                        exists = true,
                        value = sampleRawSettingsMap(shippingFeeVnd = 15000.75),
                    )
                )
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertTrue(
                (repository.storeSettingsState.value as DataStreamState.Error).cause
                    is SchemaMappingException
            )
            // Last known paused status is retained for UI stale-paused warning
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)
            assertEquals(1, settingsListeners.size)

            foodJob.cancel()
            settingsJob.cancel()
        }

    @Test
    fun p301_scalarMalformedCategoryAndFoodsNodesEmitSchemaErrorAndRecoverOnSameListener() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()
            val catListeners = mutableListOf<ValueEventListener>()
            val foodListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { categoryRef.addValueEventListener(capture(catListeners)) } answers
                {
                    catListeners.last()
                }
            every { categoryRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { foodsRef.addValueEventListener(capture(foodListeners)) } answers
                {
                    foodListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            // Missing nodes -> Success(emptyList())
            catListeners.single().onDataChange(mockRawSnapshot(exists = false, value = null))
            foodListeners.single().onDataChange(mockRawSnapshot(exists = false, value = null))
            runCurrent()
            assertEquals(
                DataStreamState.Success(emptyList<Category>()),
                repository.categoriesState.value,
            )
            assertEquals(DataStreamState.Success(emptyList<Food>()), repository.foodsState.value)

            // Malformed scalar nodes (String, Number, Boolean) -> SchemaMappingException Error
            for (scalar in listOf<Any>("invalid schema", 12345L, 42.5, true, false)) {
                catListeners.single().onDataChange(mockRawSnapshot(exists = true, value = scalar))
                foodListeners.single().onDataChange(mockRawSnapshot(exists = true, value = scalar))
                runCurrent()
                assertTrue(
                    "Category scalar $scalar must emit Error",
                    repository.categoriesState.value is DataStreamState.Error,
                )
                assertTrue(
                    (repository.categoriesState.value as DataStreamState.Error).cause
                        is SchemaMappingException
                )
                assertTrue(
                    "Foods scalar $scalar must emit Error",
                    repository.foodsState.value is DataStreamState.Error,
                )
                assertTrue(
                    (repository.foodsState.value as DataStreamState.Error).cause
                        is SchemaMappingException
                )
            }

            // Fixed on the SAME live listener -> recovers cleanly to Success with 0 extra listeners
            catListeners
                .single()
                .onDataChange(mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap())))
            foodListeners
                .single()
                .onDataChange(mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap())))
            runCurrent()
            assertEquals(
                listOf("cat_001"),
                (repository.categoriesState.value as DataStreamState.Success).data.map { it.id },
            )
            assertEquals(
                listOf("food_001"),
                (repository.foodsState.value as DataStreamState.Success).data.map { it.id },
            )
            assertEquals(1, catListeners.size)
            assertEquals(1, foodListeners.size)

            catJob.cancel()
            foodJob.cancel()
        }

    @Test
    fun p302_storeSettingsRetryHandlesBothConnectionAndSchemaErrorsWithoutDuplicatingListeners() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val settingsRef = mockk<DatabaseReference>()
            val registered = mutableListOf<ValueEventListener>()
            val removed = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("StoreSettings") } returns settingsRef
            every { settingsRef.addValueEventListener(capture(registered)) } answers
                {
                    registered.last()
                }
            every { settingsRef.removeEventListener(capture(removed)) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(1, registered.size)
            assertEquals(0, removed.size)

            // 1. Valid paused -> schema error ("oops") while listener stays active
            registered[0].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(isAcceptingOrders = false),
                )
            )
            runCurrent()
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            registered[0].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(shippingFeeVnd = "oops"),
                )
            )
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertEquals(0, removed.size)

            // Explicit retry replaces old listener cleanly (active never > 1)
            repository.retryStoreSettings()
            runCurrent()
            assertEquals(2, registered.size)
            assertEquals(1, removed.size)
            assertSame(registered[0], removed[0])

            // 2. Connection/permission error cancels listener -> retry attaches fresh listener
            registered[1].onCancelled(DatabaseError.fromCode(DatabaseError.DISCONNECTED))
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertEquals(2, removed.size)
            assertSame(registered[1], removed[1])

            repository.retryStoreSettings()
            runCurrent()
            assertEquals(3, registered.size)
            assertEquals(2, removed.size)

            registered[2].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(isAcceptingOrders = true),
                )
            )
            runCurrent()
            val recovered =
                repository.storeSettingsState.value as DataStreamState.Success<StoreSettings?>
            assertEquals(true, recovered.data?.isAcceptingOrders)

            job.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            assertEquals(3, removed.size)
            assertSame(registered[2], removed[2])
        }

    @Test
    fun p301_storeSettingsRepository_stopsListenerAfter5sPreservesLastKnownPausedAndReattachesSingleListener() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val settingsRef = mockk<DatabaseReference>()
            val registered = mutableListOf<ValueEventListener>()
            val removed = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("StoreSettings") } returns settingsRef
            every { settingsRef.addValueEventListener(capture(registered)) } answers
                {
                    registered.last()
                }
            every { settingsRef.removeEventListener(capture(removed)) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = null,
                )

            val job1 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(1, registered.size)

            // Receive paused -> error ("oops")
            registered[0].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(isAcceptingOrders = false),
                )
            )
            runCurrent()
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            registered[0].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(shippingFeeVnd = "oops"),
                )
            )
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            // Stop all collectors and exceed 5s timeout -> listener removed, lastKnownStoreSettings
            // preserved
            job1.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            assertEquals(1, removed.size)
            assertSame(registered[0], removed[0])
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            // Resubscribe -> reattaches exactly 1 fresh listener and keeps lastKnownStoreSettings =
            // false under error
            val job2 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(2, registered.size)
            registered[1].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(shippingFeeVnd = "oops"),
                )
            )
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertEquals(false, repository.lastKnownStoreSettings?.isAcceptingOrders)

            // Reopen -> updates lastKnownStoreSettings to true; missing node -> clears to null
            registered[1].onDataChange(
                mockRawSnapshot(
                    exists = true,
                    value = sampleRawSettingsMap(isAcceptingOrders = true),
                )
            )
            runCurrent()
            assertEquals(true, repository.lastKnownStoreSettings?.isAcceptingOrders)

            registered[1].onDataChange(mockRawSnapshot(exists = false, value = null))
            runCurrent()
            assertNull(repository.lastKnownStoreSettings)

            job2.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            assertEquals(2, removed.size)
            assertSame(registered[1], removed[1])
        }

    @Test
    fun categoriesAndStoreSettings_streamUpdatesHandleEmptyInvalidAndRemoveListener() = runTest {
        val firebaseDatabase = mockk<FirebaseDatabase>()
        val categoryRef = mockk<DatabaseReference>()
        val settingsRef = mockk<DatabaseReference>()
        val catRegistered = slot<ValueEventListener>()
        val catRemoved = slot<ValueEventListener>()
        val settingsRegistered = slot<ValueEventListener>()
        val settingsRemoved = slot<ValueEventListener>()

        every { firebaseDatabase.getReference("Category") } returns categoryRef
        every { firebaseDatabase.getReference("StoreSettings") } returns settingsRef
        every { categoryRef.addValueEventListener(capture(catRegistered)) } answers
            {
                catRegistered.captured
            }
        every { categoryRef.removeEventListener(capture(catRemoved)) } just runs
        every { settingsRef.addValueEventListener(capture(settingsRegistered)) } answers
            {
                settingsRegistered.captured
            }
        every { settingsRef.removeEventListener(capture(settingsRemoved)) } just runs

        val repository =
            FoodRepositoryImpl(
                firebaseDatabase = firebaseDatabase,
                applicationScope = backgroundScope,
                stopTimeoutMillis = 5_000L,
                initialConnectTimeoutMillis = null,
            )

        val catJob =
            launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.categoriesState.collect {}
            }
        val settingsJob =
            launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.storeSettingsState.collect {}
            }
        runCurrent()

        catRegistered.captured.onDataChange(
            mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
        )
        runCurrent()
        assertEquals(
            DataStreamState.Success(
                listOf(Category("cat_001", "Pizza", "file:///android_asset/category/cat1.png"))
            ),
            repository.categoriesState.value,
        )

        // Missing StoreSettings -> Success(null)
        settingsRegistered.captured.onDataChange(mockRawSnapshot(exists = false, value = null))
        runCurrent()
        assertNull((repository.storeSettingsState.value as DataStreamState.Success).data)
        assertNull(repository.lastKnownStoreSettings)

        // Valid StoreSettings -> Success(settings)
        settingsRegistered.captured.onDataChange(
            mockRawSnapshot(exists = true, value = sampleRawSettingsMap(isAcceptingOrders = false))
        )
        runCurrent()
        val settingsSuccess =
            repository.storeSettingsState.value as DataStreamState.Success<StoreSettings?>
        assertEquals("Love Food Kitchen", settingsSuccess.data?.storeName)
        assertEquals(false, settingsSuccess.data?.isAcceptingOrders)

        // Invalid StoreSettings -> SchemaMappingException Error
        settingsRegistered.captured.onDataChange(
            mockRawSnapshot(exists = true, value = mapOf("storeName" to ""))
        )
        runCurrent()
        assertTrue(repository.storeSettingsState.value is DataStreamState.Error)

        catJob.cancel()
        settingsJob.cancel()
        advanceTimeBy(5_001L)
        runCurrent()
        assertSame(catRegistered.captured, catRemoved.captured)
        assertSame(settingsRegistered.captured, settingsRemoved.captured)
    }

    @Test
    fun foodsState_initialConnectionTimeout_emitsErrorRemovesListenerAndRecoversOnRetry() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val foodsRef = mockk<DatabaseReference>()
            val registeredListeners = mutableListOf<ValueEventListener>()
            val removedListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { foodsRef.addValueEventListener(capture(registeredListeners)) } answers
                {
                    registeredListeners.last()
                }
            every { foodsRef.removeEventListener(capture(removedListeners)) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                )

            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()
            assertEquals(DataStreamState.Loading, repository.foodsState.value)

            advanceTimeBy(10_001L)
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Error)
            assertEquals(1, removedListeners.size)
            assertSame(registeredListeners[0], removedListeners[0])

            repository.retryFoods()
            runCurrent()
            assertEquals(2, registeredListeners.size)
            registeredListeners[1].onDataChange(
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap(id = "food_001")))
            )
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Success)

            advanceTimeBy(60_000L)
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Success)
            assertEquals(1, removedListeners.size)

            job.cancel()
        }

    private fun sampleRawCategoryMap(
        id: String = "cat_001",
        name: String = "Pizza",
    ): Map<String, Any?> =
        mapOf("id" to id, "name" to name, "imagePath" to "file:///android_asset/category/cat1.png")

    private fun sampleRawFoodMap(
        id: String = "food_001",
        priceVnd: Any? = 89_000L,
        isAvailable: Any? = true,
        isActive: Any? = true,
    ): Map<String, Any?> =
        mapOf(
            "id" to id,
            "categoryId" to "cat_001",
            "name" to "Pizza phô mai Margherita",
            "description" to "Pizza phô mai mozzarella thơm ngon.",
            "priceVnd" to priceVnd,
            "imagePath" to "file:///android_asset/food/margherita.jpg",
            "rating" to 4.5,
            "preparationTimeMinutes" to 15L,
            "calories" to 550L,
            "isActive" to isActive,
            "isAvailable" to isAvailable,
            "isFeatured" to true,
            "createdAt" to 1_794_704_400_000L,
            "updatedAt" to 1_797_159_600_000L,
        )

    private fun sampleRawSettingsMap(
        isAcceptingOrders: Any? = true,
        shippingFeeVnd: Any? = 15_000L,
    ): Map<String, Any?> =
        mapOf(
            "storeName" to "Love Food Kitchen",
            "address" to "125 Nguyễn Thị Minh Khai",
            "phone" to "0901234567",
            "isAcceptingOrders" to isAcceptingOrders,
            "openingTime" to "08:00",
            "closingTime" to "22:00",
            "timezone" to "Asia/Ho_Chi_Minh",
            "shippingFeeVnd" to shippingFeeVnd,
            "freeShippingThresholdVnd" to 150_000L,
            "minimumOrderVnd" to 30_000L,
            "estimatedPreparationMinutes" to 20L,
            "updatedAt" to 1_797_210_000_000L,
        )

    @Test
    fun p201_connectionDropForegroundResumeAndUnchangedReconnect_verifiesFreshServerRoundTripWithoutStaleOverwrite() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()
            val settingsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val categoryRemoved = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()
            val foodsRemoved = mutableListOf<ValueEventListener>()
            val settingsListeners = mutableListOf<ValueEventListener>()
            val reconnectReasons = mutableListOf<String>()
            var fakeNow = 10_000L

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { firebaseDatabase.getReference("StoreSettings") } returns settingsRef
            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(capture(categoryRemoved)) } just runs
            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(capture(foodsRemoved)) } just runs
            every { settingsRef.addValueEventListener(capture(settingsListeners)) } answers
                {
                    settingsListeners.last()
                }
            every { settingsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val controller =
                object : FirebaseConnectionController {
                    override fun reconnect(firebaseDatabase: FirebaseDatabase, reason: String) {
                        reconnectReasons.add(reason)
                    }
                }

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    connectionController = controller,
                    observeConnectionStatus = true,
                    halfOpenReconnectThresholdMillis = 3_000L,
                    cartVerifyTimeoutMillis = 4_000L,
                    reconnectCooldownMillis = 1_500L,
                    clockMillis = { fakeNow },
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            val settingsJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()

            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)
            assertEquals(1, connectedListeners.size)
            assertEquals(1, categoryListeners.size)
            assertEquals(1, foodsListeners.size)

            // .info/connected = true alone is NOT sufficient for Verified
            connectedListeners[0].onDataChange(mockConnectedSnapshot(true))
            runCurrent()
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)

            val catSnap = mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
            val foodSnap = mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap()))
            categoryListeners[0].onDataChange(catSnap)
            foodsListeners[0].onDataChange(foodSnap)
            runCurrent()
            assertEquals(MenuSyncState.Verified(1L), repository.menuSyncState.value)

            // StoreSettings schema error ("oops") must NOT taint menuSyncState
            settingsListeners[0].onDataChange(
                mockRawSnapshot(
                    true,
                    sampleRawSettingsMap(isAcceptingOrders = false, shippingFeeVnd = "oops"),
                )
            )
            runCurrent()
            assertTrue(repository.storeSettingsState.value is DataStreamState.Error)
            assertEquals(MenuSyncState.Verified(1L), repository.menuSyncState.value)

            // Background disconnect -> Unverified(DISCONNECTED), 0 background reconnects, old menu
            // kept readable
            repository.onAppBackgrounded()
            connectedListeners[0].onDataChange(mockConnectedSnapshot(false))
            runCurrent()
            assertEquals(
                MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED),
                repository.menuSyncState.value,
            )
            assertEquals(0, reconnectReasons.size)
            assertTrue(repository.foodsState.value is DataStreamState.Success)

            // Return to foreground -> Syncing immediately, 1 coalesced reconnect, fresh listeners
            // attached
            fakeNow += 8_000L
            repository.onAppForegrounded()
            runCurrent()
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)
            assertEquals(listOf("foreground_resume"), reconnectReasons)
            assertEquals(2, categoryListeners.size)
            assertEquals(1, categoryRemoved.size)
            assertEquals(2, foodsListeners.size)
            assertEquals(1, foodsRemoved.size)
            assertSame(foodsListeners[0], foodsRemoved[0])

            // Stale callback from old gen-1 listener must be ignored and NOT overwrite newer gen-2
            foodsListeners[0].onDataChange(
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap(priceVnd = 11_000L)))
            )
            runCurrent()
            assertEquals(
                89_000L,
                (repository.foodsState.value as DataStreamState.Success).data.single().priceVnd,
            )
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)

            // Connection comes back true -> still Syncing until fresh server snapshots arrive
            connectedListeners[0].onDataChange(mockConnectedSnapshot(true))
            runCurrent()
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)

            // Even when server sends the EXACT SAME unchanged menu data -> transitions to
            // Verified(2L)
            categoryListeners[1].onDataChange(catSnap)
            foodsListeners[1].onDataChange(foodSnap)
            runCurrent()
            assertEquals(MenuSyncState.Verified(2L), repository.menuSyncState.value)

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
            settingsJob.cancel()
        }

    @Test
    fun p201_halfOpenSilentDeadSocket_triggersSingleBoundedReconnectAndStopsWithoutInfiniteRetry() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()
            val reconnectReasons = mutableListOf<String>()
            var fakeNow = 20_000L

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    connectionController =
                        object : FirebaseConnectionController {
                            override fun reconnect(
                                firebaseDatabase: FirebaseDatabase,
                                reason: String,
                            ) {
                                reconnectReasons.add(reason)
                            }
                        },
                    observeConnectionStatus = true,
                    halfOpenReconnectThresholdMillis = 3_000L,
                    cartVerifyTimeoutMillis = 4_000L,
                    reconnectCooldownMillis = 1_500L,
                    clockMillis = { fakeNow },
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            connectedListeners[0].onDataChange(mockConnectedSnapshot(true))
            categoryListeners[0].onDataChange(
                mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
            )
            foodsListeners[0].onDataChange(
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap()))
            )
            runCurrent()
            assertEquals(MenuSyncState.Verified(1L), repository.menuSyncState.value)

            // Silent half-open socket: .info/connected STILL says true, app returns from background
            repository.onAppBackgrounded()
            fakeNow += 8_000L
            repository.onAppForegrounded()
            runCurrent()
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)
            assertEquals(0, reconnectReasons.size)

            // After 3_000ms without server response -> triggers single bounded half-open reconnect
            advanceTimeBy(3_001L)
            runCurrent()
            assertEquals(listOf("half_open_foreground_resume"), reconnectReasons)
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)

            // Still no server response by 10_000ms total -> Unverified(SYNC_TIMEOUT) and STOPS
            advanceTimeBy(7_001L)
            runCurrent()
            assertEquals(
                MenuSyncState.Unverified(UnverifiedReason.SYNC_TIMEOUT),
                repository.menuSyncState.value,
            )

            // Advancing another 60s must trigger ZERO additional reconnects (no infinite loop)
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(1, reconnectReasons.size)

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
        }

    @Test
    fun p201_verifyOrderableFoodForCart_requiresFreshServerResponseAndRejectsStaleCacheTimeoutOrOutOfStock() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    observeConnectionStatus = true,
                    halfOpenReconnectThresholdMillis = 3_000L,
                    cartVerifyTimeoutMillis = 4_000L,
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            val catSnap = mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
            connectedListeners[0].onDataChange(mockConnectedSnapshot(true))
            categoryListeners[0].onDataChange(catSnap)
            foodsListeners[0].onDataChange(
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap(isAvailable = true)))
            )
            runCurrent()
            assertEquals(MenuSyncState.Verified(1L), repository.menuSyncState.value)

            // 1. Half-open socket during cart verify: .info/connected is STILL true and foodsState
            //    STILL holds Success(isAvailable=true), yet server does not answer fresh listener
            // ->
            //    MUST timeout as Unverified(SYNC_TIMEOUT), NEVER trust cached Success!
            val timedOutDeferred = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            assertEquals(2, foodsListeners.size)
            assertEquals(MenuSyncState.Syncing, repository.menuSyncState.value)

            advanceTimeBy(4_001L)
            runCurrent()
            assertEquals(
                FoodVerificationResult.Unverified(UnverifiedReason.SYNC_TIMEOUT),
                timedOutDeferred.await(),
            )
            assertEquals(
                MenuSyncState.Unverified(UnverifiedReason.SYNC_TIMEOUT),
                repository.menuSyncState.value,
            )

            // 2. Live server responds with isAvailable = false -> returns OutOfStock & updates
            // stream
            val outOfStockDeferred = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners
                .last()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf("food_001" to sampleRawFoodMap(isAvailable = false))
                    )
                )
            runCurrent()
            val outResult = outOfStockDeferred.await()
            assertTrue(outResult is FoodVerificationResult.OutOfStock)
            assertFalse((outResult as FoodVerificationResult.OutOfStock).food.isAvailable)

            // 3. Live server responds with fractional price 81234.75 -> skipped -> Unavailable
            val badPriceDeferred = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners
                .last()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf(
                            "food_001" to sampleRawFoodMap(priceVnd = 81234.75),
                            "food_002" to sampleRawFoodMap(id = "food_002", priceVnd = 99_000L),
                        )
                    )
                )
            runCurrent()
            assertEquals(FoodVerificationResult.Unavailable, badPriceDeferred.await())

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
        }

    @Test
    fun p301_dualCategoryAndFoodsError_singleRetryWhileStillInvalid_keepsSameGenerationRecoversInAllOrdersAndSurvivesPast10s() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()
            val storeSettingsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val removedCategoryListeners = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()
            val removedFoodsListeners = mutableListOf<ValueEventListener>()
            val settingsListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { firebaseDatabase.getReference("StoreSettings") } returns storeSettingsRef

            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs

            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(capture(removedCategoryListeners)) } just runs

            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(capture(removedFoodsListeners)) } just runs

            every { storeSettingsRef.addValueEventListener(capture(settingsListeners)) } answers
                {
                    settingsListeners.last()
                }
            every { storeSettingsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    connectionController =
                        object : FirebaseConnectionController {
                            override fun reconnect(
                                firebaseDatabase: FirebaseDatabase,
                                reason: String,
                            ) {}
                        },
                    observeConnectionStatus = true,
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            val settingsJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.storeSettingsState.collect {}
                }
            runCurrent()

            val validCatSnap =
                mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap(id = "cat_001")))
            val validFoodSnap =
                mockCollectionSnapshot(listOf("food_001" to sampleRawFoodMap(id = "food_001")))
            val invalidCatSnap = mockRawSnapshot(exists = true, value = false)
            val invalidFoodSnap = mockRawSnapshot(exists = true, value = "invalid schema")

            connectedListeners.last().onDataChange(mockConnectedSnapshot(true))
            categoryListeners.last().onDataChange(validCatSnap)
            foodsListeners.last().onDataChange(validFoodSnap)
            settingsListeners
                .last()
                .onDataChange(mockRawSnapshot(exists = true, value = sampleRawSettingsMap()))
            runCurrent()

            assertEquals(MenuSyncState.Verified(1L), repository.menuSyncState.value)
            assertEquals(1, categoryListeners.size - removedCategoryListeners.size)
            assertEquals(1, foodsListeners.size - removedFoodsListeners.size)

            // 1. Atomic corruption: Category=false & Foods="invalid schema"
            val staleGen1CategoryListener = categoryListeners.last()
            val staleGen1FoodsListener = foodsListeners.last()
            staleGen1CategoryListener.onDataChange(invalidCatSnap)
            staleGen1FoodsListener.onDataChange(invalidFoodSnap)
            runCurrent()

            assertTrue(repository.categoriesState.value is DataStreamState.Error)
            assertTrue(repository.foodsState.value is DataStreamState.Error)
            assertEquals(
                MenuSyncState.Unverified(UnverifiedReason.VERIFICATION_FAILED),
                repository.menuSyncState.value,
            )

            // 2. Single retry WHILE server data is still invalid (Category-first recovery order)
            repository.retryMenuSync()
            runCurrent()
            assertEquals(2, categoryListeners.size)
            assertEquals(1, removedCategoryListeners.size)
            assertEquals(2, foodsListeners.size)
            assertEquals(1, removedFoodsListeners.size)

            // Server initially replies with still-invalid data on BOTH gen=2 listeners
            categoryListeners.last().onDataChange(invalidCatSnap)
            foodsListeners.last().onDataChange(invalidFoodSnap)
            runCurrent()
            assertTrue(repository.categoriesState.value is DataStreamState.Error)
            assertTrue(repository.foodsState.value is DataStreamState.Error)

            // Stale gen=1 callbacks arriving late must be ignored
            staleGen1CategoryListener.onDataChange(validCatSnap)
            staleGen1FoodsListener.onDataChange(validFoodSnap)
            runCurrent()
            assertTrue(repository.categoriesState.value is DataStreamState.Error)
            assertTrue(repository.foodsState.value is DataStreamState.Error)

            // Category restored FIRST -> categoriesState recovers, menu stays Unverified until
            // Foods
            // recovers too (NO second retry call!)
            advanceTimeBy(1_500L)
            categoryListeners.last().onDataChange(validCatSnap)
            runCurrent()
            assertTrue(repository.categoriesState.value is DataStreamState.Success)
            assertTrue(repository.foodsState.value is DataStreamState.Error)
            assertTrue(repository.menuSyncState.value is MenuSyncState.Unverified)

            // Foods restored SECOND on the SAME gen=2 listener -> BOTH recover & Verified(2L)!
            advanceTimeBy(1_500L)
            foodsListeners.last().onDataChange(validFoodSnap)
            runCurrent()
            assertTrue(repository.categoriesState.value is DataStreamState.Success)
            assertTrue(repository.foodsState.value is DataStreamState.Success)
            assertEquals(MenuSyncState.Verified(2L), repository.menuSyncState.value)

            // Watch well past the 10,000ms mark -> ZERO late timeout errors on /Foods or /Category!
            advanceTimeBy(15_000L)
            runCurrent()
            assertTrue(repository.categoriesState.value is DataStreamState.Success)
            assertTrue(repository.foodsState.value is DataStreamState.Success)
            assertEquals(MenuSyncState.Verified(2L), repository.menuSyncState.value)
            assertEquals(1, categoryListeners.size - removedCategoryListeners.size)
            assertEquals(1, foodsListeners.size - removedFoodsListeners.size)

            // 3. Corrupt both again -> call retryCategories() ONCE while still invalid -> recover
            //    Foods FIRST then Category on gen=3!
            categoryListeners.last().onDataChange(invalidCatSnap)
            foodsListeners.last().onDataChange(invalidFoodSnap)
            runCurrent()

            repository.retryCategories()
            runCurrent()
            categoryListeners.last().onDataChange(invalidCatSnap)
            foodsListeners.last().onDataChange(invalidFoodSnap)
            runCurrent()

            foodsListeners.last().onDataChange(validFoodSnap)
            runCurrent()
            assertTrue(repository.foodsState.value is DataStreamState.Success)
            assertTrue(repository.categoriesState.value is DataStreamState.Error)
            assertTrue(repository.menuSyncState.value is MenuSyncState.Unverified)

            categoryListeners.last().onDataChange(validCatSnap)
            runCurrent()
            assertEquals(MenuSyncState.Verified(3L), repository.menuSyncState.value)
            advanceTimeBy(15_000L)
            runCurrent()
            assertEquals(MenuSyncState.Verified(3L), repository.menuSyncState.value)

            // 4. Corrupt both again -> call retryFoods() ONCE while still invalid -> simultaneous
            //    restore on gen=4 (StoreSettings listener count stays 1 the entire time!)
            categoryListeners.last().onDataChange(invalidCatSnap)
            foodsListeners.last().onDataChange(invalidFoodSnap)
            runCurrent()

            repository.retryFoods()
            runCurrent()
            categoryListeners.last().onDataChange(invalidCatSnap)
            foodsListeners.last().onDataChange(invalidFoodSnap)
            runCurrent()

            categoryListeners.last().onDataChange(validCatSnap)
            foodsListeners.last().onDataChange(validFoodSnap)
            runCurrent()
            assertEquals(MenuSyncState.Verified(4L), repository.menuSyncState.value)
            assertEquals(1, settingsListeners.size)

            advanceTimeBy(15_000L)
            runCurrent()
            assertEquals(MenuSyncState.Verified(4L), repository.menuSyncState.value)

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
            settingsJob.cancel()
        }

    @Test
    fun task412_p203_verificationContinuityAndZeroLagMenuSyncState_detectDisconnectOosAndPriceBounce() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()
            val storeSettingsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { firebaseDatabase.getReference("StoreSettings") } returns storeSettingsRef

            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { storeSettingsRef.addValueEventListener(any<ValueEventListener>()) } answers
                {
                    firstArg()
                }
            every { storeSettingsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    connectionController =
                        object : FirebaseConnectionController {
                            override fun reconnect(
                                firebaseDatabase: FirebaseDatabase,
                                reason: String,
                            ) {}
                        },
                    observeConnectionStatus = true,
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            val catSnap = mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
            val twoFoods89k =
                mockCollectionSnapshot(
                    listOf(
                        "food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 89_000L),
                        "food_002" to sampleRawFoodMap(id = "food_002", priceVnd = 75_000L),
                    )
                )
            connectedListeners.last().onDataChange(mockConnectedSnapshot(true))
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods89k)
            runCurrent()

            // Verify food_001 -> public menuSyncState has ZERO lag behind verifiedSyncGeneration
            val verify1Deferred = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods89k)
            runCurrent()
            val v1 = verify1Deferred.await() as FoodVerificationResult.Orderable
            assertEquals(
                MenuSyncState.Verified(v1.verifiedSyncGeneration!!),
                repository.menuSyncState.value,
            )
            assertTrue(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = v1.verificationEpoch,
                    verifiedFoodMutationEpoch = v1.foodMutationEpoch,
                )
            )
            assertTrue(
                repository.validateLiveFoodForCartWrite(
                    "food_001",
                    89_000L,
                    v1.verifiedSyncGeneration,
                ) is com.example.foodapp.domain.model.LiveFoodWriteValidity.Valid
            )

            // Unrelated food_002 price change does NOT invalidate food_001 verification continuity!
            foodsListeners
                .last()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf(
                            "food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 89_000L),
                            "food_002" to sampleRawFoodMap(id = "food_002", priceVnd = 82_000L),
                        )
                    )
                )
            runCurrent()
            assertTrue(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = v1.verificationEpoch,
                    verifiedFoodMutationEpoch = v1.foodMutationEpoch,
                )
            )

            // food_001 goes OOS then returns Available -> foodMutationEpoch invalidates v1
            // permanently!
            foodsListeners
                .last()
                .onDataChange(
                    mockCollectionSnapshot(
                        listOf(
                            "food_001" to
                                sampleRawFoodMap(
                                    id = "food_001",
                                    priceVnd = 89_000L,
                                    isAvailable = false,
                                )
                        )
                    )
                )
            foodsListeners.last().onDataChange(twoFoods89k)
            runCurrent()
            assertFalse(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = v1.verificationEpoch,
                    verifiedFoodMutationEpoch = v1.foodMutationEpoch,
                )
            )

            // Fresh verification v2 after recovery -> then background + disconnect + foreground +
            // reconnect
            val verify2Deferred = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods89k)
            runCurrent()
            val v2 = verify2Deferred.await() as FoodVerificationResult.Orderable
            assertTrue(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = v2.verificationEpoch,
                    verifiedFoodMutationEpoch = v2.foodMutationEpoch,
                )
            )

            repository.onAppBackgrounded()
            connectedListeners.last().onDataChange(mockConnectedSnapshot(false))
            runCurrent()
            repository.onAppForegrounded()
            connectedListeners.last().onDataChange(mockConnectedSnapshot(true))
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods89k)
            runCurrent()
            assertTrue(repository.menuSyncState.value is MenuSyncState.Verified)
            assertFalse(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = v2.verificationEpoch,
                    verifiedFoodMutationEpoch = v2.foodMutationEpoch,
                )
            )

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
        }

    @Test
    fun task413_p202_verifyOrderableFoodForCart_invalidatedWhileQueuedOnMutex_abortsWithoutStartingNewResync_whileDistinctValidRequestsSucceed() =
        runTest {
            val firebaseDatabase = mockk<FirebaseDatabase>()
            val connectedRef = mockk<DatabaseReference>()
            val categoryRef = mockk<DatabaseReference>()
            val foodsRef = mockk<DatabaseReference>()
            val storeSettingsRef = mockk<DatabaseReference>()

            val connectedListeners = mutableListOf<ValueEventListener>()
            val categoryListeners = mutableListOf<ValueEventListener>()
            val foodsListeners = mutableListOf<ValueEventListener>()

            every { firebaseDatabase.getReference(".info/connected") } returns connectedRef
            every { firebaseDatabase.getReference("Category") } returns categoryRef
            every { firebaseDatabase.getReference("Foods") } returns foodsRef
            every { firebaseDatabase.getReference("StoreSettings") } returns storeSettingsRef
            every { connectedRef.addValueEventListener(capture(connectedListeners)) } answers
                {
                    connectedListeners.last()
                }
            every { connectedRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { categoryRef.addValueEventListener(capture(categoryListeners)) } answers
                {
                    categoryListeners.last()
                }
            every { categoryRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { foodsRef.addValueEventListener(capture(foodsListeners)) } answers
                {
                    foodsListeners.last()
                }
            every { foodsRef.removeEventListener(any<ValueEventListener>()) } just runs
            every { storeSettingsRef.addValueEventListener(any<ValueEventListener>()) } answers
                {
                    firstArg()
                }
            every { storeSettingsRef.removeEventListener(any<ValueEventListener>()) } just runs

            val repository =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDatabase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    initialConnectTimeoutMillis = 10_000L,
                    connectionController =
                        object : FirebaseConnectionController {
                            override fun reconnect(
                                firebaseDatabase: FirebaseDatabase,
                                reason: String,
                            ) {}
                        },
                    observeConnectionStatus = true,
                )

            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.menuSyncState.collect {}
                }
            val catJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.categoriesState.collect {}
                }
            val foodJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { repository.foodsState.collect {} }
            runCurrent()

            val catSnap = mockCollectionSnapshot(listOf("cat_001" to sampleRawCategoryMap()))
            val twoFoods =
                mockCollectionSnapshot(
                    listOf(
                        "food_001" to sampleRawFoodMap(id = "food_001", priceVnd = 89_000L),
                        "food_002" to sampleRawFoodMap(id = "food_002", priceVnd = 75_000L),
                    )
                )
            connectedListeners.last().onDataChange(mockConnectedSnapshot(true))
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods)
            runCurrent()

            // 1. Request A holds verifyMutex; Request B queues on verifyMutex while foreground/
            //    connected -> background + disconnect + foreground + reconnect happens before A
            //    releases mutex -> Request B MUST return Unverified immediately without starting a
            //    new resync!
            val reqA = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            val reqB = async { repository.verifyOrderableFoodForCart("food_002") }
            runCurrent()

            val epochBeforeBounce = repository.verificationEpoch
            repository.onAppBackgrounded()
            connectedListeners.last().onDataChange(mockConnectedSnapshot(false))
            runCurrent()
            repository.onAppForegrounded()
            connectedListeners.last().onDataChange(mockConnectedSnapshot(true))
            runCurrent()
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods)
            runCurrent()

            assertTrue(repository.verificationEpoch > epochBeforeBounce)
            val resA = reqA.await()
            val resB = reqB.await()
            assertTrue(
                "reqA should be Unverified after bounce, got $resA",
                resA is FoodVerificationResult.Unverified,
            )
            assertTrue(
                "reqB queued on mutex should be Unverified after bounce, got $resB",
                resB is FoodVerificationResult.Unverified,
            )

            // 2. Two valid concurrent requests for TWO DISTINCT foods with NO disconnect/bounce
            //    BOTH succeed through verifyMutex!
            val valid1 = async { repository.verifyOrderableFoodForCart("food_001") }
            runCurrent()
            val valid2 = async { repository.verifyOrderableFoodForCart("food_002") }
            runCurrent()
            // Complete verify #1
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods)
            runCurrent()
            // Complete verify #2
            categoryListeners.last().onDataChange(catSnap)
            foodsListeners.last().onDataChange(twoFoods)
            runCurrent()

            val out1 = valid1.await() as FoodVerificationResult.Orderable
            val out2 = valid2.await() as FoodVerificationResult.Orderable
            assertEquals("food_001", out1.food.id)
            assertEquals("food_002", out2.food.id)
            assertTrue(
                repository.isVerificationContinuityIntact(
                    foodId = "food_001",
                    verifiedEpoch = out1.verificationEpoch,
                    verifiedFoodMutationEpoch = out1.foodMutationEpoch,
                )
            )
            assertTrue(
                repository.isVerificationContinuityIntact(
                    foodId = "food_002",
                    verifiedEpoch = out2.verificationEpoch,
                    verifiedFoodMutationEpoch = out2.foodMutationEpoch,
                )
            )

            syncJob.cancel()
            catJob.cancel()
            foodJob.cancel()
        }

    private fun mockConnectedSnapshot(connected: Boolean): DataSnapshot =
        mockk<DataSnapshot>().also { snapshot ->
            every { snapshot.exists() } returns true
            every { snapshot.value } returns connected
            every { snapshot.getValue(Boolean::class.java) } returns connected
            every { snapshot.children } returns emptyList()
        }

    private fun mockRawSnapshot(exists: Boolean, value: Any?): DataSnapshot =
        mockk<DataSnapshot>().also { snapshot ->
            every { snapshot.exists() } returns exists
            every { snapshot.value } returns value
            every { snapshot.children } returns emptyList()
        }

    private fun mockCollectionSnapshot(entries: List<Pair<String, Any?>>): DataSnapshot {
        val children =
            entries.map { (key, rawValue) ->
                mockk<DataSnapshot>().also { child ->
                    every { child.key } returns key
                    every { child.value } returns rawValue
                }
            }
        val mapValue = entries.toMap()
        return mockk<DataSnapshot>().also { snapshot ->
            every { snapshot.exists() } returns entries.isNotEmpty()
            every { snapshot.value } returns if (entries.isEmpty()) null else mapValue
            every { snapshot.children } returns children
        }
    }
}
