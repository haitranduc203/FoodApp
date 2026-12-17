package com.example.foodapp.feature

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.navigation.RoleVerificationErrorScreen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.SharedPrefsCartIsolationLockStore
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.CartEstimateSummary
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import com.example.foodapp.feature.address.AddressBookScreen
import com.example.foodapp.feature.address.AddressBookUiState
import com.example.foodapp.feature.address.AddressContentState
import com.example.foodapp.feature.admin.AdminDashboardScreen
import com.example.foodapp.feature.auth.AuthFormUiState
import com.example.foodapp.feature.auth.LoginScreen
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartLineAvailability
import com.example.foodapp.feature.cart.CartLineUiModel
import com.example.foodapp.feature.cart.CartScreen
import com.example.foodapp.feature.cart.CartScreenUiState
import com.example.foodapp.feature.profile.ProfileScreen
import com.example.foodapp.feature.profile.ProfileUiState
import com.google.firebase.database.DatabaseError
import dagger.hilt.android.EntryPointAccessors
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
            sessionManager.signOut()
            withContext(Dispatchers.IO) { db.clearAllTables() }

            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                sessionManager.register("Khách Địa Chỉ", email, "0901234567", "PassAddr1"),
            )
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
        val entryPoint =
            EntryPointAccessors.fromApplication(
                appContext,
                CartFoundationDebugEntryPoint::class.java,
            )
        val db = entryPoint.appDatabase()
        val sessionManager = entryPoint.userSessionManager()

        val suffix = UUID.randomUUID().toString().take(8)
        val adminEmail = "t51_admin_$suffix@lovefood.test"
        var adminUid: String? = null

        val events = mutableListOf<SessionEvent>()
        val eventJob =
            launch(Dispatchers.Default) { sessionManager.sessionEvents.collect { events.add(it) } }

        try {
            sessionManager.signOut()
            withContext(Dispatchers.IO) { db.clearAllTables() }

            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                sessionManager.register("Quản Trị T51", adminEmail, "", "AdminPass51"),
            )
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
            withTimeout(5_000L) {
                while (!events.contains(SessionEvent.AdminRoleRevoked)) {
                    kotlinx.coroutines.delay(50L)
                }
            }

            // Corrupt role to invalid schema -> fails closed to RoleVerificationFailed
            rtdbAdminPut("/Roles/$adminUid", "\"SUPER_ROOT\"")
            withTimeout(10_000L) {
                sessionManager.sessionState.first { it is UserSessionState.RoleVerificationFailed }
            }
            Unit
        } finally {
            eventJob.cancel()
            runCatching { sessionManager.signOut() }
            runCatching { withContext(Dispatchers.IO) { db.clearAllTables() } }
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
        val entryPoint =
            EntryPointAccessors.fromApplication(
                appContext,
                CartFoundationDebugEntryPoint::class.java,
            )
        val authRepo = entryPoint.authRepository()
        val userRepo = entryPoint.userRepository()
        val globalSessionManager = entryPoint.userSessionManager()
        val suffix = UUID.randomUUID().toString().take(8)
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
            globalSessionManager.signOut()
            appContext.deleteDatabase(dbName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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
                    .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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
            runCatching { globalSessionManager.signOut() }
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
        val entryPoint =
            EntryPointAccessors.fromApplication(
                appContext,
                CartFoundationDebugEntryPoint::class.java,
            )
        val authRepo = entryPoint.authRepository()
        val userRepo = entryPoint.userRepository()
        val globalSessionManager = entryPoint.userSessionManager()
        val suffix = UUID.randomUUID().toString().take(8)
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
            globalSessionManager.signOut()
            lockStore.clearPendingOwnerKey()
            appContext.deleteDatabase(dbName)

            db1 =
                Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                    .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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
                    .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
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
            runCatching { globalSessionManager.signOut() }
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
