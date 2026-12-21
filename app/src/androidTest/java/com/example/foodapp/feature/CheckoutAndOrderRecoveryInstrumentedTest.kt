package com.example.foodapp.feature

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.domain.usecase.CheckoutQuoteLine
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.feature.checkout.CheckoutAddressState
import com.example.foodapp.feature.checkout.CheckoutLineDisplayItem
import com.example.foodapp.feature.checkout.CheckoutScreen
import com.example.foodapp.feature.checkout.CheckoutScreenUiState
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import dagger.hilt.android.EntryPointAccessors
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CheckoutAndOrderRecoveryInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun debugEntryPoint(): CartFoundationDebugEntryPoint =
        EntryPointAccessors.fromApplication(appContext, CartFoundationDebugEntryPoint::class.java)

    private fun noonVietnamMillis(): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        cal.set(2026, Calendar.DECEMBER, 18, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun rtdbAdminPatch(path: String, jsonBody: String?, method: String = "PUT") {
        val url = URL("http://10.0.2.2:9000/$path.json?ns=demo-uilovefoodapp-default-rtdb")
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("Authorization", "Bearer owner")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
        try {
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            }
            val code = conn.responseCode
            check(code in 200..299) { "Admin RTDB $method /$path failed HTTP $code" }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun readRtdbSnapshot(db: FirebaseDatabase, path: String): DataSnapshot =
        withTimeout(10_000L) {
            suspendCancellableCoroutine { cont ->
                db.getReference(path)
                    .get()
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
            }
        }

    @Test
    fun tc09_tc10_tc14_tc16_tc21_realFirebaseEmulatorAndRealRoom_codCheckoutRecoveryAndSnapshotIntegrity():
        Unit = runBlocking {
        val ep = debugEntryPoint()
        val firebaseAuth = ep.firebaseAuth()
        val firebaseDb = ep.firebaseDatabase()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val roomDb =
            Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()

        val createdOrderIds = mutableListOf<String>()
        val emailA = "task6_a_${UUID.randomUUID().toString().take(8)}@example.com"
        val emailB = "task6_b_${UUID.randomUUID().toString().take(8)}@example.com"

        try {
            val authRepo = FirebaseAuthRepositoryImpl(firebaseAuth, scope)
            val userRepo = FirebaseUserRepositoryImpl(firebaseDb)
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            // Reuse the app's single Hilt UserSessionManager to avoid a dual AuthStateListener
            // race against the app singleton on Users/{uid} profile creation.
            val sessionManager = ep.userSessionManager()
            sessionManager.signOut()
            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    database = roomDb,
                    currentAuthUidProvider = { authRepo.currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    clockMillis = ::noonVietnamMillis,
                )

            // Keep live streams active just as CheckoutViewModel does, and await server
            // verification
            val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
            val catKeeper = scope.launch { foodRepo.categoriesState.collect {} }
            val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
            val settingsKeeper = scope.launch { foodRepo.storeSettingsState.collect {} }
            val offsetKeeper = scope.launch { foodRepo.serverTimeOffsetMillis.collect {} }
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                foodRepo.categoriesState.first { it is DataStreamState.Success }
                foodRepo.foodsState.first { it is DataStreamState.Success }
                foodRepo.storeSettingsState.first {
                    it is DataStreamState.Success && it.data != null
                }
                foodRepo.serverTimeOffsetMillis.first { it != null }
            }

            val liveFoods = (foodRepo.foodsState.value as DataStreamState.Success).data
            val food1 = liveFoods.first { it.id == "food_001" } // 89.000 ₫
            val food2 = liveFoods.first { it.id == "food_002" } // 99.000 ₫
            val originalFood1Price = food1.priceVnd

            // Register Customer A (P3-01: explicit named arguments + persisted profile phone check)
            val regA =
                sessionManager.register(
                    fullName = "Nguyễn Văn A",
                    email = emailA,
                    phone = "0901234567",
                    password = "password123",
                )
            assertTrue("Register A must succeed: $regA", regA is AuthResult.Success)
            val customerA =
                sessionManager.sessionState.first { it is UserSessionState.Customer }
                    as UserSessionState.Customer
            val uidA = customerA.user.uid
            val profileA = userRepo.getUserProfile(uidA)
            assertTrue("Profile A must load: $profileA", profileA is AuthResult.Success)
            assertEquals("0901234567", (profileA as AuthResult.Success).data?.phone)
            assertEquals("Nguyễn Văn A", profileA.data?.fullName)
            val ownerA = CartOwner.Account(uidA)

            val addrA =
                UserAddress(
                    id = "addr_a_1",
                    recipientName = "Nguyễn Văn A",
                    phone = "0901234567",
                    addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                    note = "Gọi trước",
                    isDefault = true,
                )
            assertTrue(userRepo.saveAddress(uidA, addrA) is AuthResult.Success)

            // TC14 + TC09: 2 × 89.000 = 178.000 >= 150.000 -> Free shipping (0 ₫); concurrent
            // double submit -> 1 order
            cartRepo.addItem(ownerA, food1, 2, "Ít cay")

            val uuidPool = listOf(UUID.randomUUID().toString(), UUID.randomUUID().toString())
            val uuidIdx = AtomicInteger(0)
            val coordinator =
                CheckoutCoordinator(
                    orderRepository = orderRepo,
                    cartRepository = cartRepo,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    validateCheckoutUseCase = ValidateCheckoutUseCase(),
                    orderIdGenerator = { uuidPool[uuidIdx.getAndIncrement()] },
                    clockMillis = ::noonVietnamMillis,
                )

            val d1 = async { coordinator.placeOrder(addrA, "Giao nhanh", null) }
            val d2 = async { coordinator.placeOrder(addrA, "Giao nhanh", null) }
            val res1 = d1.await()
            val res2 = d2.await()
            val orderId1 =
                when {
                    res1 is CheckoutSubmitOutcome.Success -> res1.orderId
                    res2 is CheckoutSubmitOutcome.Success -> res2.orderId
                    else -> throw AssertionError("Expected one Success, got res1=$res1, res2=$res2")
                }
            createdOrderIds.add(orderId1)
            assertEquals(uuidPool[0], orderId1)

            // Verify real RTDB node has exact schema, 0 shipping fee, PENDING, UNPAID, and 1
            // evt_created event
            val orderSnap = readRtdbSnapshot(firebaseDb, "Orders/$orderId1")
            assertTrue("Order must exist in real RTDB Emulator", orderSnap.exists())
            assertEquals(uidA, orderSnap.child("userId").value)
            assertEquals("PENDING", orderSnap.child("status").value)
            assertEquals("UNPAID", orderSnap.child("paymentStatus").value)
            assertEquals(178_000L, (orderSnap.child("subtotal").value as Number).toLong())
            assertEquals(0L, (orderSnap.child("shippingFee").value as Number).toLong())
            assertEquals(178_000L, (orderSnap.child("totalAmount").value as Number).toLong())
            assertEquals(1L, orderSnap.child("statusHistory").childrenCount)
            assertTrue(
                orderSnap.child("statusHistory").hasChild(OrderRules.INITIAL_STATUS_EVENT_ID)
            )
            assertTrue(
                "Room cart for A must be empty after deduction",
                cartRepo.getCartSnapshot(ownerA).isEmpty(),
            )

            // TC16: Change food_001 price on RTDB Emulator -> observeOrder still keeps frozen
            // 89.000 ₫ snapshot!
            rtdbAdminPatch("Foods/food_001/priceVnd", "129000")
            try {
                val observedOrder =
                    withTimeout(8_000L) {
                        orderRepo.observeOrder(orderId1).first {
                            it is DataStreamState.Success && it.data != null
                        } as DataStreamState.Success<Order?>
                    }
                assertEquals(originalFood1Price, observedOrder.data!!.items.single().unitPriceVnd)
            } finally {
                rtdbAdminPatch("Foods/food_001/priceVnd", originalFood1Price.toString())
            }

            // TC10: Simulated lost-response recovery on real RTDB + cart mutated while waiting
            cartRepo.addItem(ownerA, food2, 2, "Không hành")
            val orderId2 = uuidPool[1]
            createdOrderIds.add(orderId2)
            val cartSnap2 = cartRepo.getCartSnapshot(ownerA)
            val quoteRes =
                ValidateCheckoutUseCase()(
                    com.example.foodapp.domain.usecase.CheckoutValidationInput(
                        sessionState = sessionManager.sessionState.value,
                        cartItems = cartSnap2,
                        categoriesState = foodRepo.categoriesState.value,
                        foodsState = foodRepo.foodsState.value,
                        menuSyncState = foodRepo.menuSyncState.value,
                        storeSettingsState = foodRepo.storeSettingsState.value,
                        estimatedServerNowMillis = noonVietnamMillis(),
                        selectedAddress = addrA,
                    )
                )
                    as com.example.foodapp.domain.usecase.CheckoutValidationResult.Ready

            val pending2 =
                quoteRes.quote.toPendingCheckout(
                    orderId = orderId2,
                    uid = uidA,
                    address =
                        DeliveryAddressSnapshot(
                            addressId = addrA.id,
                            recipientName = addrA.recipientName,
                            phone = addrA.phone,
                            addressLine = addrA.addressLine,
                            note = addrA.note,
                        ),
                    orderNote = "Recovery test",
                    nowMillis = noonVietnamMillis(),
                    state = PendingCheckoutState.SUBMITTING,
                )
            orderRepo.preparePendingCheckout(pending2)
            // Commit directly to real RTDB Emulator, simulating server committed before network
            // drop
            val txCommit = orderRepo.submitOrderTransaction(pending2)
            assertTrue(
                txCommit is com.example.foodapp.domain.model.OrderCreateTransactionResult.Created
            )

            // User adds 1 more food2 (qty 2 -> 3) AND adds food1 while PendingCheckout is still
            // open
            cartRepo.addItem(ownerA, food2, 1, "Không hành")
            cartRepo.addItem(ownerA, food1, 1, "Mới thêm")

            // Recover -> server confirms existing order2, deducts ONLY ordered qty 2 of food2,
            // preserves 1 food2 + 1 food1!
            val recoverRes = coordinator.recoverPendingCheckout()
            assertEquals(CheckoutSubmitOutcome.Success(orderId2), recoverRes)
            val postRecoverCart = cartRepo.getCartSnapshot(ownerA)
            assertEquals(2, postRecoverCart.size)
            assertEquals(1, postRecoverCart.first { it.foodId == food2.id }.quantity)
            assertEquals(1, postRecoverCart.first { it.foodId == food1.id }.quantity)

            // TC21: Switch to Customer B -> B cannot read Customer A's order on real RTDB Emulator!
            sessionManager.signOut()
            val regB =
                sessionManager.register(
                    fullName = "Trần Thị B",
                    email = emailB,
                    phone = "0909876543",
                    password = "password123",
                )
            assertTrue(regB is AuthResult.Success)
            val customerB =
                sessionManager.sessionState.first { it is UserSessionState.Customer }
                    as UserSessionState.Customer
            val profileB = userRepo.getUserProfile(customerB.user.uid)
            assertTrue("Profile B must load: $profileB", profileB is AuthResult.Success)
            assertEquals("0909876543", (profileB as AuthResult.Success).data?.phone)

            val bReadA =
                withTimeout(8_000L) {
                    orderRepo.observeOrder(orderId1).first { it !is DataStreamState.Loading }
                }
            assertTrue(
                "Customer B must get PermissionDenied error reading A's order, got $bReadA",
                bReadA is DataStreamState.Error,
            )

            sessionManager.signOut()
            menuKeeper.cancel()
            catKeeper.cancel()
            foodKeeper.cancel()
            settingsKeeper.cancel()
            offsetKeeper.cancel()
        } finally {
            for (oid in createdOrderIds) {
                runCatching { rtdbAdminPatch("Orders/$oid", null, method = "DELETE") }
            }
            roomDb.close()
            scope.cancel()
        }
    }

    @Test
    fun tc18_checkoutAndOrderDetailRenderCleanlyInLandscapeAndFontScale15x() {
        val sampleAddr =
            UserAddress(
                id = "addr_1",
                recipientName = "Nguyễn Văn A",
                phone = "0901234567",
                addressLine = "125 Nguyễn Thị Minh Khai, Quận 1, TP. Hồ Chí Minh",
                isDefault = true,
            )
        val quote =
            CheckoutQuote(
                lines =
                    listOf(
                        CheckoutQuoteLine(
                            cartItemId = 1L,
                            foodId = "food_001",
                            foodName = "Pizza phô mai Margherita",
                            imagePath = "file:///android_asset/food/margherita.jpg",
                            storedUnitPriceVnd = 89_000L,
                            liveUnitPriceVnd = 99_000L,
                            quantity = 2,
                            normalizedNote = "Ít cay",
                            liveLineTotalVnd = 198_000L,
                        )
                    ),
                subtotalVnd = 198_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 198_000L,
                freeShippingThresholdVnd = 150_000L,
                amountToFreeShippingVnd = 0L,
                isFreeShippingApplied = true,
                minimumOrderVnd = 30_000L,
            )
        var confirmClicked = false
        val uiState =
            CheckoutScreenUiState(
                isLoading = false,
                addressState = CheckoutAddressState.Loaded(listOf(sampleAddr), sampleAddr),
                items =
                    listOf(
                        CheckoutLineDisplayItem(
                            cartItemId = 1L,
                            foodId = "food_001",
                            foodName = "Pizza phô mai Margherita",
                            imagePath = "file:///android_asset/food/margherita.jpg",
                            storedUnitPriceVnd = 89_000L,
                            liveUnitPriceVnd = 99_000L,
                            quantity = 2,
                            note = "Ít cay",
                            lineTotalVnd = 198_000L,
                            isUnavailable = false,
                        )
                    ),
                activeQuote = quote,
                quoteChangesRequiringConfirmation =
                    listOf(
                        QuoteChangeDetail.ItemPriceChanged(
                            foodId = "food_001",
                            foodName = "Pizza phô mai Margherita",
                            oldUnitPriceVnd = 89_000L,
                            newUnitPriceVnd = 99_000L,
                        )
                    ),
            )

        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(640.dp, 360.dp)) then
                    DeviceConfigurationOverride.FontScale(1.5f)
            ) {
                FoodAppTheme {
                    CheckoutScreen(
                        uiState = uiState,
                        onBackClick = {},
                        onBackToCart = {},
                        onManageAddresses = {},
                        onOrderNoteChange = {},
                        onOpenAddressPicker = {},
                        onDismissAddressPicker = {},
                        onSelectAddress = {},
                        onOpenAddAddress = {},
                        onOpenEditAddress = {},
                        onDismissAddressEditor = {},
                        onEditorRecipientChange = {},
                        onEditorPhoneChange = {},
                        onEditorLineChange = {},
                        onEditorNoteChange = {},
                        onEditorDefaultChange = {},
                        onSaveEditor = {},
                        onRetryAddresses = {},
                        onRetryDataSync = {},
                        onConfirmQuoteChanges = { confirmClicked = true },
                        onPlaceOrder = {},
                        onRecoverPendingCheckout = {},
                        onConfirmRecoveryNewQuote = {},
                        onCancelUncreatedPending = {},
                        onOpenConfirmedOrder = {},
                    )
                }
            }
        }

        // In landscape + 1.5x font scale, quote banner & inline submit button are both scrollable
        // and reachable!
        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_confirm_quote_button"))
        composeRule
            .onNodeWithTag("checkout_confirm_quote_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(confirmClicked)

        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_place_order_button"))
        // Still disabled while quoteChangesRequiringConfirmation is non-empty
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun task61_p204_realRtdbEmulator_verifyOrderOnServerBypassesSdkCacheWhenUnreachableAndConfirmsOnline() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseAuth = ep.firebaseAuth()
            val firebaseDb = ep.firebaseDatabase()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()

            val orderId = UUID.randomUUID().toString()
            val email = "task61_p204_${UUID.randomUUID().toString().take(8)}@example.com"
            try {
                val authRepo = FirebaseAuthRepositoryImpl(firebaseAuth, scope)
                val userRepo = FirebaseUserRepositoryImpl(firebaseDb)
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
                val sessionManager = ep.userSessionManager()
                sessionManager.signOut()

                val reg =
                    sessionManager.register(
                        fullName = "Khách Cache Test",
                        email = email,
                        phone = "0901234567",
                        password = "password123",
                    )
                assertTrue("Register must succeed: $reg", reg is AuthResult.Success)
                val uid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                val owner = CartOwner.Account(uid)

                val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
                val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                }
                val food1 =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.first {
                        it.id == "food_001"
                    }
                cartRepo.addItem(owner, food1, 2, "Không cay")

                val addr =
                    DeliveryAddressSnapshot(
                        addressId = "addr_p204",
                        recipientName = "Khách Cache Test",
                        phone = "0901234567",
                        addressLine = "125 NTMK, Quận 1",
                    )
                val cartLine = cartRepo.getCartSnapshot(owner).single()
                val pending =
                    com.example.foodapp.domain.model.PendingCheckout(
                        orderId = orderId,
                        uid = uid,
                        ownerKey = owner.storageKey,
                        requestId = "req-p204",
                        state = PendingCheckoutState.VERIFICATION_REQUIRED,
                        deliveryAddress = addr,
                        orderNote = "P2-04 test",
                        paymentMethod = com.example.foodapp.domain.model.PaymentMethod.COD,
                        subtotalVnd = food1.priceVnd * 2,
                        shippingFeeVnd = 0L,
                        totalAmountVnd = food1.priceVnd * 2,
                        freeShippingThresholdVnd = 150_000L,
                        minimumOrderVnd = 30_000L,
                        contentFingerprint =
                            OrderRules.computeContentFingerprint(
                                uid = uid,
                                deliveryAddress = addr,
                                orderNote = "P2-04 test",
                                paymentMethod = com.example.foodapp.domain.model.PaymentMethod.COD,
                                subtotalVnd = food1.priceVnd * 2,
                                shippingFeeVnd = 0L,
                                totalAmountVnd = food1.priceVnd * 2,
                                items =
                                    listOf(
                                        OrderRules.FingerprintItem(
                                            foodId = food1.id,
                                            foodName = food1.name,
                                            unitPriceVnd = food1.priceVnd,
                                            quantity = 2,
                                            note = "Không cay",
                                            lineTotalVnd = food1.priceVnd * 2,
                                        )
                                    ),
                            ),
                        items =
                            listOf(
                                com.example.foodapp.domain.model.PendingCheckoutItem(
                                    lineIndex = 0,
                                    cartItemId = cartLine.id,
                                    foodId = food1.id,
                                    foodName = food1.name,
                                    imagePath = food1.imagePath,
                                    unitPriceVnd = food1.priceVnd,
                                    quantity = 2,
                                    normalizedNote = "Không cay",
                                    lineTotalVnd = food1.priceVnd * 2,
                                )
                            ),
                        createdAt = noonVietnamMillis(),
                        updatedAt = noonVietnamMillis(),
                    )

                val onlineRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )
                onlineRepo.preparePendingCheckout(pending)
                val created = onlineRepo.submitOrderTransaction(pending)
                assertTrue(
                    "Order must commit on RTDB Emulator: $created",
                    created is com.example.foodapp.domain.model.OrderCreateTransactionResult.Created,
                )
                // Warm SDK local cache via SDK read
                val sdkSnap = readRtdbSnapshot(firebaseDb, "Orders/$orderId")
                assertTrue(sdkSnap.exists())

                // Simulate stale .info/connected == true while server endpoint is unreachable:
                // verifyOrderOnServer MUST NOT fall back to Firebase SDK cache!
                val deadPort = java.net.ServerSocket(0).use { it.localPort }
                val unreachableReader =
                    com.example.foodapp.data.repository.RtdbRestOrderServerReader(
                        firebaseDatabase = firebaseDb,
                        firebaseAuth = firebaseAuth,
                        restConfig =
                            com.example.foodapp.data.repository.OrderServerRestConfig(
                                baseUrl = "http://127.0.0.1:$deadPort",
                                namespace = "demo-uilovefoodapp-default-rtdb",
                            ),
                    )
                val staleConnectedRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { true },
                        clockMillis = ::noonVietnamMillis,
                        rtdbTimeoutMillis = 3_000L,
                        orderServerReader = unreachableReader,
                    )
                val offlineLookup = staleConnectedRepo.verifyOrderOnServer(pending)
                assertTrue(
                    "Unreachable server must return Uncertain(NETWORK_OR_OFFLINE), got $offlineLookup",
                    offlineLookup is
                        com.example.foodapp.domain.model.ServerOrderLookupResult.Uncertain &&
                        offlineLookup.code ==
                            com.example.foodapp.domain.model.OrderErrorCode.NETWORK_OR_OFFLINE,
                )
                assertEquals(2, cartRepo.getCartSnapshot(owner).sumOf { it.quantity })

                // Real online REST verification confirms match directly from RTDB Emulator
                val onlineLookup = onlineRepo.verifyOrderOnServer(pending)
                assertTrue(
                    "Online server lookup must return ConfirmedMatch, got $onlineLookup",
                    onlineLookup
                        is com.example.foodapp.domain.model.ServerOrderLookupResult.ConfirmedMatch,
                )
                assertEquals(
                    orderId,
                    (onlineLookup
                            as
                            com.example.foodapp.domain.model.ServerOrderLookupResult.ConfirmedMatch)
                        .order
                        .orderId,
                )

                // Genuine non-existent order while online returns ConfirmedNotFound
                val missingPending = pending.copy(orderId = UUID.randomUUID().toString())
                assertEquals(
                    com.example.foodapp.domain.model.ServerOrderLookupResult.ConfirmedNotFound,
                    onlineRepo.verifyOrderOnServer(missingPending),
                )

                sessionManager.signOut()
                menuKeeper.cancel()
                foodKeeper.cancel()
            } finally {
                runCatching { rtdbAdminPatch("Orders/$orderId", null, method = "DELETE") }
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task62_p203_realRtdbEmulator_atomicCancellationTombstoneBlocksDelayedCommitAndDetectsRace() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val userRepo = ep.userRepository()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()

            val orderIdCancelled = UUID.randomUUID().toString()
            val orderIdRaced = UUID.randomUUID().toString()
            val email = "task62_p203_${UUID.randomUUID().toString().take(8)}@example.com"
            var registeredUid: String? = null
            try {
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
                val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
                val catKeeper = scope.launch { foodRepo.categoriesState.collect {} }
                val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
                val settingsKeeper = scope.launch { foodRepo.storeSettingsState.collect {} }
                val offsetKeeper = scope.launch { foodRepo.serverTimeOffsetMillis.collect {} }
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                    foodRepo.storeSettingsState.first {
                        it is DataStreamState.Success && it.data != null
                    }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }
                val food1 =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.first {
                        it.id == "food_001"
                    }

                sessionManager.signOut()
                assertTrue(
                    sessionManager.register(
                        fullName = "Khách P2-03",
                        email = email,
                        phone = "0901234567",
                        password = "password123",
                    ) is AuthResult.Success
                )
                val uid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                registeredUid = uid
                val owner = CartOwner.Account(uid)
                val addr =
                    UserAddress(
                        id = "addr_p203",
                        recipientName = "Khách P2-03",
                        phone = "0901234567",
                        addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                        isDefault = true,
                    )
                assertTrue(userRepo.saveAddress(uid, addr) is AuthResult.Success)
                cartRepo.addItem(owner, food1, 2, "Ít cay")

                val realOrderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )

                // Scenario 1: Delayed transport returns TIMEOUT -> user cancels -> RTDB tombstone
                // written -> delayed submitOrderTransaction runs against REAL RTDB Emulator and
                // MUST be rejected by Security Rules (Orders/{orderIdCancelled} remains absent).
                val delayedRelease = kotlinx.coroutines.CompletableDeferred<Unit>()
                val delayedDone =
                    kotlinx.coroutines.CompletableDeferred<
                        com.example.foodapp.domain.model.OrderCreateTransactionResult
                    >()
                val delayedWrapper =
                    object :
                        com.example.foodapp.domain.repository.OrderRepository by realOrderRepo {
                        override suspend fun submitOrderTransaction(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.OrderCreateTransactionResult {
                            scope.launch {
                                delayedRelease.await()
                                delayedDone.complete(
                                    realOrderRepo.submitOrderTransaction(pendingCheckout)
                                )
                            }
                            return com.example.foodapp.domain.model.OrderCreateTransactionResult
                                .Uncertain(
                                    code = com.example.foodapp.domain.model.OrderErrorCode.TIMEOUT,
                                    detail = "Simulated delayed transport timeout",
                                )
                        }
                    }

                val uuidPool = listOf(orderIdCancelled, orderIdRaced)
                val uuidIdx = AtomicInteger(0)
                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = delayedWrapper,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { uuidPool[uuidIdx.getAndIncrement()] },
                        clockMillis = ::noonVietnamMillis,
                    )

                val first = coordinator.placeOrder(addr, "delayed", null, "req-p203-1")
                assertTrue(first is CheckoutSubmitOutcome.VerificationPending)
                val cancelRes = coordinator.cancelUncreatedPendingCheckout(orderIdCancelled)
                assertEquals(
                    com.example.foodapp.domain.usecase.CheckoutCancelOutcome.Cancelled(
                        orderIdCancelled
                    ),
                    cancelRes,
                )

                // Release delayed submit -> RTDB Rules MUST reject it because tombstone exists!
                delayedRelease.complete(Unit)
                val lateOutcome = withTimeout(15_000L) { delayedDone.await() }
                assertTrue(
                    "Delayed commit after tombstone must NOT succeed: $lateOutcome",
                    lateOutcome
                        is com.example.foodapp.domain.model.OrderCreateTransactionResult.Uncertain,
                )
                val orderSnap = readRtdbSnapshot(firebaseDb, "Orders/$orderIdCancelled")
                assertTrue(
                    "Orders/$orderIdCancelled must remain absent after tombstone",
                    !orderSnap.exists(),
                )
                assertEquals(2, cartRepo.getCartSnapshot(owner).sumOf { it.quantity })

                // Scenario 2: Order commits on server BEFORE tombstone write -> RTDB Rules reject
                // tombstone -> cancelUncreatedPendingCheckout detects ConfirmedMatch and returns
                // ActuallyConfirmed, deducting cart cleanly once!
                val raceWrapper =
                    object :
                        com.example.foodapp.domain.repository.OrderRepository by realOrderRepo {
                        var verifiedOnce = false

                        override suspend fun submitOrderTransaction(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.OrderCreateTransactionResult {
                            return com.example.foodapp.domain.model.OrderCreateTransactionResult
                                .Uncertain(
                                    code = com.example.foodapp.domain.model.OrderErrorCode.TIMEOUT
                                )
                        }

                        override suspend fun verifyOrderOnServer(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.ServerOrderLookupResult {
                            if (!verifiedOnce) {
                                verifiedOnce = true
                                // Simulate point-in-time GET returning NotFound just before late
                                // commit lands on RTDB
                                return com.example.foodapp.domain.model.ServerOrderLookupResult
                                    .ConfirmedNotFound
                            }
                            return realOrderRepo.verifyOrderOnServer(pendingCheckout)
                        }

                        override suspend fun writeCancellationTombstone(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.ServerCancellationTombstoneResult {
                            // Delayed commit lands on REAL RTDB right before tombstone PUT!
                            val created = realOrderRepo.submitOrderTransaction(pendingCheckout)
                            assertTrue(
                                created
                                    is
                                    com.example.foodapp.domain.model.OrderCreateTransactionResult.Created
                            )
                            return realOrderRepo.writeCancellationTombstone(pendingCheckout)
                        }
                    }

                val raceCoordinator =
                    CheckoutCoordinator(
                        orderRepository = raceWrapper,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { orderIdRaced },
                        clockMillis = ::noonVietnamMillis,
                    )
                val second = raceCoordinator.placeOrder(addr, "race-commit", null, "req-p203-2")
                assertTrue(second is CheckoutSubmitOutcome.VerificationPending)
                val raceCancel = raceCoordinator.cancelUncreatedPendingCheckout(orderIdRaced)
                assertEquals(
                    com.example.foodapp.domain.usecase.CheckoutCancelOutcome.ActuallyConfirmed(
                        orderIdRaced
                    ),
                    raceCancel,
                )
                assertEquals(0, cartRepo.getCartSnapshot(owner).sumOf { it.quantity })
                assertTrue(readRtdbSnapshot(firebaseDb, "Orders/$orderIdRaced").exists())

                sessionManager.signOut()
                menuKeeper.cancel()
                catKeeper.cancel()
                foodKeeper.cancel()
                settingsKeeper.cancel()
                offsetKeeper.cancel()
            } finally {
                runCatching { rtdbAdminPatch("Orders/$orderIdCancelled", null, method = "DELETE") }
                runCatching { rtdbAdminPatch("Orders/$orderIdRaced", null, method = "DELETE") }
                registeredUid?.let { uid ->
                    runCatching {
                        rtdbAdminPatch(
                            "OrderCancellations/$uid/$orderIdCancelled",
                            null,
                            method = "DELETE",
                        )
                    }
                    runCatching {
                        rtdbAdminPatch(
                            "OrderCancellations/$uid/$orderIdRaced",
                            null,
                            method = "DELETE",
                        )
                    }
                }
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task63_p201_realRtdbEmulator_repricedRetryInterruptedNeverAllowsLateCommitAfterCancel() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val userRepo = ep.userRepository()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()

            val orderId = UUID.randomUUID().toString()
            val email = "task63_p201_${UUID.randomUUID().toString().take(8)}@example.com"
            var registeredUid: String? = null
            try {
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
                val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
                val catKeeper = scope.launch { foodRepo.categoriesState.collect {} }
                val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
                val settingsKeeper = scope.launch { foodRepo.storeSettingsState.collect {} }
                val offsetKeeper = scope.launch { foodRepo.serverTimeOffsetMillis.collect {} }
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                    foodRepo.storeSettingsState.first {
                        it is DataStreamState.Success && it.data != null
                    }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }
                val food1 =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.first {
                        it.id == "food_001"
                    }

                sessionManager.signOut()
                assertTrue(
                    sessionManager.register(
                        fullName = "Khách P2-01",
                        email = email,
                        phone = "0901234567",
                        password = "password123",
                    ) is AuthResult.Success
                )
                val uid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                registeredUid = uid
                val owner = CartOwner.Account(uid)
                val addr =
                    UserAddress(
                        id = "addr_p201",
                        recipientName = "Khách P2-01",
                        phone = "0901234567",
                        addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                        isDefault = true,
                    )
                assertTrue(userRepo.saveAddress(uid, addr) is AuthResult.Success)
                cartRepo.addItem(owner, food1, 2, "Ít cay")

                val realOrderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )

                val delayedRelease = kotlinx.coroutines.CompletableDeferred<Unit>()
                val delayedDone =
                    kotlinx.coroutines.CompletableDeferred<
                        com.example.foodapp.domain.model.OrderCreateTransactionResult
                    >()
                var submittingCalls = 0
                val faultWrapper =
                    object :
                        com.example.foodapp.domain.repository.OrderRepository by realOrderRepo {
                        override suspend fun updatePendingCheckoutState(
                            uid: String,
                            orderId: String,
                            newState: PendingCheckoutState,
                            lastErrorCode: String?,
                        ): com.example.foodapp.domain.model.PendingCheckoutStorageResult<Unit> {
                            if (
                                newState == PendingCheckoutState.SUBMITTING &&
                                    ++submittingCalls == 2
                            ) {
                                return com.example.foodapp.domain.model.PendingCheckoutStorageResult
                                    .StorageError(
                                        IllegalStateException("Injected 2nd SUBMITTING fault")
                                    )
                            }
                            return realOrderRepo.updatePendingCheckoutState(
                                uid,
                                orderId,
                                newState,
                                lastErrorCode,
                            )
                        }

                        override suspend fun submitOrderTransaction(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.OrderCreateTransactionResult {
                            scope.launch {
                                delayedRelease.await()
                                delayedDone.complete(
                                    realOrderRepo.submitOrderTransaction(pendingCheckout)
                                )
                            }
                            return com.example.foodapp.domain.model.OrderCreateTransactionResult
                                .Uncertain(
                                    code = com.example.foodapp.domain.model.OrderErrorCode.TIMEOUT,
                                    detail = "Simulated delayed transport timeout",
                                )
                        }
                    }

                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = faultWrapper,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { orderId },
                        clockMillis = ::noonVietnamMillis,
                    )

                // 1. Place order -> delayed transport timeout
                val first = coordinator.placeOrder(addr, "reprice-interrupt", null, "req-p201-63")
                assertTrue(first is CheckoutSubmitOutcome.VerificationPending)

                // 2. Price changes 89k -> 91k, recover -> RecoveryQuoteChanged
                rtdbAdminPatch("Foods/food_001/priceVnd", "91000")
                withTimeout(15_000L) {
                    foodRepo.foodsState.first {
                        it is DataStreamState.Success &&
                            it.data.any { f -> f.id == "food_001" && f.priceVnd == 91_000L }
                    }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                }
                val changed = coordinator.recoverPendingCheckout(expectedOrderId = orderId)
                assertTrue(changed is CheckoutSubmitOutcome.RecoveryQuoteChanged)
                val newQuote = (changed as CheckoutSubmitOutcome.RecoveryQuoteChanged).newQuote

                // 3. Repriced retry fails on 2nd SUBMITTING -> Room MUST keep VERIFICATION_REQUIRED
                val retryRes = coordinator.recoverPendingCheckout(newQuote, orderId)
                assertEquals(CheckoutSubmitOutcome.RoomStorageError, retryRes)
                val persisted =
                    (realOrderRepo.getActivePendingCheckout(uid)
                            as
                            com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                        .value
                assertEquals(PendingCheckoutState.VERIFICATION_REQUIRED, persisted?.state)

                // 4. Cancel writes atomic tombstone -> delayed old submit MUST be rejected by RTDB
                val cancelRes = coordinator.cancelUncreatedPendingCheckout(orderId)
                assertEquals(
                    com.example.foodapp.domain.usecase.CheckoutCancelOutcome.Cancelled(orderId),
                    cancelRes,
                )
                delayedRelease.complete(Unit)
                val lateOutcome = withTimeout(15_000L) { delayedDone.await() }
                assertTrue(
                    "Delayed pre-reprice commit must be blocked after cancel: $lateOutcome",
                    lateOutcome
                        is com.example.foodapp.domain.model.OrderCreateTransactionResult.Uncertain,
                )
                assertTrue(
                    "Orders/$orderId must remain absent on RTDB",
                    !readRtdbSnapshot(firebaseDb, "Orders/$orderId").exists(),
                )
                assertEquals(2, cartRepo.getCartSnapshot(owner).sumOf { it.quantity })

                sessionManager.signOut()
                menuKeeper.cancel()
                catKeeper.cancel()
                foodKeeper.cancel()
                settingsKeeper.cancel()
                offsetKeeper.cancel()
            } finally {
                runCatching { rtdbAdminPatch("Foods/food_001/priceVnd", "89000") }
                runCatching { rtdbAdminPatch("Orders/$orderId", null, method = "DELETE") }
                registeredUid?.let { uid ->
                    runCatching {
                        rtdbAdminPatch("OrderCancellations/$uid/$orderId", null, method = "DELETE")
                    }
                }
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task64_realRoomAndRtdbEmulator_historicalQuoteCommitsBeforeCancel_recoversDeductsOnceAndUnlocksNextOrder() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val userRepo = ep.userRepository()
            val sessionManager = ep.userSessionManager()
            val dbName = "task64_hist_${UUID.randomUUID()}.db"
            var roomDb =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val orderId = UUID.randomUUID().toString()
            val nextOrderId = UUID.randomUUID().toString()
            var registeredUid: String? = null
            try {
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
                val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
                val catKeeper = scope.launch { foodRepo.categoriesState.collect {} }
                val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
                val settingsKeeper = scope.launch { foodRepo.storeSettingsState.collect {} }
                val offsetKeeper = scope.launch { foodRepo.serverTimeOffsetMillis.collect {} }
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                    foodRepo.storeSettingsState.first {
                        it is DataStreamState.Success && it.data != null
                    }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }
                val food1 =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.first {
                        it.id == "food_001"
                    }

                sessionManager.signOut()
                val email = "task64_${UUID.randomUUID().toString().take(8)}@example.com"
                val reg =
                    sessionManager.register(
                        fullName = "Khách Task 6.4",
                        email = email,
                        phone = "0901234567",
                        password = "password123",
                    )
                assertTrue("Expected register Success, got $reg", reg is AuthResult.Success)
                val uid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                registeredUid = uid
                val owner = CartOwner.Account(uid)
                val addr =
                    UserAddress(
                        id = "addr_64",
                        recipientName = "Khách Task 6.4",
                        phone = "0901234567",
                        addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                        isDefault = true,
                    )
                assertTrue(userRepo.saveAddress(uid, addr) is AuthResult.Success)
                cartRepo.addItem(owner, food1, 2, "Ít cay")

                val realOrderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )

                val delayedRelease = kotlinx.coroutines.CompletableDeferred<Unit>()
                val delayedDone =
                    kotlinx.coroutines.CompletableDeferred<
                        com.example.foodapp.domain.model.OrderCreateTransactionResult
                    >()
                var submittingCalls = 0
                val faultWrapper =
                    object :
                        com.example.foodapp.domain.repository.OrderRepository by realOrderRepo {
                        override suspend fun updatePendingCheckoutState(
                            uid: String,
                            orderId: String,
                            newState: PendingCheckoutState,
                            lastErrorCode: String?,
                        ): com.example.foodapp.domain.model.PendingCheckoutStorageResult<Unit> {
                            if (
                                newState == PendingCheckoutState.SUBMITTING &&
                                    ++submittingCalls == 2
                            ) {
                                return com.example.foodapp.domain.model.PendingCheckoutStorageResult
                                    .StorageError(
                                        IllegalStateException("Injected 2nd SUBMITTING fault")
                                    )
                            }
                            return realOrderRepo.updatePendingCheckoutState(
                                uid,
                                orderId,
                                newState,
                                lastErrorCode,
                            )
                        }

                        override suspend fun submitOrderTransaction(
                            pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                        ): com.example.foodapp.domain.model.OrderCreateTransactionResult {
                            scope.launch {
                                delayedRelease.await()
                                delayedDone.complete(
                                    realOrderRepo.submitOrderTransaction(pendingCheckout)
                                )
                            }
                            return com.example.foodapp.domain.model.OrderCreateTransactionResult
                                .Uncertain(
                                    code = com.example.foodapp.domain.model.OrderErrorCode.TIMEOUT,
                                    detail = "Simulated delayed transport timeout",
                                )
                        }
                    }

                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = faultWrapper,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { orderId },
                        clockMillis = ::noonVietnamMillis,
                    )

                // 1. Place order for 2x 89k = 178k -> delayed timeout
                val first = coordinator.placeOrder(addr, "hist-real-1", null, "req-64-1")
                assertTrue(first is CheckoutSubmitOutcome.VerificationPending)

                // 2. Price changes 89k -> 91k, user confirms 182k, 2nd SUBMITTING fails
                rtdbAdminPatch("Foods/food_001/priceVnd", "91000")
                withTimeout(15_000L) {
                    foodRepo.foodsState.first {
                        it is DataStreamState.Success &&
                            it.data.any { f -> f.id == "food_001" && f.priceVnd == 91_000L }
                    }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                }
                val changed =
                    coordinator.recoverPendingCheckout(expectedOrderId = orderId)
                        as CheckoutSubmitOutcome.RecoveryQuoteChanged
                assertEquals(
                    CheckoutSubmitOutcome.RoomStorageError,
                    coordinator.recoverPendingCheckout(changed.newQuote, orderId),
                )

                // Add 1 extra unit (cart total = 3) before DB reopen & delayed 178k commit
                cartRepo.addItem(owner, food1.copy(priceVnd = 91_000L), 1, "Ít cay")
                assertEquals(3, cartRepo.getCartSnapshot(owner).sumOf { it.quantity })

                // 3. Reopen Room DB (simulating process death) so historical quote durability is
                //    proven purely from SQLite!
                roomDb.close()
                roomDb =
                    Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                        .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                        .build()
                val reopenedCartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val reopenedOrderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )
                val reopenedCoordinator =
                    CheckoutCoordinator(
                        orderRepository = reopenedOrderRepo,
                        cartRepository = reopenedCartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { nextOrderId },
                        clockMillis = ::noonVietnamMillis,
                    )

                // 4. Delayed 178k transaction commits on RTDB BEFORE cancel!
                delayedRelease.complete(Unit)
                val lateOutcome = withTimeout(15_000L) { delayedDone.await() }
                assertTrue(
                    "Delayed 178k transaction must commit on RTDB: $lateOutcome",
                    lateOutcome
                        is com.example.foodapp.domain.model.OrderCreateTransactionResult.Created,
                )

                // 5. Cancel detects historical 178k quote -> ActuallyConfirmed, deducts ONLY 2
                //    (preserving newly added 1), clears pending & history, and unlocks next order!
                val cancelRes = reopenedCoordinator.cancelUncreatedPendingCheckout(orderId)
                assertEquals(
                    com.example.foodapp.domain.usecase.CheckoutCancelOutcome.ActuallyConfirmed(
                        orderId
                    ),
                    cancelRes,
                )
                assertEquals(1, reopenedCartRepo.getCartSnapshot(owner).sumOf { it.quantity })
                val activeAfter =
                    (reopenedOrderRepo.getActivePendingCheckout(uid)
                            as
                            com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                        .value
                org.junit.Assert.assertNull(
                    "Active pending must be cleared after historical recovery",
                    activeAfter,
                )
                assertTrue(
                    "Snapshot history must be cleaned up after completion",
                    roomDb.pendingCheckoutDao().findSnapshotHistoryByOrderId(orderId, uid).isEmpty(),
                )

                // 6. Fresh subsequent order for remaining 1 item succeeds cleanly!
                val nextRes = reopenedCoordinator.placeOrder(addr, "hist-next-2", null, "req-64-2")
                assertTrue(
                    "Expected fresh subsequent order to succeed, got $nextRes",
                    nextRes is CheckoutSubmitOutcome.Success && nextRes.orderId == nextOrderId,
                )
                assertEquals(0, reopenedCartRepo.getCartSnapshot(owner).sumOf { it.quantity })

                sessionManager.signOut()
                menuKeeper.cancel()
                catKeeper.cancel()
                foodKeeper.cancel()
                settingsKeeper.cancel()
                offsetKeeper.cancel()
            } finally {
                runCatching { rtdbAdminPatch("Foods/food_001/priceVnd", "89000") }
                runCatching { rtdbAdminPatch("Orders/$orderId", null, method = "DELETE") }
                runCatching { rtdbAdminPatch("Orders/$nextOrderId", null, method = "DELETE") }
                registeredUid?.let { uid ->
                    runCatching {
                        rtdbAdminPatch("OrderCancellations/$uid/$orderId", null, method = "DELETE")
                    }
                    runCatching {
                        rtdbAdminPatch(
                            "OrderCancellations/$uid/$nextOrderId",
                            null,
                            method = "DELETE",
                        )
                    }
                }
                roomDb.close()
                appContext.deleteDatabase(dbName)
                scope.cancel()
            }
        }
}
