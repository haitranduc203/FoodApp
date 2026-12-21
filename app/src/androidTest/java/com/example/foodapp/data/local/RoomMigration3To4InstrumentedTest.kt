package com.example.foodapp.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutFinalizeResult
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.google.firebase.database.FirebaseDatabase
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomMigration3To4InstrumentedTest {

    @get:Rule
    val migrationTestHelper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrate3To4_preservesCartGuestSessionsAndMergeReceipts_andEnforcesPendingCheckoutInvariants() {
        val dbName = "migration_3_4_${UUID.randomUUID()}.db"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            // 1. Create v3 database with existing cart items, active/pending guest sessions, and
            // merge receipt
            migrationTestHelper.createDatabase(dbName, 3).apply {
                execSQL(
                    """
                    INSERT INTO `guest_sessions` (`session_id`, `state`, `active_slot`, `created_at`, `ended_at`, `pending_target_owner_key`)
                    VALUES
                        ('guest-active-1', 'ACTIVE', 1, 1000, NULL, NULL),
                        ('guest-pending-a', 'PENDING_MERGE', NULL, 900, 950, 'user:uid-a'),
                        ('guest-merged-1', 'MERGED', NULL, 800, 850, NULL)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO `guest_cart_merges` (`guest_session_id`, `target_owner_key`, `merged_line_count`, `merged_total_quantity`, `merged_at`)
                    VALUES ('guest-merged-1', 'user:uid-a', 1, 2, 850)
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO `cart_items` (`id`, `owner_key`, `food_id`, `food_name`, `image_path`, `unit_price_vnd`, `quantity`, `normalized_note`, `created_at`, `updated_at`)
                    VALUES
                        (10, 'user:uid-a', 'food_001', 'Pizza Margherita', 'file:///android_asset/food/margherita.jpg', 89000, 3, 'Ít cay', 1000, 1000),
                        (11, 'user:uid-a', 'food_002', 'Pizza Pepperoni', 'file:///android_asset/food/pepperoni.jpg', 95000, 1, '', 1010, 1010),
                        (12, 'guest:guest-active-1', 'food_003', 'Burger', 'file:///android_asset/food/burger.jpg', 65000, 2, '', 1020, 1020)
                    """
                        .trimIndent()
                )
                close()
            }

            // 2. Run explicit non-destructive MIGRATION_3_4 and validate schema against exported
            // 4.json
            migrationTestHelper
                .runMigrationsAndValidate(dbName, 4, true, AppDatabase.MIGRATION_3_4)
                .close()

            // 3. Open Room v4 and verify all v3 rows are intact + pending_checkouts works
            // atomically
            val db =
                Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            try {
                runBlocking {
                    val cartDao = db.cartDao()
                    val userACart = cartDao.getByOwner(CartOwner.Account("uid-a").storageKey)
                    assertEquals(2, userACart.size)
                    assertEquals(3, userACart.first { it.id == 10L }.quantity)

                    val activeGuest = cartDao.findActiveGuestSession()
                    assertEquals("guest-active-1", activeGuest?.sessionId)
                    assertEquals(GuestSessionEntity.STATE_ACTIVE, activeGuest?.state)

                    val pendingGuest = cartDao.findPendingGuestSessionsForOwner("user:uid-a")
                    assertEquals(1, pendingGuest.size)
                    assertEquals("guest-pending-a", pendingGuest.single().sessionId)

                    val receipt = cartDao.findGuestMergeReceipt("guest-merged-1")
                    assertNotNull(receipt)
                    assertEquals("user:uid-a", receipt?.targetOwnerKey)

                    // Exercise PendingCheckout prepare + single-active uniqueness + atomic cart
                    // deduction
                    val repo =
                        FirebaseOrderRepositoryImpl(
                            firebaseDatabase = FirebaseDatabase.getInstance(),
                            database = db,
                            currentAuthUidProvider = { "uid-a" },
                            isRtdbConnectedProvider = { true },
                            clockMillis = { 2_000L },
                        )

                    val orderId1 = "11111111-1111-4111-8111-111111111111"
                    val orderId2 = "22222222-2222-4222-8222-222222222222"
                    val addr =
                        DeliveryAddressSnapshot(
                            addressId = "addr_1",
                            recipientName = "Nguyễn Văn A",
                            phone = "0901234567",
                            addressLine = "125 NTMK, Quận 1",
                        )
                    val item =
                        PendingCheckoutItem(
                            lineIndex = 0,
                            cartItemId = 10L,
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "file:///android_asset/food/margherita.jpg",
                            unitPriceVnd = 89_000L,
                            quantity = 2,
                            normalizedNote = "Ít cay",
                            lineTotalVnd = 178_000L,
                        )
                    val fp =
                        OrderRules.computeContentFingerprint(
                            uid = "uid-a",
                            deliveryAddress = addr,
                            orderNote = "",
                            paymentMethod = PaymentMethod.COD,
                            subtotalVnd = 178_000L,
                            shippingFeeVnd = 0L,
                            totalAmountVnd = 178_000L,
                            items =
                                listOf(
                                    OrderRules.FingerprintItem(
                                        foodId = item.foodId,
                                        foodName = item.foodName,
                                        unitPriceVnd = item.unitPriceVnd,
                                        quantity = item.quantity,
                                        note = item.normalizedNote,
                                        lineTotalVnd = item.lineTotalVnd,
                                    )
                                ),
                        )
                    val pending1 =
                        PendingCheckout(
                            orderId = orderId1,
                            uid = "uid-a",
                            ownerKey = "user:uid-a",
                            state = PendingCheckoutState.PREPARED,
                            deliveryAddress = addr,
                            orderNote = "",
                            paymentMethod = PaymentMethod.COD,
                            subtotalVnd = 178_000L,
                            shippingFeeVnd = 0L,
                            totalAmountVnd = 178_000L,
                            freeShippingThresholdVnd = 150_000L,
                            minimumOrderVnd = 30_000L,
                            contentFingerprint = fp,
                            items = listOf(item),
                            createdAt = 2_000L,
                            updatedAt = 2_000L,
                        )

                    assertTrue(
                        repo.preparePendingCheckout(pending1)
                            is PendingCheckoutPrepareResult.Created
                    )
                    // Second active prepare for same UID must return ExistingActive (never
                    // duplicate!)
                    val duplicateAttempt =
                        repo.preparePendingCheckout(pending1.copy(orderId = orderId2))
                    assertTrue(duplicateAttempt is PendingCheckoutPrepareResult.ExistingActive)
                    assertEquals(
                        orderId1,
                        (duplicateAttempt as PendingCheckoutPrepareResult.ExistingActive)
                            .pendingCheckout
                            .orderId,
                    )

                    // Account B can independently prepare its own pending checkout without
                    // colliding with A
                    val pendingB =
                        pending1.copy(orderId = orderId2, uid = "uid-b", ownerKey = "user:uid-b")
                    assertTrue(
                        repo.preparePendingCheckout(pendingB)
                            is PendingCheckoutPrepareResult.Created
                    )

                    // Complete A's pending checkout atomically: deducts 2 from qty 3 -> leaves 1 of
                    // food_001 + untouched food_002
                    val finalize1 = repo.completePendingCheckoutAndDeductCart("uid-a", orderId1)
                    assertTrue(finalize1 is PendingCheckoutFinalizeResult.Completed)
                    val afterDeduct = cartDao.getByOwner("user:uid-a")
                    assertEquals(2, afterDeduct.size)
                    assertEquals(1, afterDeduct.first { it.id == 10L }.quantity)
                    assertEquals(1, afterDeduct.first { it.id == 11L }.quantity)

                    // Second finalize call is strictly idempotent -> AlreadyCompleted, does NOT
                    // deduct again!
                    val finalize2 = repo.completePendingCheckoutAndDeductCart("uid-a", orderId1)
                    assertTrue(finalize2 is PendingCheckoutFinalizeResult.AlreadyCompleted)
                    val afterSecondFinalize = cartDao.getByOwner("user:uid-a")
                    assertEquals(1, afterSecondFinalize.first { it.id == 10L }.quantity)
                    assertNull(db.pendingCheckoutDao().findActiveForUid("uid-a"))
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migrate4To5_preservesPendingCheckouts_andEnforcesDurableRequestIdIdempotency() {
        val dbName = "migration_4_5_${UUID.randomUUID()}.db"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            val existingOrderId = "33333333-3333-4333-8333-333333333333"
            migrationTestHelper.createDatabase(dbName, 4).apply {
                execSQL(
                    """
                    INSERT INTO `pending_checkouts` (
                        `order_id`, `uid`, `owner_key`, `state`, `active_slot`,
                        `recipient_name`, `recipient_phone`, `delivery_address_line`,
                        `delivery_address_note`, `delivery_address_id`, `order_note`,
                        `payment_method`, `subtotal_vnd`, `shipping_fee_vnd`, `total_amount_vnd`,
                        `free_shipping_threshold_vnd`, `minimum_order_vnd`, `content_fingerprint`,
                        `created_at`, `updated_at`, `completed_at`, `last_error_code`
                    ) VALUES (
                        '$existingOrderId', 'uid-legacy', 'user:uid-legacy', 'VERIFICATION_REQUIRED', 1,
                        'Khách V4', '0901234567', '123 Lê Lợi', '', 'addr_v4', 'Ghi chú V4',
                        'COD', 89000, 15000, 104000, 150000, 30000, 'fp-v4',
                        1000, 1000, NULL, NULL
                    )
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO `pending_checkout_items` (
                        `order_id`, `line_index`, `cart_item_id`, `food_id`, `food_name`,
                        `image_path`, `unit_price_vnd`, `quantity`, `normalized_note`, `line_total_vnd`
                    ) VALUES (
                        '$existingOrderId', 0, 1, 'food_001', 'Pizza Margherita',
                        '', 89000, 1, '', 89000
                    )
                    """
                        .trimIndent()
                )
                close()
            }

            // Run MIGRATION_4_5 and validate against exported 5.json
            migrationTestHelper
                .runMigrationsAndValidate(dbName, 5, true, AppDatabase.MIGRATION_4_5)
                .close()

            val db =
                Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            try {
                runBlocking {
                    val migrated = db.pendingCheckoutDao().findActiveForUid("uid-legacy")
                    assertNotNull(migrated)
                    assertEquals(existingOrderId, migrated!!.checkout.orderId)
                    assertEquals("", migrated.checkout.requestId)
                    assertEquals(1, migrated.items.size)

                    // Verify durable requestId idempotency across prepare -> complete -> replay
                    val repo =
                        FirebaseOrderRepositoryImpl(
                            firebaseDatabase = FirebaseDatabase.getInstance(),
                            database = db,
                            currentAuthUidProvider = { "uid-v5" },
                            isRtdbConnectedProvider = { true },
                            clockMillis = { 5_000L },
                        )
                    val orderIdA = "44444444-4444-4444-8444-444444444444"
                    val orderIdB = "55555555-5555-4555-8555-555555555555"
                    val addr =
                        DeliveryAddressSnapshot(
                            addressId = "addr_5",
                            recipientName = "Khách V5",
                            phone = "0901234567",
                            addressLine = "125 NTMK",
                        )
                    val item =
                        PendingCheckoutItem(
                            lineIndex = 0,
                            cartItemId = 1L,
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 2,
                            normalizedNote = "",
                            lineTotalVnd = 178_000L,
                        )
                    val pendingA =
                        PendingCheckout(
                            orderId = orderIdA,
                            uid = "uid-v5",
                            ownerKey = "user:uid-v5",
                            requestId = "stable-req-5",
                            state = PendingCheckoutState.PREPARED,
                            deliveryAddress = addr,
                            orderNote = "",
                            paymentMethod = PaymentMethod.COD,
                            subtotalVnd = 178_000L,
                            shippingFeeVnd = 0L,
                            totalAmountVnd = 178_000L,
                            freeShippingThresholdVnd = 150_000L,
                            minimumOrderVnd = 30_000L,
                            contentFingerprint = "fp-v5",
                            items = listOf(item),
                            createdAt = 5_000L,
                            updatedAt = 5_000L,
                        )
                    assertTrue(
                        repo.preparePendingCheckout(pendingA)
                            is PendingCheckoutPrepareResult.Created
                    )
                    assertTrue(
                        repo.completePendingCheckoutAndDeductCart("uid-v5", orderIdA)
                            is PendingCheckoutFinalizeResult.Completed
                    )

                    // Replay with SAME requestId after completion MUST return
                    // AlreadyCompletedForRequest(orderIdA) and never insert orderIdB!
                    val replay = repo.preparePendingCheckout(pendingA.copy(orderId = orderIdB))
                    assertEquals(
                        PendingCheckoutPrepareResult.AlreadyCompletedForRequest(orderIdA),
                        replay,
                    )
                    assertNull(db.pendingCheckoutDao().findByOrderIdAndUid(orderIdB, "uid-v5"))
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun migrate5To6_preservesPendingCheckouts_andSupportsSnapshotHistory() {
        val dbName = "migration_5_6_${UUID.randomUUID()}.db"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            val legacyOrderId = "66666666-6666-4666-8666-666666666666"
            migrationTestHelper.createDatabase(dbName, 5).apply {
                execSQL(
                    """
                    INSERT INTO `pending_checkouts` (
                        `order_id`, `uid`, `owner_key`, `request_id`, `state`, `active_slot`,
                        `recipient_name`, `recipient_phone`, `delivery_address_line`,
                        `delivery_address_note`, `delivery_address_id`, `order_note`,
                        `payment_method`, `subtotal_vnd`, `shipping_fee_vnd`, `total_amount_vnd`,
                        `free_shipping_threshold_vnd`, `minimum_order_vnd`, `content_fingerprint`,
                        `created_at`, `updated_at`, `completed_at`, `last_error_code`
                    ) VALUES (
                        '$legacyOrderId', 'uid-v5-legacy', 'user:uid-v5-legacy', 'req-v5-1',
                        'VERIFICATION_REQUIRED', 1, 'Khách V5', '0901234567', '123 Lê Lợi', '',
                        'addr_v5', 'Ghi chú V5', 'COD', 178000, 0, 178000, 150000, 30000,
                        'fp-v5-178k', 1000, 1000, NULL, NULL
                    )
                    """
                        .trimIndent()
                )
                execSQL(
                    """
                    INSERT INTO `pending_checkout_items` (
                        `order_id`, `line_index`, `cart_item_id`, `food_id`, `food_name`,
                        `image_path`, `unit_price_vnd`, `quantity`, `normalized_note`, `line_total_vnd`
                    ) VALUES (
                        '$legacyOrderId', 0, 1, 'food_001', 'Pizza Margherita',
                        '', 89000, 2, '', 178000
                    )
                    """
                        .trimIndent()
                )
                close()
            }

            // Run MIGRATION_5_6 and validate against exported 6.json
            migrationTestHelper
                .runMigrationsAndValidate(dbName, 6, true, AppDatabase.MIGRATION_5_6)
                .close()

            val db =
                Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            try {
                runBlocking {
                    val migrated = db.pendingCheckoutDao().findActiveForUid("uid-v5-legacy")
                    assertNotNull(migrated)
                    assertEquals(legacyOrderId, migrated!!.checkout.orderId)
                    assertEquals("req-v5-1", migrated.checkout.requestId)
                    assertEquals(178_000L, migrated.checkout.totalAmountVnd)

                    // Repricing a legacy v5 pending row MUST backfill the old v5 snapshot AND
                    // store the new v6 snapshot in pending_checkout_snapshot_history!
                    val repo =
                        FirebaseOrderRepositoryImpl(
                            firebaseDatabase = FirebaseDatabase.getInstance(),
                            database = db,
                            currentAuthUidProvider = { "uid-v5-legacy" },
                            isRtdbConnectedProvider = { true },
                            clockMillis = { 6_000L },
                        )
                    val legacyModel =
                        com.example.foodapp.data.mapper.OrderSnapshotMapper.fromRoomEntity(migrated)
                    val repriced =
                        legacyModel.copy(
                            subtotalVnd = 182_000L,
                            totalAmountVnd = 182_000L,
                            contentFingerprint = "fp-v6-182k",
                            items =
                                listOf(
                                    legacyModel.items
                                        .first()
                                        .copy(unitPriceVnd = 91_000L, lineTotalVnd = 182_000L)
                                ),
                        )
                    val updateRes = repo.updatePendingCheckoutSnapshot(repriced)
                    assertTrue(
                        updateRes
                            is com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success
                    )

                    val historyRows =
                        db.pendingCheckoutDao()
                            .findSnapshotHistoryByOrderId(legacyOrderId, "uid-v5-legacy")
                    assertEquals(2, historyRows.size)
                    assertEquals(
                        setOf("fp-v5-178k", "fp-v6-182k"),
                        historyRows.map { it.contentFingerprint }.toSet(),
                    )

                    // Completing the pending checkout MUST clean up snapshot history rows
                    assertTrue(
                        repo.completePendingCheckoutAndDeductCart("uid-v5-legacy", legacyOrderId)
                            is PendingCheckoutFinalizeResult.Completed
                    )
                    assertTrue(
                        db.pendingCheckoutDao()
                            .findSnapshotHistoryByOrderId(legacyOrderId, "uid-v5-legacy")
                            .isEmpty()
                    )
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }
}
