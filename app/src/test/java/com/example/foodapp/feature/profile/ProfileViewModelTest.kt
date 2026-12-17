package com.example.foodapp.feature.profile

import com.example.foodapp.R
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun profileUpdate_syncPendingRetry_andAccountSwitchNeverLeaksDirtyForm() =
        runTest(mainDispatcherRule.testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            authRepo.seedAccount("uid_a", "a@lovefood.vn", "Pass123", "Khách A")
            authRepo.seedAccount("uid_b", "b@lovefood.vn", "Pass123", "Khách B")

            val sessionManager =
                UserSessionManager(
                    authRepository = authRepo,
                    userRepository = userRepo,
                    cartRepository = cartRepo,
                    applicationScope = backgroundScope,
                    clockMillis = { 1_700_000_000_000L },
                )
            val vm = ProfileViewModel(sessionManager, userRepo)
            val collectJob = launch { vm.uiState.collect {} }
            runCurrent()

            assertTrue(vm.uiState.value.isGuest)

            // Sign in A with transient profile write error -> isProfileSyncPending = true
            userRepo.forcedProfileWriteError = AuthError.NetworkError
            sessionManager.signIn("a@lovefood.vn", "Pass123")
            runCurrent()
            assertFalse(vm.uiState.value.isGuest)
            assertTrue(vm.uiState.value.isProfileSyncPending)

            // Retry sync succeeds
            userRepo.forcedProfileWriteError = null
            vm.retryProfileSync()
            runCurrent()
            assertFalse(vm.uiState.value.isProfileSyncPending)

            // Edit & save A's profile
            vm.updateFullName("Nguyễn Khách A")
            vm.updatePhone("0909111222")
            vm.saveProfile()
            runCurrent()
            assertEquals(R.string.profile_save_success, vm.uiState.value.messageResId)
            assertEquals("Nguyễn Khách A", userRepo.profilesByUid.value["uid_a"]?.fullName)

            // Type unsaved dirty text on A, open sign out dialog, then sign out & sign in B
            vm.updateFullName("PRIVATE_DIRTY_A")
            vm.requestSignOutConfirmation()
            assertTrue(vm.uiState.value.showSignOutConfirm)

            vm.confirmSignOut()
            runCurrent()
            assertTrue(vm.uiState.value.isGuest)
            assertFalse(vm.uiState.value.showSignOutConfirm)

            sessionManager.signIn("b@lovefood.vn", "Pass123")
            runCurrent()
            assertEquals("uid_b", vm.uiState.value.uid)
            assertEquals("Khách B", vm.uiState.value.fullNameInput)
            assertFalse(vm.uiState.value.fullNameInput.contains("PRIVATE_DIRTY_A"))

            collectJob.cancel()
        }
}
