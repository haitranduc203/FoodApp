package com.example.foodapp.feature.address

import com.example.foodapp.R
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddressViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun addressCrud_defaultPromotion_andSessionSwitchClearsOpenDialog() =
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
            val vm = AddressViewModel(sessionManager, userRepo)
            val collectJob = launch { vm.uiState.collect {} }

            sessionManager.signIn("a@lovefood.vn", "Pass123")
            runCurrent()
            assertEquals(AddressContentState.Empty, vm.uiState.value.contentState)

            // Add first address (auto-default)
            vm.openAddDialog()
            vm.updateEditorRecipientName("Nguyễn Văn A")
            vm.updateEditorPhone("0901234567")
            vm.updateEditorAddressLine("123 Lê Lợi, Quận 1, TP.HCM")
            vm.saveAddress()
            runCurrent()

            val afterFirst =
                (vm.uiState.value.contentState as AddressContentState.Content).addresses
            assertEquals(1, afterFirst.size)
            assertTrue(afterFirst.single().isDefault)
            assertEquals(R.string.address_saved_message, vm.uiState.value.messageResId)

            // Add second address as non-default, then promote to default
            vm.openAddDialog()
            vm.updateEditorRecipientName("Công ty A")
            vm.updateEditorPhone("0907654321")
            vm.updateEditorAddressLine("456 Hai Bà Trưng, Quận 3, TP.HCM")
            vm.updateEditorDefault(false)
            vm.saveAddress()
            runCurrent()

            val twoAddresses =
                (vm.uiState.value.contentState as AddressContentState.Content).addresses
            assertEquals(2, twoAddresses.size)
            val second = twoAddresses.first { !it.isDefault }
            vm.setDefaultAddress(second.id)
            runCurrent()

            val afterSwitchDefault =
                (vm.uiState.value.contentState as AddressContentState.Content).addresses
            assertEquals(second.id, afterSwitchDefault.first { it.isDefault }.id)
            assertEquals(1, afterSwitchDefault.count { it.isDefault })

            // Delete default -> remaining address automatically becomes default
            vm.requestDeleteAddress(afterSwitchDefault.first { it.isDefault })
            vm.confirmDeleteAddress()
            runCurrent()
            val afterDelete =
                (vm.uiState.value.contentState as AddressContentState.Content).addresses
            assertEquals(1, afterDelete.size)
            assertTrue(afterDelete.single().isDefault)

            // Open edit dialog on A, then sign out -> dialog immediately cleared, zero leak to B
            vm.openEditDialog(afterDelete.single())
            assertTrue(vm.uiState.value.editorDialog != null)
            sessionManager.signOut()
            runCurrent()
            assertNull(vm.uiState.value.editorDialog)

            sessionManager.signIn("b@lovefood.vn", "Pass123")
            runCurrent()
            assertEquals(AddressContentState.Empty, vm.uiState.value.contentState)

            collectJob.cancel()
        }
}
