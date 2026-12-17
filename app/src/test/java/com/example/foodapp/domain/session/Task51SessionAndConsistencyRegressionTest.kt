package com.example.foodapp.domain.session

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.feature.address.AddressViewModel
import com.example.foodapp.feature.auth.AuthViewModel
import com.example.foodapp.feature.profile.ProfileViewModel
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task51SessionAndConsistencyRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class MergeCapableCartRepo : FakeCartRepository() {
        val receipts = LinkedHashMap<String, CartOwner.Account>()

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            receipts[guestSessionId]?.let { owner ->
                return if (owner == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, owner)
                }
            }
            if (!isPendingForOwnerOrActive(guestSessionId, targetOwner)) {
                return CartMergeResult.SessionConflict(guestSessionId, targetOwner)
            }
            val guest = CartOwner.Guest(guestSessionId)
            val items = getCartSnapshot(guest)
            var totalQty = 0
            for (line in items) {
                addItem(
                    owner = targetOwner,
                    food = TestMenuFixtures.food(id = line.foodId, priceVnd = line.unitPriceVnd),
                    quantity = line.quantity,
                    note = line.note,
                    rejectIfExistingPriceDiffers = false,
                )
                totalQty += line.quantity
            }
            markMergedForOwner(guestSessionId)
            receipts[guestSessionId] = targetOwner
            return CartMergeResult.Merged(guestSessionId, targetOwner, items.size, totalQty)
        }
    }

    @Test
    fun p201_addressViewModel_staleDraftDeleteAndInFlightSaveAfterSwitch_neverWriteToNewAccount() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234", "User A")
                    seedAccount("u2", "b@test.vn", "Pass1234", "User B")
                }
            val users = FakeUserRepository()
            val carts = MergeCapableCartRepo()
            val session = UserSessionManager(auth, users, carts, backgroundScope)

            // Seed existing address for B so we can also verify stale delete / setDefault cannot
            // touch B
            val addrB =
                (users.saveAddress(
                        "u2",
                        UserAddress(
                            id = "addr_b_1",
                            recipientName = "User B",
                            phone = "0902222222",
                            addressLine = "Địa chỉ thật của B",
                            isDefault = true,
                        ),
                    ) as AuthResult.Success)
                    .data
            val addrA =
                (users.saveAddress(
                        "u1",
                        UserAddress(
                            id = "addr_a_1",
                            recipientName = "User A",
                            phone = "0901111111",
                            addressLine = "Địa chỉ thật của A",
                            isDefault = true,
                        ),
                    ) as AuthResult.Success)
                    .data

            session.signIn("a@test.vn", "Pass1234")
            val vm = AddressViewModel(session, users)
            val job = launch { vm.uiState.collect {} }
            runCurrent()

            // Open add draft & delete dialog as A, then stop collecting beyond WhileSubscribed
            vm.openAddDialog()
            vm.updateEditorRecipientName("Người nhận A")
            vm.updateEditorPhone("0901111111")
            vm.updateEditorAddressLine("PRIVATE_ADDRESS_A")
            vm.requestDeleteAddress(addrA)
            runCurrent()
            job.cancel()
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()

            // Switch A -> B while UI is not collecting
            session.signOut()
            session.signIn("b@test.vn", "Pass1234")
            runCurrent()

            // Stale callbacks from A must be discarded completely
            vm.saveAddress()
            vm.confirmDeleteAddress()
            vm.setDefaultAddress(addrA.id)
            runCurrent()

            val bAddresses = users.addressesByUid.value["u2"].orEmpty()
            assertEquals(listOf(addrB.addressLine), bAddresses.map { it.addressLine })

            // In-flight save as B cancelled immediately if B logs out before completion
            val saveGate = CompletableDeferred<Unit>()
            users.saveAddressHook = { _, _ -> saveGate.await() }
            val job2 = launch { vm.uiState.collect {} }
            runCurrent()
            vm.openAddDialog()
            vm.updateEditorRecipientName("Người nhận B")
            vm.updateEditorPhone("0902222222")
            vm.updateEditorAddressLine("123 Đường B Mới")
            vm.saveAddress()
            runCurrent()
            assertTrue(vm.uiState.value.isSubmitting)

            session.signOut()
            saveGate.complete(Unit)
            runCurrent()
            assertFalse(vm.uiState.value.isSubmitting)
            assertNull(vm.uiState.value.editorDialog)
            job2.cancel()
        }

    @Test
    fun p201_profileAndAuthViewModel_staleDraftAfterSwitch_neverWritesToNewAccount() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234", "User A")
                    seedAccount("u2", "b@test.vn", "Pass1234", "User B")
                }
            val users = FakeUserRepository()
            users.upsertUserProfile(
                UserProfile("u1", "Tên Thật A", "a@test.vn", "0901111111", 10L, 10L)
            )
            users.upsertUserProfile(
                UserProfile("u2", "Tên Thật B", "b@test.vn", "0902222222", 20L, 20L)
            )
            val carts = MergeCapableCartRepo()
            val session = UserSessionManager(auth, users, carts, backgroundScope)

            session.signIn("a@test.vn", "Pass1234")
            val profileVm = ProfileViewModel(session, users)
            val authVm = AuthViewModel(auth, session, SavedStateHandle())
            val job = launch { profileVm.uiState.collect {} }
            runCurrent()

            profileVm.updateFullName("PRIVATE_NAME_A")
            profileVm.updatePhone("0999999999")
            authVm.updateCurrentPassword("Pass1234")
            authVm.updateNewPassword("NewPass99")
            authVm.updateConfirmNewPassword("NewPass99")
            runCurrent()

            job.cancel()
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()

            // Switch A -> B while Profile UI stopped collecting
            session.signOut()
            session.signIn("b@test.vn", "Pass1234")
            runCurrent()

            // Stale saveProfile must NOT overwrite B's profile with A's draft
            profileVm.saveProfile()
            runCurrent()
            val bProfile = users.profilesByUid.value["u2"]!!
            assertEquals("Tên Thật B", bProfile.fullName)
            assertEquals("0902222222", bProfile.phone)

            // AuthViewModel scrubbed A's passwords on session switch
            assertEquals("", authVm.uiState.value.currentPassword)
            assertEquals("", authVm.uiState.value.newPassword)
        }

    @Test
    fun p202_profileReadError_neverOverwritesExistingProfile_andRetryRestoresSafely() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "khach@test.vn", "Pass1234", "Fallback Display")
                }
            val users = FakeUserRepository()
            val prior =
                UserProfile(
                    uid = "u1",
                    fullName = "Nguyễn Văn Thật",
                    email = "khach@test.vn",
                    phone = "0912345678",
                    createdAt = 123456L,
                    updatedAt = 123456L,
                )
            users.upsertUserProfile(prior)
            val writesBefore = users.profileWriteCount.get()

            var reads = 0
            val flakyUserRepo =
                object : UserRepository by users {
                    override suspend fun getUserProfile(uid: String): AuthResult<UserProfile?> {
                        if (++reads == 1) return AuthResult.Error(AuthError.NetworkError)
                        return users.getUserProfile(uid)
                    }
                }

            val session =
                UserSessionManager(auth, flakyUserRepo, MergeCapableCartRepo(), backgroundScope)
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                session.signIn("khach@test.vn", "Pass1234"),
            )
            runCurrent()

            val afterFailRead = session.sessionState.value as UserSessionState.Customer
            assertTrue(afterFailRead.isProfileSyncPending)
            assertEquals(writesBefore, users.profileWriteCount.get())
            val storedAfterLogin = (users.getUserProfile("u1") as AuthResult.Success).data!!
            assertEquals(prior.fullName, storedAfterLogin.fullName)
            assertEquals(prior.phone, storedAfterLogin.phone)
            assertEquals(prior.createdAt, storedAfterLogin.createdAt)

            // Retry sync -> reads existing profile cleanly without overwriting
            val retryRes = session.retryProfileSync()
            runCurrent()
            assertTrue(retryRes is AuthResult.Success)
            val synced = session.sessionState.value as UserSessionState.Customer
            assertFalse(synced.isProfileSyncPending)
            assertEquals(prior.fullName, synced.profile?.fullName)
            assertEquals(prior.phone, synced.profile?.phone)
            assertEquals(writesBefore, users.profileWriteCount.get())
        }

    @Test
    fun p203_guestLookupFailure_preservesRowsBlocksCrossUidMergeAndAllowsOriginalUidRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = MergeCapableCartRepo()
            val guest = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(guest, TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L), 2)

            var failLookup = true
            val flakyCartRepo =
                object : CartRepository by carts {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (failLookup) error("sqlite lookup failure")
                        return carts.getActiveGuestOwner()
                    }
                }

            val session = UserSessionManager(auth, users, flakyCartRepo, backgroundScope)
            session.signIn("a@test.vn", "Pass1234")
            runCurrent()

            val stateA = session.sessionState.value as UserSessionState.Customer
            assertTrue(stateA.mergeStatus is GuestCartMergeStatus.Failed)
            assertEquals(1, carts.getCartSnapshot(guest).size)

            // Logout MUST NOT wipe unmerged guest cart rows AND creates a clean new active Guest
            session.signOut()
            runCurrent()
            assertEquals(1, carts.getCartSnapshot(guest).size)
            assertFalse(carts.getActiveGuestOwner() == guest)

            // Room recovers, but B logs in -> B does NOT see, receive, or discard A's pending cart!
            failLookup = false
            session.signIn("b@test.vn", "Pass1234")
            runCurrent()
            val stateB = session.sessionState.value as UserSessionState.Customer
            assertEquals(GuestCartMergeStatus.None, stateB.mergeStatus)
            assertTrue(carts.getCartSnapshot(CartOwner.Account("u2")).isEmpty())
            session.discardPendingGuestCart()
            runCurrent()
            assertEquals(1, carts.getCartSnapshot(guest).size)

            // B logs out -> guest cart STILL preserved -> A logs back in -> merges atomically ONCE
            session.signOut()
            runCurrent()
            assertEquals(1, carts.getCartSnapshot(guest).size)

            session.signIn("a@test.vn", "Pass1234")
            runCurrent()
            val finalA = session.sessionState.value as UserSessionState.Customer
            assertEquals(GuestCartMergeStatus.Merged(1, 2), finalA.mergeStatus)
            assertEquals(2, carts.getCartSnapshot(CartOwner.Account("u1")).single().quantity)
            assertTrue(carts.getCartSnapshot(guest).isEmpty())
            assertEquals(CartOwner.Account("u1"), carts.receipts[guest.sessionId])
        }

    @Test
    fun p204_lateSignInRegisterAndOverlappingTwoUidAuth_keepSdkAndStateStrictlySynced() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = MergeCapableCartRepo()
            val guest = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(guest, TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L), 1)
            val session = UserSessionManager(auth, users, carts, backgroundScope)

            // 1. Late register after signOut must stay Guest and sync Auth SDK to null
            val regGate = CompletableDeferred<Unit>()
            auth.registerHook = { regGate.await() }
            val regJob = async {
                session.register("Khách Mới", "new@test.vn", "0901112222", "Pass1234")
            }
            runCurrent()
            session.signOut()
            regGate.complete(Unit)
            val regResult = regJob.await()
            runCurrent()
            assertEquals(AuthResult.Error(AuthError.SessionExpired), regResult)
            assertEquals(UserSessionState.Guest, session.sessionState.value)
            assertNull(auth.currentUser())
            assertEquals(1, carts.getCartSnapshot(guest).size)

            // 2. Concurrent overlapping signIn(u1) and signIn(u2) -> never desyncs SDK vs state
            val u1Gate = CompletableDeferred<Unit>()
            var hookCount = 0
            auth.signInHook = { if (++hookCount == 1) u1Gate.await() }
            val login1 = async { session.signIn("a@test.vn", "Pass1234") }
            runCurrent()
            val login2 = async { session.signIn("b@test.vn", "Pass1234") }
            runCurrent()
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), login2.await())
            assertEquals("u2", (session.sessionState.value as UserSessionState.Customer).user.uid)

            // Release stale u1 which overwrites FakeAuthRepository.currentUser to u1 -> manager
            // detects desync and reconciles cleanly instead of letting u1 impersonate u2!
            u1Gate.complete(Unit)
            assertEquals(AuthResult.Error(AuthError.SessionExpired), login1.await())
            runCurrent()
            assertEquals(UserSessionState.Guest, session.sessionState.value)
            assertNull(auth.currentUser())
        }

    @Test
    fun p205_adminRoleRevocationLiveForegroundAndError_dropsAdminAndCleansUpListener() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply { seedAccount("admin1", "admin@test.vn", "Pass1234") }
            val users = FakeUserRepository().apply { rolesByUid["admin1"] = UserRole.ADMIN }
            val carts = MergeCapableCartRepo()
            val session = UserSessionManager(auth, users, carts, backgroundScope)

            val events = mutableListOf<SessionEvent>()
            val eventJob = launch { session.sessionEvents.collect { events.add(it) } }
            runCurrent()

            // Sign in as ADMIN -> single live role listener attached
            assertEquals(
                AuthResult.Success(UserRole.ADMIN),
                session.signIn("admin@test.vn", "Pass1234"),
            )
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.Admin)
            assertEquals(1, users.activeRoleObserverCount.get())

            // Live revocation ADMIN -> CUSTOMER immediately demotes & emits AdminRoleRevoked
            users.rolesByUid["admin1"] = UserRole.CUSTOMER
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.Customer)
            assertTrue(events.contains(SessionEvent.AdminRoleRevoked))
            assertEquals(1, users.activeRoleObserverCount.get())

            // Re-promote to ADMIN -> simulate permission/schema error -> fail-closed to
            // RoleVerificationFailed and detach listener
            users.rolesByUid["admin1"] = UserRole.ADMIN
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.Admin)

            users.forcedLiveRoleError = AuthError.PermissionDenied
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.RoleVerificationFailed)
            assertEquals(0, users.activeRoleObserverCount.get())

            // Recover & verify foreground network failure while Admin also fails closed
            users.forcedLiveRoleError = null
            assertEquals(AuthResult.Success(UserRole.ADMIN), session.retryRoleVerification())
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.Admin)

            auth.forcedReloadError = AuthError.NetworkError
            session.onAppForegrounded()
            runCurrent()
            assertTrue(session.sessionState.value is UserSessionState.RoleVerificationFailed)
            assertEquals(0, users.activeRoleObserverCount.get())

            session.signOut()
            runCurrent()
            assertEquals(0, users.activeRoleObserverCount.get())
            eventJob.cancel()
        }

    @Test
    fun p206_normalizeSingleDefault_healsLegacyMultiDefaultAndZeroDefaultDeterministically() {
        val a = UserAddress("addr_a", "A", "0901111111", "Line A", "", isDefault = true, 10L, 100L)
        val b = UserAddress("addr_b", "B", "0902222222", "Line B", "", isDefault = true, 20L, 200L)
        val c = UserAddress("addr_c", "C", "0903333333", "Line C", "", isDefault = false, 30L, 300L)

        // 1. Authoritative defaultAddressId wins even if legacy data had two isDefault=true
        val byAuthoritative =
            FirebaseUserRepositoryImpl.normalizeSingleDefault(listOf(a, b, c), "addr_c")
        assertEquals(1, byAuthoritative.count { it.isDefault })
        assertEquals("addr_c", byAuthoritative.first { it.isDefault }.id)

        // 2. Legacy multi-default without defaultAddressId picks deterministically most recent
        val healedMulti = FirebaseUserRepositoryImpl.normalizeSingleDefault(listOf(a, b, c), null)
        assertEquals(1, healedMulti.count { it.isDefault })
        assertEquals("addr_b", healedMulti.first { it.isDefault }.id)

        // 3. Legacy zero-default promotes deterministically most recent
        val healedZero =
            FirebaseUserRepositoryImpl.normalizeSingleDefault(
                listOf(a.copy(isDefault = false), b.copy(isDefault = false), c),
                null,
            )
        assertEquals(1, healedZero.count { it.isDefault })
        assertEquals("addr_c", healedZero.first { it.isDefault }.id)

        // 4. Empty stays empty
        assertTrue(
            FirebaseUserRepositoryImpl.normalizeSingleDefault(emptyList(), "addr_a").isEmpty()
        )
    }
}
