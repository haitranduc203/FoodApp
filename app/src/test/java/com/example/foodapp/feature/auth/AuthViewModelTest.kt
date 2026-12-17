package com.example.foodapp.feature.auth

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private fun createEnv(
        scope: kotlinx.coroutines.test.TestScope,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): Triple<AuthViewModel, FakeAuthRepository, FakeUserRepository> {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val sessionManager =
            UserSessionManager(
                authRepository = authRepo,
                userRepository = userRepo,
                cartRepository = cartRepo,
                applicationScope = scope.backgroundScope,
                clockMillis = { 1_700_000_000_000L },
            )
        val vm = AuthViewModel(authRepo, sessionManager, savedStateHandle)
        return Triple(vm, authRepo, userRepo)
    }

    @Test
    fun loginValidation_doubleSubmitGuard_andNoPasswordInSavedStateHandle() =
        runTest(mainDispatcherRule.testDispatcher) {
            val savedState = SavedStateHandle()
            val (vm, authRepo, _) = createEnv(this, savedState)
            authRepo.seedAccount("u1", "khach@lovefood.vn", "Secret123", "Khách")

            // Invalid email + empty password rejected locally without calling repository
            vm.updateEmail("not-an-email")
            vm.submitLogin()
            assertEquals(R.string.validation_email_invalid, vm.uiState.value.emailErrorResId)
            assertEquals(R.string.validation_password_invalid, vm.uiState.value.passwordErrorResId)
            assertEquals(0, authRepo.signInCallCount.get())

            // Valid submit with suspended hook -> double tap ignored
            val gate = CompletableDeferred<Unit>()
            authRepo.signInHook = { gate.await() }
            vm.updateEmail("khach@lovefood.vn")
            vm.updatePassword("Secret123")
            // SavedStateHandle stores email for process death, NEVER raw password
            assertEquals("khach@lovefood.vn", savedState.get<String>(AuthViewModel.KEY_EMAIL))
            assertFalse(savedState.keys().any { it.contains("password", ignoreCase = true) })

            val events = mutableListOf<AuthUiEvent>()
            val collectJob = launch { vm.events.collect { events.add(it) } }

            vm.submitLogin()
            vm.submitLogin() // double submit blocked
            runCurrent()
            assertTrue(vm.uiState.value.isSubmitting)
            assertEquals(1, authRepo.signInCallCount.get())

            gate.complete(Unit)
            runCurrent()
            assertFalse(vm.uiState.value.isSubmitting)
            assertEquals("", vm.uiState.value.password)
            assertEquals(listOf(AuthUiEvent.Authenticated(UserRole.CUSTOMER)), events)
            collectJob.cancel()
        }

    @Test
    fun registerForgotPasswordAndChangePassword_validateAndMapFriendlyVietnameseErrors() =
        runTest(mainDispatcherRule.testDispatcher) {
            val (vm, authRepo, _) = createEnv(this)

            // Register mismatch & weak password
            vm.updateFullName("A")
            vm.updateEmail("bad")
            vm.updatePhone("abc")
            vm.updatePassword("123")
            vm.updateConfirmPassword("456")
            vm.submitRegister()
            assertEquals(R.string.validation_name_invalid, vm.uiState.value.fullNameErrorResId)
            assertEquals(R.string.validation_email_invalid, vm.uiState.value.emailErrorResId)
            assertEquals(R.string.validation_phone_invalid, vm.uiState.value.phoneErrorResId)
            assertEquals(R.string.validation_password_invalid, vm.uiState.value.passwordErrorResId)
            assertEquals(
                R.string.validation_password_mismatch,
                vm.uiState.value.confirmPasswordErrorResId,
            )

            // Valid register succeeds
            vm.updateFullName("Nguyễn An")
            vm.updateEmail("an@lovefood.vn")
            vm.updatePhone("0901234567")
            vm.updatePassword("Pass1234")
            vm.updateConfirmPassword("Pass1234")
            vm.submitRegister()
            runCurrent()
            assertNull(vm.uiState.value.bannerErrorResId)

            // Forgot password network error -> friendly Vietnamese error resource
            authRepo.forcedResetError = AuthError.NetworkError
            vm.submitForgotPassword()
            runCurrent()
            assertEquals(R.string.auth_error_network, vm.uiState.value.bannerErrorResId)

            authRepo.forcedResetError = null
            vm.submitForgotPassword()
            runCurrent()
            assertEquals("an@lovefood.vn", vm.uiState.value.resetSentToEmail)

            // Change password rejects same password & wrong current password, then succeeds
            vm.updateCurrentPassword("Pass1234")
            vm.updateNewPassword("Pass1234")
            vm.updateConfirmNewPassword("Pass1234")
            vm.submitChangePassword()
            assertEquals(
                R.string.validation_new_password_same,
                vm.uiState.value.newPasswordErrorResId,
            )

            vm.updateCurrentPassword("WrongOld")
            vm.updateNewPassword("NewPass99")
            vm.updateConfirmNewPassword("NewPass99")
            vm.submitChangePassword()
            runCurrent()
            assertEquals(R.string.auth_error_invalid_credentials, vm.uiState.value.bannerErrorResId)

            val events = mutableListOf<AuthUiEvent>()
            val job = launch { vm.events.collect { events.add(it) } }
            vm.updateCurrentPassword("Pass1234")
            vm.submitChangePassword()
            runCurrent()
            assertTrue(events.contains(AuthUiEvent.PasswordChanged))
            assertEquals("", vm.uiState.value.currentPassword)
            assertEquals("", vm.uiState.value.newPassword)
            job.cancel()
        }
}
