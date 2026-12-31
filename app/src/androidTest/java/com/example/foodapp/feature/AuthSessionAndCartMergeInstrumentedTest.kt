package com.example.foodapp.feature

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.navigation.RoleVerificationErrorScreen
import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.di.FirebaseModule
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.CartIsolationLockReadResult
import com.example.foodapp.domain.session.CartIsolationLockStore
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.SharedPrefsCartIsolationLockStore
import com.example.foodapp.domain.session.SharedPrefsSessionRevocationStore
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.ActiveGuestCartState
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.CartEstimateSummary
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.address.AddressBookScreen
import com.example.foodapp.feature.address.AddressBookUiState
import com.example.foodapp.feature.address.AddressContentState
import com.example.foodapp.feature.admin.AdminDashboardScreen
import com.example.foodapp.feature.auth.AuthFormUiState
import com.example.foodapp.feature.auth.LoginScreen
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartLineAvailability
import com.example.foodapp.feature.cart.CartLineUiModel
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.cart.CartScreen
import com.example.foodapp.feature.cart.CartScreenUiState
import com.example.foodapp.feature.cart.CartViewModel
import com.example.foodapp.feature.profile.ProfileScreen
import com.example.foodapp.feature.profile.ProfileUiState
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import dagger.hilt.android.EntryPointAccessors
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthSessionAndCartMergeInstrumentedTest {

    @get:Rule val composeTestRule = createComposeRule()

    @Test
    fun debugBuildConfig_configuresFirebaseAuthEmulatorPort() {
        assertTrue(BuildConfig.FIREBASE_AUTH_EMULATOR_PORT in 1..65535)
        assertTrue(BuildConfig.FIREBASE_EMULATOR_HOST.isNotBlank())
    }

    @Test
    fun realFirebaseAuthAndRtdbEmulator_fullLifecycleProfileAddressPasswordAndSecurityRules() =
        runBlocking {
            val appContext =
                InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            val entryPoint =
                EntryPointAccessors.fromApplication(
                    appContext,
                    CartFoundationDebugEntryPoint::class.java,
                )
            val database = entryPoint.firebaseDatabase()
            val db = entryPoint.appDatabase()
            val authRepo = entryPoint.authRepository()
            val userRepo = entryPoint.userRepository()
            val cartRepo = entryPoint.cartRepository()
            val sessionManager = entryPoint.userSessionManager()

            val suffix = UUID.randomUUID().toString().take(8)
            val customerAEmail = "t5_cust_a_$suffix@lovefood.test"
            val customerBEmail = "t5_cust_b_$suffix@lovefood.test"
            val adminEmail = "t5_admin_$suffix@lovefood.test"
            var uidA: String? = null
            var uidB: String? = null
            var adminUid: String? = null

            try {
                sessionManager.signOut()
                withContext(Dispatchers.IO) { db.clearAllTables() }

                // 1. Register Customer B first so we have a second UID to test cross-user isolation
                val regB =
                    sessionManager.register(
                        fullName = "Khách Hàng B",
                        email = customerBEmail,
                        phone = "0902222222",
                        password = "PasswordB1",
                    )
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), regB)
                uidB = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
                assertTrue(
                    userRepo.saveAddress(
                        uidB,
                        UserAddress(
                            id = "",
                            recipientName = "Khách B",
                            phone = "0902222222",
                            addressLine = "99 Võ Văn Tần, Quận 3",
                            isDefault = true,
                        ),
                    ) is AuthResult.Success
                )
                sessionManager.signOut()

                // 2. Register Customer A -> default CUSTOMER role + Users/{uidA} created
                val regA =
                    sessionManager.register(
                        fullName = "Nguyễn Khách A",
                        email = customerAEmail,
                        phone = "0901111111",
                        password = "PasswordA1",
                    )
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), regA)
                val stateA = sessionManager.sessionState.value as UserSessionState.Customer
                uidA = stateA.user.uid
                assertFalse(stateA.isProfileSyncPending)
                val storedProfileA = (userRepo.getUserProfile(uidA) as AuthResult.Success).data
                assertNotNull(storedProfileA)
                assertEquals("Nguyễn Khách A", storedProfileA?.fullName)
                assertEquals("0901111111", storedProfileA?.phone)

                // Update profile preserving createdAt
                val updatedProfile =
                    (userRepo.updateUserProfile(uidA, "Nguyễn A Đã Sửa", "0909888777")
                            as AuthResult.Success)
                        .data
                assertEquals("Nguyễn A Đã Sửa", updatedProfile.fullName)
                assertEquals(storedProfileA?.createdAt, updatedProfile.createdAt)

                // 3. Address CRUD + atomic default switching on real RTDB Emulator
                val addr1 =
                    (userRepo.saveAddress(
                            uidA,
                            UserAddress(
                                id = "",
                                recipientName = "Nguyễn A",
                                phone = "0909888777",
                                addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                                note = "Gọi trước",
                                isDefault = true,
                            ),
                        ) as AuthResult.Success)
                        .data
                val addr2 =
                    (userRepo.saveAddress(
                            uidA,
                            UserAddress(
                                id = "",
                                recipientName = "Văn Phòng A",
                                phone = "0909888777",
                                addressLine = "200 Điện Biên Phủ, Bình Thạnh",
                                isDefault = false,
                            ),
                        ) as AuthResult.Success)
                        .data
                assertEquals(AuthResult.Success(Unit), userRepo.setDefaultAddress(uidA, addr2.id))
                val observedAddresses =
                    withTimeout(10_000L) {
                        userRepo.observeAddresses(uidA).first {
                            it is com.example.foodapp.domain.model.DataStreamState.Success &&
                                it.data.size == 2 &&
                                it.data.firstOrNull { a -> a.id == addr2.id }?.isDefault == true
                        }
                    }
                        as com.example.foodapp.domain.model.DataStreamState.Success
                assertEquals(1, observedAddresses.data.count { it.isDefault })
                assertEquals(addr2.id, observedAddresses.data.first { it.isDefault }.id)

                // Delete default -> addr1 promoted automatically
                assertEquals(AuthResult.Success(Unit), userRepo.deleteAddress(uidA, addr2.id))
                val afterDelete =
                    withTimeout(10_000L) {
                        userRepo.observeAddresses(uidA).first {
                            it is com.example.foodapp.domain.model.DataStreamState.Success &&
                                it.data.size == 1 &&
                                it.data.single().isDefault
                        }
                    }
                        as com.example.foodapp.domain.model.DataStreamState.Success
                assertEquals(addr1.id, afterDelete.data.single().id)

                // 4. TC19 & TC02: Real RTDB Security Rules reject privilege escalation & cross-user
                // access
                val selfPromoteErr = writeDirectlyExpectingError(database, "Roles/$uidA", "ADMIN")
                assertEquals(DatabaseError.PERMISSION_DENIED, selfPromoteErr?.code)

                val adminWriteFoodErr =
                    writeDirectlyExpectingError(database, "Foods/food_001/priceVnd", 1000)
                assertEquals(DatabaseError.PERMISSION_DENIED, adminWriteFoodErr?.code)

                assertEquals(
                    AuthResult.Error(AuthError.PermissionDenied),
                    userRepo.getUserProfile(uidB),
                )
                assertEquals(
                    AuthResult.Error(AuthError.PermissionDenied),
                    userRepo.saveAddress(
                        uidB,
                        UserAddress(
                            id = "",
                            recipientName = "Hacker",
                            phone = "0900000000",
                            addressLine = "Địa chỉ trái phép",
                            isDefault = true,
                        ),
                    ),
                )

                // 5. Password change & reset email on real Auth Emulator
                assertEquals(
                    AuthResult.Success(Unit),
                    authRepo.changePassword("PasswordA1", "PasswordA2"),
                )
                sessionManager.signOut()
                assertEquals(
                    AuthResult.Error(AuthError.InvalidCredentials),
                    sessionManager.signIn(customerAEmail, "PasswordA1"),
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.signIn(customerAEmail, "PasswordA2"),
                )
                assertEquals(
                    AuthResult.Success(Unit),
                    authRepo.sendPasswordResetEmail(customerAEmail),
                )
                sessionManager.signOut()

                // 6. TC01: Admin account (promoted via Emulator admin REST) enters Admin & NEVER
                // merges guest cart
                val regAdmin =
                    sessionManager.register(
                        fullName = "Quản Trị Viên",
                        email = adminEmail,
                        phone = "",
                        password = "AdminPass1",
                    )
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), regAdmin)
                adminUid = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
                sessionManager.signOut()

                // Grant ADMIN role server-side via Emulator admin REST (Bearer owner)
                rtdbAdminPut("/Roles/$adminUid", "\"ADMIN\"")

                val guestBeforeAdmin =
                    (cartRepo.startNewGuestSession(clearPreviousItems = true)
                            as CartOperationResult.Success)
                        .value
                cartRepo.addItem(guestBeforeAdmin, sampleFood("food_001", 89_000L), 2)

                val adminSignIn = sessionManager.signIn(adminEmail, "AdminPass1")
                assertEquals(AuthResult.Success(UserRole.ADMIN), adminSignIn)
                assertTrue(sessionManager.sessionState.value is UserSessionState.Admin)
                assertTrue(cartRepo.getCartSnapshot(CartOwner.Account(adminUid)).isEmpty())
                assertEquals(1, cartRepo.getCartSnapshot(guestBeforeAdmin).size)
            } finally {
                runCatching { sessionManager.signOut() }
                runCatching { withContext(Dispatchers.IO) { db.clearAllTables() } }
                uidA?.let {
                    runCatching { rtdbAdminDelete("/Users/$it") }
                    runCatching { rtdbAdminDelete("/Addresses/$it") }
                    runCatching { rtdbAdminDelete("/Roles/$it") }
                }
                uidB?.let {
                    runCatching { rtdbAdminDelete("/Users/$it") }
                    runCatching { rtdbAdminDelete("/Addresses/$it") }
                    runCatching { rtdbAdminDelete("/Roles/$it") }
                }
                adminUid?.let {
                    runCatching { rtdbAdminDelete("/Users/$it") }
                    runCatching { rtdbAdminDelete("/Roles/$it") }
                }
            }
        }

    @Test
    fun realRoomSqliteAndAuthEmulator_tc17_tc27_multiAccountCartIsolationAndPriceConflictMerge() =
        runBlocking {
            val appContext =
                InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            val entryPoint =
                EntryPointAccessors.fromApplication(
                    appContext,
                    CartFoundationDebugEntryPoint::class.java,
                )
            val db = entryPoint.appDatabase()
            val cartRepo = entryPoint.cartRepository()
            val sessionManager = entryPoint.userSessionManager()

            val suffix = UUID.randomUUID().toString().take(8)
            val emailA = "t5_cart_a_$suffix@lovefood.test"
            val emailB = "t5_cart_b_$suffix@lovefood.test"
            var uidA: String? = null
            var uidB: String? = null

            try {
                sessionManager.signOut()
                withContext(Dispatchers.IO) { db.clearAllTables() }

                val pizza89 = sampleFood("food_001", 89_000L, "Pizza Margherita")
                val pizza95 = sampleFood("food_001", 95_000L, "Pizza Margherita")
                val burger = sampleFood("food_002", 59_000L, "Burger Bò")

                // Pre-register A & B then return to Guest
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.register("Khách A", emailA, "", "PassA123"),
                )
                uidA = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
                sessionManager.signOut()

                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.register("Khách B", emailB, "", "PassB123"),
                )
                uidB = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
                sessionManager.signOut()

                // Guest adds Pizza x 2 -> Login A -> atomic one-time merge into user:uidA
                val guest1 = cartRepo.getActiveGuestOwner()!!
                assertTrue(
                    cartRepo.addItem(guest1, pizza89, 2, "Ít cay") is CartOperationResult.Success
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.signIn(emailA, "PassA123"),
                )
                val mergedState = sessionManager.sessionState.value as UserSessionState.Customer
                assertEquals(GuestCartMergeStatus.Merged(1, 2), mergedState.mergeStatus)
                assertNotNull(db.cartDao().findGuestMergeReceipt(guest1.sessionId))
                assertTrue(cartRepo.getCartSnapshot(guest1).isEmpty())

                // Customer A adds Burger x 1 -> Logout -> fresh Guest -> Login B -> isolated!
                assertTrue(
                    cartRepo.addItem(CartOwner.Account(uidA), burger, 1)
                        is CartOperationResult.Success
                )
                sessionManager.signOut()
                val guest2 = cartRepo.getActiveGuestOwner()!!
                assertNotEquals(guest1.sessionId, guest2.sessionId)
                assertTrue(cartRepo.getCartSnapshot(guest2).isEmpty())

                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.signIn(emailB, "PassB123"),
                )
                assertTrue(cartRepo.getCartSnapshot(CartOwner.Account(uidB)).isEmpty())
                sessionManager.signOut()

                // Guest adds Pizza at new price 95.000 (same note as A's 89.000 line) -> Login A ->
                // Price Conflict!
                val guest3 = cartRepo.getActiveGuestOwner()!!
                assertTrue(
                    cartRepo.addItem(guest3, pizza95, 3, "Ít cay") is CartOperationResult.Success
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    sessionManager.signIn(emailA, "PassA123"),
                )
                val conflictState = sessionManager.sessionState.value as UserSessionState.Customer
                val conflict = conflictState.mergeStatus as GuestCartMergeStatus.Conflict
                assertEquals(CartMergeConflictReason.PRICE_CONFLICT, conflict.reason)
                // Neither guest cart nor account cart lost data silently
                assertEquals(1, cartRepo.getCartSnapshot(guest3).size)
                assertEquals(
                    2,
                    cartRepo
                        .getCartSnapshot(CartOwner.Account(uidA))
                        .first { it.foodId == "food_001" }
                        .quantity,
                )

                // User confirms accepting new price -> merged cleanly to qty 5 @ 95.000 + Burger x
                // 1
                sessionManager.retryGuestCartMerge(acceptPriceChanges = true)
                val finalA = cartRepo.getCartSnapshot(CartOwner.Account(uidA))
                val pizzaLine = finalA.first { it.foodId == "food_001" }
                val burgerLine = finalA.first { it.foodId == "food_002" }
                assertEquals(5, pizzaLine.quantity)
                assertEquals(95_000L, pizzaLine.unitPriceVnd)
                assertEquals(1, burgerLine.quantity)
                assertTrue(cartRepo.getCartSnapshot(guest3).isEmpty())
            } finally {
                runCatching { sessionManager.signOut() }
                runCatching { withContext(Dispatchers.IO) { db.clearAllTables() } }
                uidA?.let {
                    runCatching { rtdbAdminDelete("/Users/$it") }
                    runCatching { rtdbAdminDelete("/Roles/$it") }
                }
                uidB?.let {
                    runCatching { rtdbAdminDelete("/Users/$it") }
                    runCatching { rtdbAdminDelete("/Roles/$it") }
                }
            }
        }

    @Test
    fun task51_p206_realRtdbEmulator_twoConcurrentClientsSameUid_maintainSingleDefaultAddress():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val entryPoint =
            EntryPointAccessors.fromApplication(
                appContext,
                CartFoundationDebugEntryPoint::class.java,
            )
        val database = entryPoint.firebaseDatabase()
        val db = entryPoint.appDatabase()
        val sessionManager = entryPoint.userSessionManager()

        // Two independent repository clients sharing the same authenticated UID
        val client1 = FirebaseUserRepositoryImpl(database)
        val client2 = FirebaseUserRepositoryImpl(database)

        val suffix = UUID.randomUUID().toString().take(8)
        val email = "t51_addr_$suffix@lovefood.test"
        var uid: String? = null

        try {
            ensureRtdbOnlineAndGuestReady(database, sessionManager)
            withContext(Dispatchers.IO) { db.clearAllTables() }

            val registerRes =
                sessionManager.register("Khách Địa Chỉ", email, "0901234567", "PassAddr1")
            assertAuthCustomerSuccess("task51_p206.register", registerRes, sessionManager, database)
            uid = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid

            val a =
                (client1.saveAddress(
                        uid,
                        UserAddress("", "Nhà A", "0901111111", "10 Lê Lợi, Q.1", "", true),
                    ) as AuthResult.Success)
                    .data
            val b =
                (client1.saveAddress(
                        uid,
                        UserAddress(
                            "",
                            "Văn phòng B",
                            "0902222222",
                            "20 Hai Bà Trưng, Q.1",
                            "",
                            false,
                        ),
                    ) as AuthResult.Success)
                    .data
            val c =
                (client2.saveAddress(
                        uid,
                        UserAddress("", "Nhà C", "0903333333", "30 Nguyễn Huệ, Q.1", "", false),
                    ) as AuthResult.Success)
                    .data

            // Concurrent setDefaultAddress from two clients on same UID (P2-06 race)
            val setResults =
                listOf(
                        async(Dispatchers.IO) { client1.setDefaultAddress(uid, b.id) },
                        async(Dispatchers.IO) { client2.setDefaultAddress(uid, c.id) },
                    )
                    .awaitAll()
            assertTrue(setResults.all { it is AuthResult.Success })

            val rawAfterSet = JSONObject(rtdbAdminGet("/Addresses/$uid"))
            val defaultIdAfterSet = rawAfterSet.getString("defaultAddressId")
            assertTrue(defaultIdAfterSet == b.id || defaultIdAfterSet == c.id)
            assertTrue(
                rawAfterSet
                    .keys()
                    .asSequence()
                    .filter { it != "defaultAddressId" }
                    .none { rawAfterSet.getJSONObject(it).has("isDefault") }
            )
            val observedAfterSet =
                withTimeout(5_000L) {
                    client1.observeAddresses(uid).first { state ->
                        state is DataStreamState.Success && state.data.size == 3
                    }
                }
                    as DataStreamState.Success
            assertEquals(1, observedAfterSet.data.count { it.isDefault })
            assertEquals(defaultIdAfterSet, observedAfterSet.data.first { it.isDefault }.id)

            // Concurrent save new default D + delete old A -> still strictly 1 default!
            val mixedResults =
                listOf(
                        async(Dispatchers.IO) {
                            client1.saveAddress(
                                uid,
                                UserAddress("", "Nhà D", "0904444444", "40 Pasteur, Q.1", "", true),
                            )
                        },
                        async(Dispatchers.IO) { client2.deleteAddress(uid, a.id) },
                    )
                    .awaitAll()
            assertTrue(mixedResults.all { it is AuthResult.Success })

            val rawAfterMixed = JSONObject(rtdbAdminGet("/Addresses/$uid"))
            val defaultIdAfterMixed = rawAfterMixed.getString("defaultAddressId")
            assertTrue(rawAfterMixed.has(defaultIdAfterMixed))
            assertTrue(
                rawAfterMixed
                    .keys()
                    .asSequence()
                    .filter { it != "defaultAddressId" }
                    .none { rawAfterMixed.getJSONObject(it).has("isDefault") }
            )
            val observedAfterMixed =
                withTimeout(5_000L) {
                    client1.observeAddresses(uid).first { state ->
                        state is DataStreamState.Success &&
                            state.data.size == 3 &&
                            state.data.none { it.id == a.id }
                    }
                }
                    as DataStreamState.Success
            assertEquals(1, observedAfterMixed.data.count { it.isDefault })
            assertEquals(defaultIdAfterMixed, observedAfterMixed.data.first { it.isDefault }.id)

            // Delete all remaining addresses -> node cleaned completely including
            // defaultAddressId
            val remainingIds =
                rawAfterMixed.keys().asSequence().filter { it != "defaultAddressId" }.toList()
            for (id in remainingIds) {
                assertEquals(AuthResult.Success(Unit), client1.deleteAddress(uid, id))
            }
            assertEquals("null", rtdbAdminGet("/Addresses/$uid").trim())
        } finally {
            runCatching { sessionManager.signOut() }
            runCatching { withContext(Dispatchers.IO) { db.clearAllTables() } }
            uid?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Addresses/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun task51_p205_realRtdbEmulator_adminRoleRevokedLiveAndCorrupted_revokesAdminImmediately():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val env = IsolatedFirebaseTestEnv(appContext, "t51role_$suffix")
        val db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sessionManager =
            UserSessionManager(
                env.authRepo,
                env.userRepo,
                CartRepositoryImpl(db, db.cartDao()),
                scope,
            )
        val adminEmail = "t51_admin_$suffix@lovefood.test"
        var adminUid: String? = null
        val revoked = CompletableDeferred<Unit>()
        val eventJob =
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                sessionManager.sessionEvents.first { it == SessionEvent.AdminRoleRevoked }
                revoked.complete(Unit)
            }
        try {
            ensureRtdbOnlineAndGuestReady(env.database, sessionManager)
            val regResult = sessionManager.register("Quản Trị T51", adminEmail, "", "AdminPass51")
            assertAuthCustomerSuccess("task51_p205", regResult, sessionManager, env.database)
            adminUid = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
            sessionManager.signOut()

            rtdbAdminPut("/Roles/$adminUid", "\"ADMIN\"")
            assertEquals(
                AuthResult.Success(UserRole.ADMIN),
                sessionManager.signIn(adminEmail, "AdminPass51"),
            )
            assertTrue(sessionManager.sessionState.value is UserSessionState.Admin)

            // Revoke ADMIN -> CUSTOMER on RTDB while app session is live
            rtdbAdminPut("/Roles/$adminUid", "\"CUSTOMER\"")
            withTimeout(10_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Customer }
            }
            withTimeout(5_000L) { revoked.await() }

            // Corrupt role to invalid schema -> fails closed to RoleVerificationFailed
            rtdbAdminPut("/Roles/$adminUid", "\"SUPER_ROOT\"")
            withTimeout(10_000L) {
                sessionManager.sessionState.first { it is UserSessionState.RoleVerificationFailed }
            }
            Unit
        } finally {
            eventJob.cancel()
            runCatching { sessionManager.signOut() }
            scope.cancel()
            env.close()
            db.close()
            adminUid?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun task52_p101_realRoomSqliteAndAuthEmulator_pendingGuestCartIsolationAcrossDbReopenAndRecovery():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val isolatedEnv = IsolatedFirebaseTestEnv(appContext, "t52_$suffix")
        val authRepo = isolatedEnv.authRepo
        val userRepo = isolatedEnv.userRepo
        val dbName = "task52_p101_isolation_$suffix.db"
        val emailA = "t52_a_$suffix@lovefood.test"
        val emailB = "t52_b_$suffix@lovefood.test"
        var uidA: String? = null
        var uidB: String? = null

        var db1: AppDatabase? = null
        var scope1: CoroutineScope? = null
        var db2: AppDatabase? = null
        var scope2: CoroutineScope? = null

        try {
            isolatedEnv.awaitReady()
            appContext.deleteDatabase(dbName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val cartRepo1 = CartRepositoryImpl(db1, db1.cartDao())
            scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager1 = UserSessionManager(authRepo, userRepo, cartRepo1, scope1)
            withTimeout(10_000L) {
                manager1.sessionState.first { it !is UserSessionState.Initializing }
            }

            // Register Account A and seed an existing line at 50_000 VND
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách A T52", emailA, "", "Pass52A1"),
            )
            uidA = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerA = CartOwner.Account(uidA)
            assertTrue(
                cartRepo1.addItem(
                    owner = ownerA,
                    food = sampleFood(id = "food_001", priceVnd = 50_000L),
                    quantity = 1,
                    note = "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            manager1.signOut()

            // Register Account B (empty cart) and sign out to Guest
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách B T52", emailB, "", "Pass52B1"),
            )
            uidB = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerB = CartOwner.Account(uidB)
            manager1.signOut()

            // Guest adds food_001 at 60_000 VND with PRIVATE_A note -> triggers PRICE_CONFLICT for
            // A
            val guestBeforeA =
                (cartRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                cartRepo1.addItem(
                    owner = guestBeforeA,
                    food = sampleFood(id = "food_001", priceVnd = 60_000L),
                    quantity = 2,
                    note = "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )

            // A signs in -> merge conflict detected, guest parked under A
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass52A1"))
            val customerAState1 = manager1.sessionState.value as UserSessionState.Customer
            val conflictA = customerAState1.mergeStatus as GuestCartMergeStatus.Conflict
            assertEquals(CartMergeConflictReason.PRICE_CONFLICT, conflictA.reason)

            // A signs out -> Guest MUST receive a brand new empty cart (zero leakage)
            manager1.signOut()
            val guestAfterLogout = cartRepo1.getActiveGuestOwner()
            assertNotNull(guestAfterLogout)
            assertNotEquals(guestBeforeA.sessionId, guestAfterLogout!!.sessionId)
            assertTrue(cartRepo1.getCartSnapshot(guestAfterLogout).isEmpty())

            // Simulate process death: close Room SQLite & destroy manager1, then reopen DB +
            // manager2
            scope1.cancel()
            db1.close()
            db1 = null
            scope1 = null

            db2 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val cartRepo2 = CartRepositoryImpl(db2, db2.cartDao())
            scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager2 = UserSessionManager(authRepo, userRepo, cartRepo2, scope2)
            withTimeout(10_000L) {
                manager2.sessionState.first { it !is UserSessionState.Initializing }
            }

            // B signs in after DB reopen -> CANNOT see, merge, or discard A's pending cart!
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailB, "Pass52B1"))
            val customerBState = manager2.sessionState.value as UserSessionState.Customer
            assertEquals(GuestCartMergeStatus.None, customerBState.mergeStatus)
            assertTrue(cartRepo2.getCartSnapshot(ownerB).isEmpty())
            // Calling discardPendingGuestCart() as B is a strict no-op on A's pending session
            manager2.discardPendingGuestCart()
            val pendingForA =
                (cartRepo2.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value
            assertEquals(listOf(guestBeforeA), pendingForA)
            manager2.signOut()

            // A signs back in -> sees its own pending conflict and resolves it EXACTLY ONCE
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass52A1"))
            val customerAState2 = manager2.sessionState.value as UserSessionState.Customer
            val recoveredConflict = customerAState2.mergeStatus as GuestCartMergeStatus.Conflict
            assertEquals(CartMergeConflictReason.PRICE_CONFLICT, recoveredConflict.reason)

            val resolvedResult = manager2.retryGuestCartMerge(acceptPriceChanges = true)
            assertTrue(resolvedResult is CartMergeResult.Merged)
            val aItemsAfterMerge = cartRepo2.getCartSnapshot(ownerA)
            assertEquals(1, aItemsAfterMerge.size)
            assertEquals(3, aItemsAfterMerge.first().quantity)
            assertEquals(60_000L, aItemsAfterMerge.first().unitPriceVnd)
            val pendingForAAfter =
                (cartRepo2.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value
            assertTrue(pendingForAAfter.isEmpty())

            // Re-login A -> idempotency receipt prevents duplicate merge
            manager2.signOut()
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass52A1"))
            val customerAState3 = manager2.sessionState.value as UserSessionState.Customer
            assertEquals(GuestCartMergeStatus.None, customerAState3.mergeStatus)
            assertEquals(3, cartRepo2.getCartSnapshot(ownerA).first().quantity)
            Unit
        } finally {
            runCatching { scope1?.cancel() }
            runCatching { db1?.close() }
            runCatching { scope2?.cancel() }
            runCatching { db2?.close() }
            isolatedEnv.close()
            runCatching { appContext.deleteDatabase(dbName) }
            uidA?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
            uidB?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun task53_p101_and_p201_realRoomSqlite_storageErrorRecoveryCrashJournalAndMultiPendingQueue():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val isolatedEnv = IsolatedFirebaseTestEnv(appContext, "t53_$suffix")
        val authRepo = isolatedEnv.authRepo
        val userRepo = isolatedEnv.userRepo
        val dbName = "task53_recovery_$suffix.db"
        val emailA = "t53_a_$suffix@lovefood.test"
        val emailB = "t53_b_$suffix@lovefood.test"
        var uidA: String? = null
        var uidB: String? = null

        val lockPrefsName = "task53_lock_$suffix"
        val lockStore = SharedPrefsCartIsolationLockStore(appContext, lockPrefsName)
        var db1: AppDatabase? = null
        var scope1: CoroutineScope? = null
        var db2: AppDatabase? = null
        var scope2: CoroutineScope? = null

        try {
            isolatedEnv.awaitReady()
            lockStore.clearPendingOwnerKey()
            appContext.deleteDatabase(dbName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo1 = CartRepositoryImpl(db1, db1.cartDao())
            var simulateStorageFailure = false
            val faultRepo =
                object : CartRepository by realRepo1 {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (simulateStorageFailure) {
                            return CartOperationResult.StorageError(
                                IllegalStateException("simulated room fault")
                            )
                        }
                        return realRepo1.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }

                    override suspend fun claimAndMergeGuestCartToAccount(
                        guestSessionId: String,
                        targetOwner: CartOwner.Account,
                        rejectOnPriceConflict: Boolean,
                    ): CartMergeResult {
                        if (simulateStorageFailure) {
                            return CartMergeResult.StorageError(
                                IllegalStateException("simulated room fault")
                            )
                        }
                        return realRepo1.claimAndMergeGuestCartToAccount(
                            guestSessionId,
                            targetOwner,
                            rejectOnPriceConflict,
                        )
                    }
                }
            scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager1 = UserSessionManager(authRepo, userRepo, faultRepo, scope1, lockStore)
            withTimeout(10_000L) {
                manager1.sessionState.first { it !is UserSessionState.Initializing }
            }

            // Register A & B
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách A T53", emailA, "", "Pass53A1"),
            )
            uidA = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerA = CartOwner.Account(uidA)
            assertTrue(
                realRepo1.addItem(
                    ownerA,
                    sampleFood(id = "food_001", priceVnd = 89_000L),
                    1,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            assertTrue(
                realRepo1.addItem(
                    ownerA,
                    sampleFood(id = "food_003", priceVnd = 40_000L),
                    95,
                    "LIMIT_99",
                ) is CartOperationResult.Success<*>
            )
            manager1.signOut()

            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách B T53", emailB, "", "Pass53B1"),
            )
            uidB = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerB = CartOwner.Account(uidB)
            manager1.signOut()

            // === Part 1 (P1-01): Prolonged full StorageError on signIn(A) + signOut + DB reopen
            // ===
            val gFault =
                (realRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo1.addItem(
                    gFault,
                    sampleFood(id = "food_001", priceVnd = 95_000L),
                    2,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )

            simulateStorageFailure = true
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass53A1"))
            assertTrue(
                (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                    is GuestCartMergeStatus.Failed
            )
            manager1.signOut()
            assertEquals(UserSessionState.Guest, manager1.sessionState.value)
            assertTrue(manager1.cartIsolationState.value is CartIsolationState.RecoveryRequired)
            assertEquals(ownerA.storageKey, lockStore.getPendingOwnerKey())

            // Reopen DB & recreate manager with SharedPrefs lockStore (real process restart
            // simulation)
            scope1.cancel()
            db1.close()
            db1 = null
            scope1 = null

            db2 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo2 = CartRepositoryImpl(db2, db2.cartDao())
            scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager2 = UserSessionManager(authRepo, userRepo, realRepo2, scope2, lockStore)
            withTimeout(10_000L) { manager2.sessionState.first { it == UserSessionState.Guest } }
            // Startup auto-recovered lockStore -> gFault durably parked for A, lock cleared, Guest
            // empty!
            assertEquals(CartIsolationState.Clear, manager2.cartIsolationState.value)
            assertNull(lockStore.getPendingOwnerKey())
            val cleanGuestAfterRecovery = realRepo2.getActiveGuestOwner()
            assertNotNull(cleanGuestAfterRecovery)
            assertNotEquals(gFault.sessionId, cleanGuestAfterRecovery!!.sessionId)
            assertTrue(realRepo2.getCartSnapshot(cleanGuestAfterRecovery).isEmpty())

            // B signs in -> empty cart, cannot see/discard gFault
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailB, "Pass53B1"))
            assertEquals(
                GuestCartMergeStatus.None,
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus,
            )
            assertTrue(realRepo2.getCartSnapshot(ownerB).isEmpty())
            manager2.discardPendingGuestCart()
            assertEquals(
                listOf(gFault),
                (realRepo2.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value,
            )
            manager2.signOut()

            // === Part 2 (P2-01): Multi-pending queue on real Room SQLite ===
            // gFault (G1) is already parked with PRICE_CONFLICT; now create G2 (SECOND_GUEST) & G3
            // (overflow 99)
            val g2 = (realRepo2.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo2.addItem(
                    g2,
                    sampleFood(id = "food_002", priceVnd = 59_000L),
                    1,
                    "SECOND_GUEST",
                ) is CartOperationResult.Success<*>
            )
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass53A1"))
            val conflictG1 =
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(gFault.sessionId, conflictG1.guestSessionId)
            manager2.signOut()

            val g3 = (realRepo2.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo2.addItem(
                    g3,
                    sampleFood(id = "food_003", priceVnd = 40_000L),
                    10,
                    "LIMIT_99",
                ) is CartOperationResult.Success<*>
            )
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass53A1"))
            assertEquals(
                listOf(gFault, g2, g3),
                (realRepo2.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value,
            )

            // Discard G1 -> G2 merges immediately (SECOND_GUEST in A) and G3 overflow is surfaced
            // (NEVER None!)
            manager2.discardPendingGuestCart()
            val afterDiscardG1 =
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(g3.sessionId, afterDiscardG1.guestSessionId)
            assertEquals(CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED, afterDiscardG1.reason)
            assertTrue(realRepo2.getCartSnapshot(ownerA).any { it.note == "SECOND_GUEST" })

            // Sign out & sign back in A -> SECOND_GUEST preserved & G3 still surfaced
            manager2.signOut()
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass53A1"))
            val afterRelogin =
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(g3.sessionId, afterRelogin.guestSessionId)

            // Discard G3 -> queue completely cleared -> None
            manager2.discardPendingGuestCart()
            assertEquals(
                GuestCartMergeStatus.None,
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus,
            )
            assertTrue(
                (realRepo2.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value
                    .isEmpty()
            )
            Unit
        } finally {
            runCatching { scope1?.cancel() }
            runCatching { db1?.close() }
            runCatching { scope2?.cancel() }
            runCatching { db2?.close() }
            runCatching { lockStore.clearPendingOwnerKey() }
            runCatching { appContext.deleteSharedPreferences(lockPrefsName) }
            isolatedEnv.close()
            runCatching { appContext.deleteDatabase(dbName) }
            uidA?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
            uidB?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun composeUi_roleVerificationError_rendersCleanlyInLandscapeAndFontScale15x() {
        var retryRoleClicked = false

        composeTestRule.setContent {
            FoodAppTheme {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.FontScale(1.5f) then
                        DeviceConfigurationOverride.ForcedSize(DpSize(720.dp, 360.dp))
                ) {
                    RoleVerificationErrorScreen(
                        email = "admin@lovefood.vn",
                        error = AuthError.NetworkError,
                        isBusy = false,
                        onRetry = { retryRoleClicked = true },
                        onSignOut = {},
                    )
                }
            }
        }
        composeTestRule
            .onNodeWithTag("role_error_retry_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(retryRoleClicked)
        composeTestRule
            .onNodeWithTag("role_error_sign_out_button")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun composeUi_loginScreen_rendersCleanlyInLandscapeAndFontScale15x() {
        var loginClicked = false

        composeTestRule.setContent {
            FoodAppTheme {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.FontScale(1.5f) then
                        DeviceConfigurationOverride.ForcedSize(DpSize(720.dp, 360.dp))
                ) {
                    LoginScreen(
                        uiState = AuthFormUiState(email = "khach@lovefood.vn"),
                        onBackClick = {},
                        onEmailChange = {},
                        onPasswordChange = {},
                        onSubmitLogin = { loginClicked = true },
                        onOpenRegister = {},
                        onOpenForgotPassword = {},
                    )
                }
            }
        }
        composeTestRule
            .onNodeWithTag("login_submit_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(loginClicked)
    }

    @Test
    fun composeUi_adminDashboardProfileAddressAndCartMergeConflict_renderAndHandleActions() {
        var acceptMergeClicked = false
        var stage by androidx.compose.runtime.mutableIntStateOf(0)
        val food = sampleFood("food_001", 89_000L)

        composeTestRule.setContent {
            FoodAppTheme {
                when (stage) {
                    0 ->
                        AdminDashboardScreen(
                            adminSession =
                                UserSessionState.Admin(
                                    user = AuthUser("admin_1", "admin@lovefood.vn", "Admin")
                                ),
                            isActionInProgress = false,
                            onOpenChangePassword = {},
                            onSignOut = {},
                        )
                    1 ->
                        ProfileScreen(
                            uiState = ProfileUiState(isGuest = true),
                            onBackClick = {},
                            onOpenLogin = {},
                            onOpenRegister = {},
                            onOpenAddresses = {},
                            onOpenChangePassword = {},
                            onFullNameChange = {},
                            onPhoneChange = {},
                            onSaveProfile = {},
                            onRetryProfileSync = {},
                            onRetryLoadProfile = {},
                            onRequestSignOut = {},
                            onDismissSignOut = {},
                            onConfirmSignOut = {},
                        )
                    2 ->
                        AddressBookScreen(
                            uiState =
                                AddressBookUiState(
                                    contentState =
                                        AddressContentState.Content(
                                            listOf(
                                                UserAddress(
                                                    id = "addr_1",
                                                    recipientName = "Nguyễn A",
                                                    phone = "0901234567",
                                                    addressLine = "125 Nguyễn Thị Minh Khai, Q.1",
                                                    isDefault = true,
                                                )
                                            )
                                        )
                                ),
                            onBackClick = {},
                            onRetryLoad = {},
                            onAddClick = {},
                            onEditClick = {},
                            onSetDefaultClick = {},
                            onRequestDelete = {},
                            onEditorRecipientChange = {},
                            onEditorPhoneChange = {},
                            onEditorLineChange = {},
                            onEditorNoteChange = {},
                            onEditorDefaultChange = {},
                            onDismissEditor = {},
                            onSaveEditor = {},
                            onDismissDelete = {},
                            onConfirmDelete = {},
                        )
                    else ->
                        CartScreen(
                            uiState =
                                CartScreenUiState(
                                    contentState =
                                        CartContentState.Content(
                                            activeOwner = CartOwner.Account("uid_a"),
                                            items =
                                                listOf(
                                                    CartLineUiModel(
                                                        cartItemId = 1L,
                                                        foodId = food.id,
                                                        foodName = food.name,
                                                        imagePath = food.imagePath,
                                                        storedUnitPriceVnd = food.priceVnd,
                                                        quantity = 2,
                                                        note = "",
                                                        savedLineTotalVnd = 178_000L,
                                                        liveLineTotalVnd = null,
                                                        availability =
                                                            CartLineAvailability.Available(food),
                                                        isBusy = false,
                                                    )
                                                ),
                                            estimate =
                                                CartEstimateSummary(
                                                    lineCount = 1,
                                                    totalQuantity = 2,
                                                    savedSubtotalVnd = 178_000L,
                                                    liveSubtotalVnd = 178_000L,
                                                    hasPriceDifference = false,
                                                    shippingStatus =
                                                        CartShippingEstimateStatus.VERIFIED,
                                                    shippingFeeVnd = 0L,
                                                    estimatedTotalVnd = 178_000L,
                                                    freeShippingThresholdVnd = 150_000L,
                                                    amountToFreeShippingVnd = 0L,
                                                    minimumOrderVnd = 30_000L,
                                                    amountToMinimumOrderVnd = 0L,
                                                    isFreeShippingApplied = true,
                                                    hasOverflow = false,
                                                ),
                                        ),
                                    totalBadgeQuantity = 2,
                                    menuSyncState = MenuSyncState.Verified(1L),
                                    storeSettingsState = StoreSettingsUiState.Empty,
                                    isGuestSession = false,
                                    guestCartMergeStatus =
                                        GuestCartMergeStatus.Conflict(
                                            reason = CartMergeConflictReason.PRICE_CONFLICT,
                                            guestSessionId = "sess_conflict",
                                        ),
                                ),
                            onBackClick = {},
                            onBackToMenu = {},
                            onIncrementQuantity = {},
                            onDecrementQuantity = {},
                            onRemoveItem = {},
                            onEditNoteClick = {},
                            onDraftNoteChange = {},
                            onSaveNote = {},
                            onConfirmUpdatePrice = {},
                            onRequestClearAll = {},
                            onConfirmClearAll = {},
                            onDismissDialog = {},
                            onDismissMessage = {},
                            onRetryCartRead = {},
                            onRetryMenuSync = {},
                            onRetryStoreSettings = {},
                            onRetryGuestCartMerge = { accept ->
                                if (accept) acceptMergeClicked = true
                            },
                        )
                }
            }
        }

        composeTestRule.onNodeWithTag("admin_dashboard_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("admin_sign_out_button").performScrollTo().assertIsDisplayed()

        composeTestRule.runOnIdle { stage = 1 }
        composeTestRule.onNodeWithTag("profile_guest_card").assertIsDisplayed()

        composeTestRule.runOnIdle { stage = 2 }
        composeTestRule.onNodeWithTag("address_default_badge_addr_1").assertIsDisplayed()

        composeTestRule.runOnIdle { stage = 3 }
        composeTestRule.onNodeWithTag("cart_merge_conflict_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_accept_price_button").performClick()
        assertTrue(acceptMergeClicked)
    }

    @Test
    fun task54_p101_p201_p301_realRoomSqliteAndAuthEmulator_pendingReadFailureExplicitDiscardAndLockStore():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val isolatedEnv = IsolatedFirebaseTestEnv(appContext, "t54_$suffix")
        val authRepo = isolatedEnv.authRepo
        val userRepo = isolatedEnv.userRepo
        val dbName = "task54_recovery_$suffix.db"
        val lockPrefsName = "task54_lock_$suffix"
        val emailA = "t54_a_$suffix@lovefood.test"
        val emailB = "t54_b_$suffix@lovefood.test"
        var uidA: String? = null
        var uidB: String? = null

        val lockStore = SharedPrefsCartIsolationLockStore(appContext, lockPrefsName)
        var db1: AppDatabase? = null
        var scope1: CoroutineScope? = null
        var db2: AppDatabase? = null
        var scope2: CoroutineScope? = null

        try {
            isolatedEnv.awaitReady()
            assertTrue(lockStore.clearPendingOwnerKey())
            appContext.deleteDatabase(dbName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo1 = CartRepositoryImpl(db1, db1.cartDao())
            var failPendingReads = false
            var failAllWrites = false
            val faultRepo =
                object : CartRepository by realRepo1 {
                    override suspend fun getPendingGuestOwnersForAccount(
                        targetOwner: CartOwner.Account
                    ): CartOperationResult<List<CartOwner.Guest>> {
                        if (failPendingReads) {
                            return CartOperationResult.StorageError(
                                IllegalStateException("simulated pending read fault")
                            )
                        }
                        return realRepo1.getPendingGuestOwnersForAccount(targetOwner)
                    }

                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (failAllWrites) {
                            return CartOperationResult.StorageError(
                                IllegalStateException("simulated park fault")
                            )
                        }
                        return realRepo1.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }

                    override suspend fun claimAndMergeGuestCartToAccount(
                        guestSessionId: String,
                        targetOwner: CartOwner.Account,
                        rejectOnPriceConflict: Boolean,
                    ): CartMergeResult {
                        if (failAllWrites) {
                            return CartMergeResult.StorageError(
                                IllegalStateException("simulated merge fault")
                            )
                        }
                        return realRepo1.claimAndMergeGuestCartToAccount(
                            guestSessionId,
                            targetOwner,
                            rejectOnPriceConflict,
                        )
                    }
                }
            scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager1 = UserSessionManager(authRepo, userRepo, faultRepo, scope1, lockStore)
            withTimeout(10_000L) {
                manager1.sessionState.first { it !is UserSessionState.Initializing }
            }

            // Register A (with food_001 @ 89k) & B (empty)
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách A T54", emailA, "", "Pass54A1"),
            )
            uidA = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerA = CartOwner.Account(uidA)
            assertTrue(
                realRepo1.addItem(
                    ownerA,
                    sampleFood(id = "food_001", priceVnd = 89_000L),
                    1,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            manager1.signOut()

            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách B T54", emailB, "", "Pass54B1"),
            )
            uidB = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerB = CartOwner.Account(uidB)
            manager1.signOut()

            // Create parked conflict G1 under A
            val g1 = (realRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo1.addItem(
                    g1,
                    sampleFood(id = "food_001", priceVnd = 95_000L),
                    2,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass54A1"))
            assertTrue(
                (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                    is GuestCartMergeStatus.Conflict
            )
            manager1.signOut()

            // Guest G2 adds SECOND_GUEST; pending read fails on signIn(A)
            val g2 = (realRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertNotEquals(g1.sessionId, g2.sessionId)
            assertTrue(
                realRepo1.addItem(
                    g2,
                    sampleFood(id = "food_002", priceVnd = 45_000L),
                    1,
                    "SECOND_GUEST",
                ) is CartOperationResult.Success<*>
            )

            failPendingReads = true
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass54A1"))
            val failedA =
                (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Failed
            assertEquals("", failedA.guestSessionId)

            // P2-01: Unknown-ID discard MUST return InvalidInput and preserve BOTH G1 and G2
            failPendingReads = false
            assertTrue(manager1.discardPendingGuestCart() is CartOperationResult.InvalidInput)
            val pendingAfterUnknownDiscard =
                (realRepo1.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                    .value
            assertEquals(
                setOf(g1.sessionId, g2.sessionId),
                pendingAfterUnknownDiscard.map { it.sessionId }.toSet(),
            )
            assertFalse(realRepo1.getCartSnapshot(ownerA).any { it.note == "SECOND_GUEST" })

            // P1-01: Direct switch A -> B MUST NOT leak G2 to B
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailB, "Pass54B1"))
            assertTrue(realRepo1.getCartSnapshot(ownerB).isEmpty())

            // Reopen Room SQLite after Auth sign-out -> Guest is clean, A recovers G1 & G2
            authRepo.signOut()
            scope1.cancel()
            db1.close()
            db1 = null
            scope1 = null

            db2 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo2 = CartRepositoryImpl(db2, db2.cartDao())
            scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager2 = UserSessionManager(authRepo, userRepo, realRepo2, scope2, lockStore)
            withTimeout(10_000L) {
                manager2.sessionState.first { it !is UserSessionState.Initializing }
            }
            assertEquals(UserSessionState.Guest, manager2.sessionState.value)
            val activeGuest = realRepo2.getActiveGuestOwner()
            assertTrue(activeGuest == null || realRepo2.getCartSnapshot(activeGuest).isEmpty())

            // A signs in -> G1 hits conflict; explicit discard(g1) drops ONLY G1 and merges G2
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass54A1"))
            val conflictA =
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(g1.sessionId, conflictA.guestSessionId)
            assertTrue(
                manager2.discardPendingGuestCart(g1.sessionId) is CartOperationResult.Success
            )
            assertEquals(
                GuestCartMergeStatus.Merged(mergedLineCount = 1, mergedTotalQuantity = 1),
                (manager2.sessionState.value as UserSessionState.Customer).mergeStatus,
            )
            val aItems = realRepo2.getCartSnapshot(ownerA)
            assertTrue(aItems.any { it.note == "SECOND_GUEST" && it.quantity == 1 })
            assertEquals(1, aItems.first { it.note == "PRIVATE_A" }.quantity)

            // P3-01: SharedPrefsCartIsolationLockStore returns true on real set/clear
            assertTrue(lockStore.setPendingOwnerKey("user:$uidA"))
            assertEquals("user:$uidA", lockStore.getPendingOwnerKey())
            assertTrue(lockStore.clearPendingOwnerKey())
            assertNull(lockStore.getPendingOwnerKey())
            Unit
        } finally {
            runCatching { scope1?.cancel() }
            runCatching { db1?.close() }
            runCatching { scope2?.cancel() }
            runCatching { db2?.close() }
            runCatching { lockStore.clearPendingOwnerKey() }
            isolatedEnv.close()
            runCatching { appContext.deleteDatabase(dbName) }
            runCatching { appContext.deleteSharedPreferences(lockPrefsName) }
            uidA?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
            uidB?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun task54_composeCartScreen_hidesDiscardWhenSessionIdBlank_andPassesExplicitIdWhenKnown() {
        var mergeStatus by
            mutableStateOf<GuestCartMergeStatus>(GuestCartMergeStatus.Failed(guestSessionId = ""))
        var discardedSessionId: String? = null
        var retryClicked = false

        val food = sampleFood(id = "food_001", priceVnd = 89_000L)
        val baseState =
            CartScreenUiState(
                contentState =
                    CartContentState.Content(
                        activeOwner = CartOwner.Account("uid_a"),
                        items =
                            listOf(
                                CartLineUiModel(
                                    cartItemId = 1L,
                                    foodId = food.id,
                                    foodName = food.name,
                                    imagePath = food.imagePath,
                                    storedUnitPriceVnd = food.priceVnd,
                                    quantity = 1,
                                    note = "",
                                    savedLineTotalVnd = 89_000L,
                                    liveLineTotalVnd = null,
                                    availability = CartLineAvailability.Available(food),
                                    isBusy = false,
                                )
                            ),
                        estimate =
                            CartEstimateSummary(
                                lineCount = 1,
                                totalQuantity = 1,
                                savedSubtotalVnd = 89_000L,
                                liveSubtotalVnd = 89_000L,
                                hasPriceDifference = false,
                                shippingStatus = CartShippingEstimateStatus.VERIFIED,
                                shippingFeeVnd = 0L,
                                estimatedTotalVnd = 89_000L,
                                freeShippingThresholdVnd = 150_000L,
                                amountToFreeShippingVnd = 61_000L,
                                minimumOrderVnd = 30_000L,
                                amountToMinimumOrderVnd = 0L,
                                isFreeShippingApplied = false,
                                hasOverflow = false,
                            ),
                    ),
                totalBadgeQuantity = 1,
                menuSyncState = MenuSyncState.Verified(1L),
                storeSettingsState = StoreSettingsUiState.Empty,
                isGuestSession = false,
            )

        composeTestRule.setContent {
            FoodAppTheme {
                CartScreen(
                    uiState = baseState.copy(guestCartMergeStatus = mergeStatus),
                    onBackClick = {},
                    onBackToMenu = {},
                    onIncrementQuantity = {},
                    onDecrementQuantity = {},
                    onRemoveItem = {},
                    onEditNoteClick = {},
                    onDraftNoteChange = {},
                    onSaveNote = {},
                    onConfirmUpdatePrice = {},
                    onRequestClearAll = {},
                    onConfirmClearAll = {},
                    onDismissDialog = {},
                    onDismissMessage = {},
                    onRetryCartRead = {},
                    onRetryMenuSync = {},
                    onRetryStoreSettings = {},
                    onRetryGuestCartMerge = { retryClicked = true },
                    onDiscardPendingGuestCart = { id -> discardedSessionId = id },
                )
            }
        }

        // Unknown target session ID ("") -> ONLY Retry is visible; Discard button MUST NOT exist
        composeTestRule.onNodeWithTag("cart_merge_failed_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_retry_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_discard_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("cart_merge_retry_button").performClick()
        assertTrue(retryClicked)

        // Known target session ID -> Discard button appears and forwards exact guestSessionId
        composeTestRule.runOnIdle {
            mergeStatus = GuestCartMergeStatus.Failed(guestSessionId = "guest_exact_54")
        }
        composeTestRule.onNodeWithTag("cart_merge_discard_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_discard_button").performClick()
        assertEquals("guest_exact_54", discardedSessionId)

        // Conflict with explicit session ID -> Discard forwards exact conflict guestSessionId
        composeTestRule.runOnIdle {
            discardedSessionId = null
            mergeStatus =
                GuestCartMergeStatus.Conflict(
                    reason = CartMergeConflictReason.PRICE_CONFLICT,
                    guestSessionId = "guest_conflict_54",
                )
        }
        composeTestRule.onNodeWithTag("cart_merge_conflict_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_discard_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_merge_discard_button").performClick()
        assertEquals("guest_conflict_54", discardedSessionId)
    }

    @Test
    fun task55_p101_p201_p301_realRoomSqlite_preSignOutIsolationAtomicDiscardGuardAndCorruptedPrefs():
        Unit = runBlocking {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val isolatedEnv = IsolatedFirebaseTestEnv(appContext, "t55_$suffix")
        val authRepo = isolatedEnv.authRepo
        val userRepo = isolatedEnv.userRepo
        val dbName = "task55_isolation_$suffix.db"
        val prefsName = "task55_lock_$suffix"
        val emailA = "t55_a_$suffix@lovefood.test"
        val emailB = "t55_b_$suffix@lovefood.test"
        var uidA: String? = null
        var uidB: String? = null

        var db1: AppDatabase? = null
        var db2: AppDatabase? = null
        var scope1: CoroutineScope? = null
        var scope2: CoroutineScope? = null
        var scope3: CoroutineScope? = null

        try {
            isolatedEnv.awaitReady()
            appContext.deleteDatabase(dbName)
            appContext.deleteSharedPreferences(prefsName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo1 = CartRepositoryImpl(db1, db1.cartDao())
            var failWrites = false
            var pausePendingOwner: CartOwner.Account? = null
            var pendingPaused = CompletableDeferred<Unit>()
            var pendingResume = CompletableDeferred<Unit>()
            val cartWrapper =
                object : CartRepository by realRepo1 {
                    override suspend fun claimAndMergeGuestCartToAccount(
                        guestSessionId: String,
                        targetOwner: CartOwner.Account,
                        rejectOnPriceConflict: Boolean,
                    ): CartMergeResult =
                        if (failWrites) {
                            CartMergeResult.StorageError(IllegalStateException("claim fault"))
                        } else {
                            realRepo1.claimAndMergeGuestCartToAccount(
                                guestSessionId,
                                targetOwner,
                                rejectOnPriceConflict,
                            )
                        }

                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> =
                        if (failWrites) {
                            CartOperationResult.StorageError(IllegalStateException("park fault"))
                        } else {
                            realRepo1.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
                        }

                    override suspend fun getPendingGuestOwnersForAccount(
                        targetOwner: CartOwner.Account
                    ): CartOperationResult<List<CartOwner.Guest>> {
                        if (pausePendingOwner == targetOwner) {
                            pendingPaused.complete(Unit)
                            pendingResume.await()
                        }
                        return realRepo1.getPendingGuestOwnersForAccount(targetOwner)
                    }
                }

            var crashOnSignOut = false
            val signOutPaused = CompletableDeferred<Unit>()
            val signOutResume = CompletableDeferred<Unit>()
            val authWrapper =
                object : AuthRepository by authRepo {
                    override suspend fun signOut(): AuthResult<Unit> {
                        val res = authRepo.signOut()
                        if (crashOnSignOut) {
                            signOutPaused.complete(Unit)
                            signOutResume.await()
                        }
                        return res
                    }
                }
            val writeFailingLock =
                object : CartIsolationLockStore {
                    override fun getPendingOwnerKey(): String? = null

                    override fun setPendingOwnerKey(ownerKey: String): Boolean = false

                    override fun clearPendingOwnerKey(): Boolean = true
                }

            scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager1 =
                UserSessionManager(authWrapper, userRepo, cartWrapper, scope1, writeFailingLock)
            withTimeout(10_000L) {
                manager1.sessionState.first { it !is UserSessionState.Initializing }
            }

            // Register Account A & Account B on real Auth Emulator
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách A T55", emailA, "", "Pass55A1"),
            )
            uidA = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerA = CartOwner.Account(uidA)
            assertTrue(
                realRepo1.addItem(
                    ownerA,
                    sampleFood(id = "food_001", priceVnd = 79_000L),
                    1,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            manager1.signOut()

            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager1.register("Khách B T55", emailB, "", "Pass55B1"),
            )
            uidB = (manager1.sessionState.value as UserSessionState.Customer).user.uid
            val ownerB = CartOwner.Account(uidB)
            manager1.signOut()

            // === Part 1 (P2-01): Real Room SQLite transaction pre-commit guard + concurrent
            // signIn(B) while discard is paused ===
            val gConflict =
                (realRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo1.addItem(
                    gConflict,
                    sampleFood(id = "food_001", priceVnd = 89_000L),
                    2,
                    "PRIVATE_A",
                ) is CartOperationResult.Success<*>
            )
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass55A1"))
            val conflictA =
                (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(gConflict.sessionId, conflictA.guestSessionId)

            // Direct SQLite transaction pre-commit rollback check: flip false inside check -> 0
            // rows deleted
            var checks = 0
            val rollbackRes =
                realRepo1.discardPendingGuestSessionForAccount(
                    guestSessionId = gConflict.sessionId,
                    targetOwner = ownerA,
                    isWriteStillValid = {
                        checks++
                        checks <= 3
                    },
                )
            assertEquals(CartOperationResult.WriteAborted, rollbackRes)
            assertEquals(listOf("PRIVATE_A"), realRepo1.getCartSnapshot(gConflict).map { it.note })

            // Concurrent signIn(B) while manager1.discardPendingGuestCart is suspended on lookup
            val genA = manager1.currentSessionGeneration
            pausePendingOwner = ownerA
            val discardDeferred = async {
                manager1.discardPendingGuestCart(gConflict.sessionId, uidA, genA)
            }
            withTimeout(5_000L) { pendingPaused.await() }
            val loginBDeferred = async { manager1.signIn(emailB, "Pass55B1") }
            withTimeout(5_000L) {
                while (
                    authRepo.currentUser()?.uid != uidB || genA == manager1.currentSessionGeneration
                ) {
                    yield()
                }
            }
            pausePendingOwner = null
            pendingResume.complete(Unit)
            assertEquals(CartOperationResult.WriteAborted, discardDeferred.await())
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), loginBDeferred.await())
            assertEquals(listOf("PRIVATE_A"), realRepo1.getCartSnapshot(gConflict).map { it.note })
            assertTrue(realRepo1.getCartSnapshot(ownerB).isEmpty())
            manager1.signOut()

            // Discard gConflict cleanly as A to leave A ready for Part 2
            val reloginARes = manager1.signIn(emailA, "Pass55A1")
            assertAuthCustomerSuccess(
                "task55.part1_relogin_A",
                reloginARes,
                manager1,
                isolatedEnv.database,
            )
            assertTrue(
                manager1.discardPendingGuestCart(gConflict.sessionId) is CartOperationResult.Success
            )
            manager1.signOut()

            // === Part 2 (P1-01): Room recovers before signOut(), crash right after Auth signOut
            // ===
            val gCrash =
                (realRepo1.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo1.addItem(
                    gCrash,
                    sampleFood(id = "food_002", priceVnd = 55_000L),
                    2,
                    "CRASH_ISOLATED_A",
                ) is CartOperationResult.Success<*>
            )
            failWrites = true
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager1.signIn(emailA, "Pass55A1"))
            assertTrue(manager1.cartIsolationState.value is CartIsolationState.RecoveryRequired)

            // Room recovers BEFORE signOut(); simulate crash right after authRepo.signOut()
            failWrites = false
            crashOnSignOut = true
            val crashSignOutJob = scope1.async { manager1.signOut() }
            withTimeout(5_000L) { signOutPaused.await() }
            assertNull(authRepo.currentUser())
            scope1.cancel()
            crashSignOutJob.join()
            db1.close()
            db1 = null
            scope1 = null

            // Reopen Room SQLite file -> Guest active cart MUST be empty, B gets nothing, A
            // recovers once
            db2 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo2 = CartRepositoryImpl(db2, db2.cartDao())
            scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager2 =
                UserSessionManager(authRepo, userRepo, realRepo2, scope2, writeFailingLock)
            withTimeout(10_000L) { manager2.sessionState.first { it == UserSessionState.Guest } }
            val activeGuestReopened = realRepo2.getActiveGuestOwner()
            assertTrue(
                activeGuestReopened == null ||
                    realRepo2.getCartSnapshot(activeGuestReopened).isEmpty()
            )
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailB, "Pass55B1"))
            assertTrue(realRepo2.getCartSnapshot(ownerB).isEmpty())
            manager2.signOut()

            assertEquals(AuthResult.Success(UserRole.CUSTOMER), manager2.signIn(emailA, "Pass55A1"))
            val aItemsRecovered = realRepo2.getCartSnapshot(ownerA)
            assertTrue(aItemsRecovered.any { it.note == "CRASH_ISOLATED_A" && it.quantity == 2 })
            manager2.signOut()
            scope2.cancel()
            scope2 = null

            // === Part 3 (P3-01): Real Android SharedPreferences wrong type (Int=42) fails closed
            // without deleting evidence, then explicit quarantine reset recovers safely ===
            val realPrefs =
                appContext.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
            val realLockStore = SharedPrefsCartIsolationLockStore(appContext, prefsName)
            val gCorrupt =
                (realRepo2.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(
                realRepo2.addItem(
                    gCorrupt,
                    sampleFood(id = "food_003", priceVnd = 45_000L),
                    1,
                    "UNVERIFIED_ON_DISK",
                ) is CartOperationResult.Success<*>
            )
            assertTrue(realLockStore.setPendingOwnerKey("user:$uidA"))
            val lockKey = realPrefs.all.keys.single()
            assertTrue(realPrefs.edit().putInt(lockKey, 42).commit())
            assertTrue(realLockStore.readPendingOwnerKey() is CartIsolationLockReadResult.ReadError)

            scope3 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager3 = UserSessionManager(authRepo, userRepo, realRepo2, scope3, realLockStore)
            val cartUseCase3 =
                ObserveActiveGuestCartUseCase(
                    cartRepository = realRepo2,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = scope3,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = manager3,
                )
            withTimeout(10_000L) { manager3.sessionState.first { it == UserSessionState.Guest } }
            assertTrue(manager3.cartIsolationState.value is CartIsolationState.JournalReadError)
            assertEquals(42, realPrefs.all[lockKey])
            val blockedGuestState =
                withTimeout(5_000L) {
                    cartUseCase3.observeCartStateVerifiedOnStart().first {
                        it is ActiveGuestCartState.ReadError
                    }
                }
            assertEquals(0, blockedGuestState.badgeQuantity)

            // Explicit quarantine reset unlocks cleanly while preserving Account A's cart!
            assertTrue(manager3.resetUnreadableCartIsolationLock())
            assertEquals(CartIsolationState.Clear, manager3.cartIsolationState.value)
            assertEquals(CartIsolationLockReadResult.Missing, realLockStore.readPendingOwnerKey())
            val freshGuestAfterReset = realRepo2.getActiveGuestOwner()!!
            assertNotEquals(gCorrupt.sessionId, freshGuestAfterReset.sessionId)
            assertTrue(realRepo2.getCartSnapshot(freshGuestAfterReset).isEmpty())
            assertTrue(realRepo2.getCartSnapshot(ownerA).any { it.note == "CRASH_ISOLATED_A" })
            Unit
        } finally {
            runCatching { scope1?.cancel() }
            runCatching { db1?.close() }
            runCatching { scope2?.cancel() }
            runCatching { scope3?.cancel() }
            runCatching { db2?.close() }
            isolatedEnv.close()
            runCatching { appContext.deleteDatabase(dbName) }
            runCatching { appContext.deleteSharedPreferences(prefsName) }
            uidA?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
            uidB?.let {
                runCatching { rtdbAdminDelete("/Users/$it") }
                runCatching { rtdbAdminDelete("/Roles/$it") }
            }
        }
    }

    @Test
    fun task56_p301_composeCartRouteWithRealRoomAndRealPrefs_retryCancelFailureResetLandscapeAndRestart() {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val suffix = UUID.randomUUID().toString().take(8)
        val isolatedEnv = IsolatedFirebaseTestEnv(appContext, "t56_$suffix")
        val authRepo = isolatedEnv.authRepo
        val userRepo = isolatedEnv.userRepo
        val foodRepo =
            object : FoodRepository {
                override val categoriesState: StateFlow<DataStreamState<List<Category>>> =
                    MutableStateFlow(DataStreamState.Success(emptyList()))
                override val foodsState: StateFlow<DataStreamState<List<Food>>> =
                    MutableStateFlow(DataStreamState.Success(emptyList()))
                override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> =
                    MutableStateFlow(DataStreamState.Success(null))

                override fun retryCategories() {}

                override fun retryFoods() {}

                override fun retryStoreSettings() {}
            }

        val dbName = "task56_ui_recovery_$suffix.db"
        val prefsName = "task56_ui_lock_$suffix"
        val ownerA = CartOwner.Account("uid_t56_$suffix")

        var db1: AppDatabase? = null
        var db2: AppDatabase? = null
        var scope1: CoroutineScope? = null
        var scope2: CoroutineScope? = null

        try {
            runBlocking { isolatedEnv.awaitReady() }
            appContext.deleteDatabase(dbName)
            appContext.deleteSharedPreferences(prefsName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo1 = CartRepositoryImpl(db1, db1.cartDao())
            var failRotate = false
            val faultRepo =
                object : CartRepository by realRepo1 {
                    override suspend fun startNewGuestSession(
                        clearPreviousItems: Boolean
                    ): CartOperationResult<CartOwner.Guest> =
                        if (failRotate) {
                            CartOperationResult.StorageError(IllegalStateException("rotate failed"))
                        } else {
                            realRepo1.startNewGuestSession(clearPreviousItems)
                        }
                }

            val realPrefs =
                appContext.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
            val realLockStore = SharedPrefsCartIsolationLockStore(appContext, prefsName)

            lateinit var parkedSession: CartOwner.Guest
            lateinit var unverifiedActiveGuest: CartOwner.Guest
            lateinit var lockKey: String

            runBlocking {
                // Seed Account A cart + PENDING_MERGE cart + unverified ACTIVE guest cart
                assertTrue(
                    realRepo1.addItem(ownerA, sampleFood("food_001", 89_000L), 1, "ACCOUNT_A_SAFE")
                        is CartOperationResult.Success<*>
                )
                parkedSession =
                    (realRepo1.startNewGuestSession() as CartOperationResult.Success).value
                assertTrue(
                    realRepo1.addItem(
                        parkedSession,
                        sampleFood("food_002", 55_000L),
                        1,
                        "PARKED_A_SAFE",
                    ) is CartOperationResult.Success<*>
                )
                assertTrue(
                    realRepo1.parkActiveGuestSessionForAccount(ownerA, startFreshGuest = true)
                        is CartOperationResult.Success<*>
                )
                unverifiedActiveGuest = realRepo1.getActiveGuestOwner()!!
                assertTrue(
                    realRepo1.addItem(
                        unverifiedActiveGuest,
                        sampleFood("food_003", 45_000L),
                        2,
                        "UNVERIFIED_GUEST",
                    ) is CartOperationResult.Success<*>
                )
                // Corrupt real Android SharedPreferences journal entry to Int = 42
                assertTrue(realLockStore.setPendingOwnerKey(ownerA.storageKey))
                lockKey = realPrefs.all.keys.single()
                assertTrue(realPrefs.edit().putInt(lockKey, 42).commit())
            }

            scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager1 = UserSessionManager(authRepo, userRepo, faultRepo, scope1, realLockStore)
            runBlocking {
                withTimeout(10_000L) {
                    manager1.sessionState.first { it == UserSessionState.Guest }
                }
            }
            assertTrue(manager1.cartIsolationState.value is CartIsolationState.JournalReadError)

            val totalUseCase = CalculateCartTotalUseCase()
            val estimateUseCase = CalculateCartEstimateUseCase(totalUseCase)
            val cartObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = faultRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = scope1,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = manager1,
                )
            val cartViewModel = CartViewModel(faultRepo, foodRepo, cartObserver, estimateUseCase)
            val sessionViewModel = SessionViewModel(manager1)

            composeTestRule.setContent {
                FoodAppTheme {
                    DeviceConfigurationOverride(
                        DeviceConfigurationOverride.ForcedSize(DpSize(800.dp, 360.dp)) then
                            DeviceConfigurationOverride.FontScale(1.5f)
                    ) {
                        val recoveryState by
                            sessionViewModel.cartRecoveryUiState.collectAsStateWithLifecycle()
                        CartRoute(
                            onBackClick = {},
                            onBackToMenu = {},
                            cartIsolationState = recoveryState.isolationState,
                            isCartRecoveryInProgress = recoveryState.isInProgress,
                            cartRecoveryErrorResId = recoveryState.errorMessageResId,
                            onRetryCartIsolationRecovery =
                                sessionViewModel::retryCartIsolationRecovery,
                            onConfirmResetUnreadableCartLock =
                                sessionViewModel::resetUnreadableCartIsolationLock,
                            onDismissCartRecoveryError = sessionViewModel::dismissCartRecoveryError,
                            viewModel = cartViewModel,
                        )
                    }
                }
            }

            // 1. Recovery UI renders cleanly in landscape + fontScale 1.5x
            composeTestRule.waitUntil(timeoutMillis = 10_000L) {
                composeTestRule
                    .onAllNodesWithTag("cart_journal_recovery_view")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeTestRule
                .onNodeWithTag("cart_journal_retry_button")
                .performScrollTo()
                .assertIsDisplayed()
            composeTestRule
                .onNodeWithTag("cart_journal_create_new_button")
                .performScrollTo()
                .assertIsDisplayed()

            // 2. Tap "Thử lại" -> non-destructive! Shows retry-failed banner, preserves unverified
            // guest rows & corrupted journal evidence
            composeTestRule
                .onNodeWithTag("cart_journal_retry_button")
                .performScrollTo()
                .performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000L) {
                composeTestRule
                    .onAllNodesWithTag("cart_action_banner")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            assertEquals(42, realPrefs.all[lockKey])
            runBlocking {
                assertEquals(
                    listOf("UNVERIFIED_GUEST"),
                    realRepo1.getCartSnapshot(unverifiedActiveGuest).map { it.note },
                )
            }

            // 3. Tap "Tạo giỏ hàng mới" -> Confirmation dialog appears -> Tap "Hủy" -> nothing
            // deleted!
            composeTestRule
                .onNodeWithTag("cart_journal_create_new_button")
                .performScrollTo()
                .performClick()
            composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
            composeTestRule.onNodeWithTag("cart_journal_reset_cancel_button").performClick()
            composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()
            assertEquals(42, realPrefs.all[lockKey])
            runBlocking {
                assertEquals(
                    listOf("UNVERIFIED_GUEST"),
                    realRepo1.getCartSnapshot(unverifiedActiveGuest).map { it.note },
                )
            }

            // 4. Simulate storage write failure during confirmed reset -> error banner shown, stays
            // JournalReadError, journal evidence preserved!
            failRotate = true
            composeTestRule
                .onNodeWithTag("cart_journal_create_new_button")
                .performScrollTo()
                .performClick()
            composeTestRule.onNodeWithTag("cart_journal_reset_confirm_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000L) {
                composeTestRule
                    .onAllNodesWithText("Không thể tạo giỏ hàng mới lúc này", substring = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            assertTrue(manager1.cartIsolationState.value is CartIsolationState.JournalReadError)
            assertEquals(42, realPrefs.all[lockKey])

            // 5. Storage recovers -> Confirm "Tạo giỏ hàng mới" -> UI unlocks to clean empty Guest
            // cart while Account A & PENDING_MERGE carts remain 100% preserved!
            failRotate = false
            composeTestRule
                .onNodeWithTag("cart_journal_create_new_button")
                .performScrollTo()
                .performClick()
            composeTestRule.onNodeWithTag("cart_journal_reset_confirm_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 10_000L) {
                composeTestRule
                    .onAllNodesWithText("Giỏ hàng của bạn đang trống")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            assertEquals(CartIsolationState.Clear, manager1.cartIsolationState.value)
            assertEquals(CartIsolationLockReadResult.Missing, realLockStore.readPendingOwnerKey())
            runBlocking {
                val freshGuest = realRepo1.getActiveGuestOwner()!!
                assertNotEquals(unverifiedActiveGuest.sessionId, freshGuest.sessionId)
                assertTrue(realRepo1.getCartSnapshot(freshGuest).isEmpty())
                assertEquals(
                    listOf("ACCOUNT_A_SAFE"),
                    realRepo1.getCartSnapshot(ownerA).map { it.note },
                )
                assertEquals(
                    listOf("PARKED_A_SAFE"),
                    realRepo1.getCartSnapshot(parkedSession).map { it.note },
                )
            }

            // 6. Close & reopen Room SQLite file (restart verification) -> stays Clear, data intact
            scope1.cancel()
            db1.close()
            db1 = null
            scope1 = null

            db2 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val realRepo2 = CartRepositoryImpl(db2, db2.cartDao())
            scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val manager2 = UserSessionManager(authRepo, userRepo, realRepo2, scope2, realLockStore)
            runBlocking {
                withTimeout(10_000L) {
                    manager2.sessionState.first { it == UserSessionState.Guest }
                }
                assertEquals(CartIsolationState.Clear, manager2.cartIsolationState.value)
                assertEquals(
                    listOf("ACCOUNT_A_SAFE"),
                    realRepo2.getCartSnapshot(ownerA).map { it.note },
                )
                assertEquals(
                    listOf("PARKED_A_SAFE"),
                    realRepo2.getCartSnapshot(parkedSession).map { it.note },
                )
            }
        } finally {
            runCatching { scope1?.cancel() }
            runCatching { db1?.close() }
            runCatching { scope2?.cancel() }
            runCatching { db2?.close() }
            isolatedEnv.close()
            runCatching { appContext.deleteDatabase(dbName) }
            runCatching { appContext.deleteSharedPreferences(prefsName) }
        }
    }

    private suspend fun writeDirectlyExpectingError(
        database: com.google.firebase.database.FirebaseDatabase,
        path: String,
        value: Any,
    ): DatabaseError? =
        withTimeout(10_000L) {
            suspendCancellableCoroutine { cont ->
                database.getReference(path).setValue(value) { error, _ ->
                    if (cont.isActive) cont.resume(error)
                }
            }
        }

    private fun rtdbAdminPut(path: String, jsonBody: String) {
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}$path.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer owner")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput = true
                connectTimeout = 5000
                readTimeout = 5000
            }
        conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        conn.disconnect()
        assertEquals("Admin PUT $path failed with HTTP $status", 200, status)
    }

    private fun rtdbAdminGet(path: String): String {
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}$path.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer owner")
                connectTimeout = 5000
                readTimeout = 5000
            }
        val status = conn.responseCode
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        assertEquals("Admin GET $path failed with HTTP $status", 200, status)
        return body
    }

    @Test
    fun task57_p301_composeResetDialog_autoClosesOnSessionSwitchAndJournalChange_survivesSameSessionRecompose_andRejectsStaleConfirmInLandscape15x() {
        val isGuestState = androidx.compose.runtime.mutableStateOf(true)
        val contextKeyState = androidx.compose.runtime.mutableStateOf<String?>("guest|1|1")
        val isInProgressState = androidx.compose.runtime.mutableStateOf(false)
        val recomposeTick = androidx.compose.runtime.mutableStateOf(0)
        val journalError = CartIsolationState.JournalReadError(IllegalStateException("corrupt"))
        val confirmedContexts = mutableListOf<String>()

        composeTestRule.setContent {
            val tick = recomposeTick.value
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(
                        density = androidx.compose.ui.platform.LocalDensity.current.density,
                        fontScale = 1.5f,
                    )
            ) {
                Box(modifier = Modifier.size(width = 800.dp, height = 360.dp)) {
                    CartScreen(
                        uiState =
                            CartScreenUiState(
                                contentState = CartContentState.Empty,
                                isGuestSession = isGuestState.value,
                            ),
                        onBackClick = { if (tick < 0) Unit },
                        onBackToMenu = {},
                        onIncrementQuantity = {},
                        onDecrementQuantity = {},
                        onRemoveItem = {},
                        onEditNoteClick = {},
                        onDraftNoteChange = {},
                        onSaveNote = {},
                        onConfirmUpdatePrice = {},
                        onRequestClearAll = {},
                        onConfirmClearAll = {},
                        onDismissDialog = {},
                        onDismissMessage = {},
                        onRetryCartRead = {},
                        onRetryMenuSync = {},
                        onRetryStoreSettings = {},
                        cartIsolationState = journalError,
                        cartRecoveryDialogContextKey = contextKeyState.value,
                        isCartRecoveryInProgress = isInProgressState.value,
                        onConfirmResetUnreadableCartLockWithContext = { ctx ->
                            confirmedContexts += ctx
                        },
                    )
                }
            }
        }

        // 1. Open dialog on Guest -> same-session recompose keeps dialog open!
        composeTestRule
            .onNodeWithTag("cart_journal_create_new_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
        composeTestRule.runOnIdle { recomposeTick.value = 1 }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()

        // 2. Guest -> Customer session change closes dialog immediately!
        composeTestRule.runOnIdle {
            isGuestState.value = false
            contextKeyState.value = "customer:uA|2|1"
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()
        assertTrue(confirmedContexts.isEmpty())

        // 3. Re-open on Customer A, then switch Customer A -> Customer B -> closes immediately!
        composeTestRule
            .onNodeWithTag("cart_journal_create_new_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
        composeTestRule.runOnIdle { contextKeyState.value = "customer:uB|3|1" }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()

        // 4. Re-open on Customer B, then journal epoch changes -> closes immediately!
        composeTestRule
            .onNodeWithTag("cart_journal_create_new_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
        composeTestRule.runOnIdle { contextKeyState.value = "customer:uB|3|2" }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()

        // 5. Cancel closes without confirming
        composeTestRule
            .onNodeWithTag("cart_journal_create_new_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cart_journal_reset_cancel_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()
        assertTrue(confirmedContexts.isEmpty())

        // 6. Valid confirm passes exact current context key once (and is blocked while inProgress)
        composeTestRule
            .onNodeWithTag("cart_journal_create_new_button")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertIsDisplayed()
        composeTestRule.runOnIdle { isInProgressState.value = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_confirm_button").assertIsNotEnabled()
        composeTestRule.runOnIdle { isInProgressState.value = false }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_confirm_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_journal_reset_dialog").assertDoesNotExist()
        assertEquals(listOf("customer:uB|3|2"), confirmedContexts)
    }

    private inner class IsolatedFirebaseTestEnv(
        private val appContext: android.content.Context,
        suffix: String,
    ) {
        private val appName = "foodapp_isolated_$suffix"
        private val app: FirebaseApp =
            FirebaseApp.initializeApp(appContext, FirebaseApp.getInstance().options, appName)
        val auth: FirebaseAuth =
            FirebaseAuth.getInstance(app).apply {
                useEmulator(
                    BuildConfig.FIREBASE_EMULATOR_HOST,
                    BuildConfig.FIREBASE_AUTH_EMULATOR_PORT,
                )
            }
        val database: FirebaseDatabase =
            FirebaseDatabase.getInstance(app, BuildConfig.FIREBASE_DATABASE_URL).apply {
                useEmulator(BuildConfig.FIREBASE_EMULATOR_HOST, BuildConfig.FIREBASE_EMULATOR_PORT)
                FirebaseModule.DebugEmulatorFirebaseConnectionController
                    .installEmulatorCachedHostGuard(this)
            }
        private val envScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val authRepo: FirebaseAuthRepositoryImpl = FirebaseAuthRepositoryImpl(auth, envScope)
        val userRepo: FirebaseUserRepositoryImpl = FirebaseUserRepositoryImpl(database)

        suspend fun awaitReady() {
            FirebaseModule.provideFirebaseConnectionController()
                .reconnect(database, "isolated_env_init")
            awaitRtdbConnected(database)
        }

        fun close() {
            runCatching { auth.signOut() }
            runCatching { database.goOffline() }
            runCatching { envScope.cancel() }
            runCatching { app.delete() }
            runCatching {
                appContext.deleteSharedPreferences(
                    "${SharedPrefsSessionRevocationStore.DEFAULT_PREFS_NAME}_$appName"
                )
            }
            runCatching { appContext.deleteSharedPreferences("foodapp_revocation_backup_$appName") }
        }
    }

    private suspend fun awaitRtdbConnected(database: FirebaseDatabase) {
        withTimeout(10_000L) {
            callbackFlow<Boolean> {
                    val ref = database.getReference(".info/connected")
                    val listener =
                        object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                trySend(snapshot.getValue(Boolean::class.java) == true)
                            }

                            override fun onCancelled(error: DatabaseError) {
                                trySend(false)
                            }
                        }
                    ref.addValueEventListener(listener)
                    awaitClose { ref.removeEventListener(listener) }
                }
                .first { it }
        }
    }

    private suspend fun ensureRtdbOnlineAndGuestReady(
        database: FirebaseDatabase,
        sessionManager: UserSessionManager,
    ) {
        FirebaseModule.provideFirebaseConnectionController().reconnect(database, "auth_test_ready")
        awaitRtdbConnected(database)
        sessionManager.signOut()
        withTimeout(10_000L) { sessionManager.sessionState.first { it is UserSessionState.Guest } }
    }

    private fun assertAuthCustomerSuccess(
        stage: String,
        actual: AuthResult<UserRole>,
        sessionManager: UserSessionManager,
        database: FirebaseDatabase,
    ) {
        if (actual == AuthResult.Success(UserRole.CUSTOMER)) return
        val stateName = sessionManager.sessionState.value::class.simpleName ?: "Unknown"
        val gen = sessionManager.currentSessionGeneration
        val isolationName = sessionManager.cartIsolationState.value::class.simpleName ?: "Unknown"
        val appName = runCatching { database.app.name }.getOrDefault("unknown")
        throw AssertionError(
            "[$stage] expected=<Success(data=CUSTOMER)> but was=<$actual> " +
                "(sessionState=$stateName, gen=$gen, isolation=$isolationName, firebaseApp=$appName)"
        )
    }

    private fun rtdbAdminDelete(path: String) {
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}$path.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                setRequestProperty("Authorization", "Bearer owner")
                connectTimeout = 5000
                readTimeout = 5000
            }
        conn.responseCode
        conn.disconnect()
    }

    private fun sampleFood(id: String, priceVnd: Long, name: String = "Pizza Margherita"): Food =
        Food(
            id = id,
            categoryId = "cat_001",
            name = name,
            description = "Pizza ngon",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.5,
            preparationTimeMinutes = 15,
            calories = 550,
            isActive = true,
            isAvailable = true,
            isFeatured = true,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        )
}
