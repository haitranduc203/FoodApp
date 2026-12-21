package com.example.foodapp.feature

import android.content.Context
import android.os.Process
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.CheckoutValidationInput
import com.example.foodapp.domain.usecase.CheckoutValidationResult
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import dagger.hilt.android.EntryPointAccessors
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real 2-PID process-death verification for TC10 (both before server commit and after server commit
 * prior to Room deduction).
 *
 * Orchestrated across `adb shell am force-stop com.example.foodapp` with `-e task6_require_new_pid
 * true` so the second process proves real SQLite + Firebase Auth persistence across distinct OS
 * PIDs.
 */
@RunWith(AndroidJUnit4::class)
class CheckoutProcessDeathInstrumentedTest {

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

    private fun rtdbAdminDeleteOrder(orderId: String) {
        val url =
            URL("http://10.0.2.2:9000/Orders/$orderId.json?ns=demo-uilovefoodapp-default-rtdb")
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("Authorization", "Bearer owner")
            }
        try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    @Test
    fun setupProcessDeathAfterServerCommit(): Unit = runBlocking {
        setupProcessDeathScenario(commitServerBeforeKill = true)
    }

    @Test
    fun setupProcessDeathBeforeServerCommit(): Unit = runBlocking {
        setupProcessDeathScenario(commitServerBeforeKill = false)
    }

    @Test
    fun verifyRecoveryAfterForceStop(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val requireNewPid =
            args.getString("task6_require_new_pid")?.equals("true", ignoreCase = true) == true
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pidBefore = prefs.getInt(KEY_PID_BEFORE, -1)
        val dbName = prefs.getString(KEY_DB_NAME, null)
        val orderId = prefs.getString(KEY_ORDER_ID, null)
        val expectedUid = prefs.getString(KEY_UID, null)

        if (!requireNewPid && (dbName == null || orderId == null || expectedUid == null)) {
            // Standalone full-suite run without preceding force-stop setup: self-contained pass
            setupProcessDeathScenario(commitServerBeforeKill = true)
            verifyRecoveryInternal(requireNewPid = false)
            return@runBlocking
        }
        verifyRecoveryInternal(requireNewPid = requireNewPid)
    }

    private suspend fun setupProcessDeathScenario(commitServerBeforeKill: Boolean) {
        val ep = debugEntryPoint()
        val firebaseAuth = ep.firebaseAuth()
        val firebaseDb = ep.firebaseDatabase()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dbName = "task6_procdeath_${UUID.randomUUID()}.db"
        val roomDb =
            Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()

        try {
            val authRepo = FirebaseAuthRepositoryImpl(firebaseAuth, scope)
            val userRepo = FirebaseUserRepositoryImpl(firebaseDb)
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            // Reuse the single Hilt UserSessionManager to avoid racing AuthStateListener on
            // Users/{uid}
            val sessionManager = ep.userSessionManager()
            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    database = roomDb,
                    currentAuthUidProvider = { authRepo.currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    clockMillis = ::noonVietnamMillis,
                )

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

            sessionManager.signOut()
            val email = "task6_pd_${UUID.randomUUID().toString().take(8)}@example.com"
            val reg =
                sessionManager.register(
                    fullName = "Khách Process Death",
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
            val savedProfile = userRepo.getUserProfile(uid)
            assertTrue("Profile must load: $savedProfile", savedProfile is AuthResult.Success)
            assertEquals("0901234567", (savedProfile as AuthResult.Success).data?.phone)
            val owner = CartOwner.Account(uid)
            val foods = (foodRepo.foodsState.value as DataStreamState.Success).data
            val food1 = foods.first { it.id == "food_001" }
            val food2 = foods.first { it.id == "food_002" }
            cartRepo.addItem(owner, food1, 2, "Ghi chú trước crash")

            val addr =
                UserAddress(
                    id = "addr_pd",
                    recipientName = "Khách Process Death",
                    phone = "0901234567",
                    addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                    isDefault = true,
                )
            val quote =
                (ValidateCheckoutUseCase()(
                        CheckoutValidationInput(
                            sessionState = sessionManager.sessionState.value,
                            cartItems = cartRepo.getCartSnapshot(owner),
                            categoriesState = foodRepo.categoriesState.value,
                            foodsState = foodRepo.foodsState.value,
                            menuSyncState = foodRepo.menuSyncState.value,
                            storeSettingsState = foodRepo.storeSettingsState.value,
                            estimatedServerNowMillis = noonVietnamMillis(),
                            selectedAddress = addr,
                        )
                    )
                        as CheckoutValidationResult.Ready)
                    .quote

            val orderId = UUID.randomUUID().toString()
            val pending =
                quote.toPendingCheckout(
                    orderId = orderId,
                    uid = uid,
                    address =
                        DeliveryAddressSnapshot(
                            addressId = addr.id,
                            recipientName = addr.recipientName,
                            phone = addr.phone,
                            addressLine = addr.addressLine,
                        ),
                    orderNote = "Test process death",
                    nowMillis = noonVietnamMillis(),
                    state =
                        if (commitServerBeforeKill) {
                            PendingCheckoutState.SUBMITTING
                        } else {
                            PendingCheckoutState.PREPARED
                        },
                )
            orderRepo.preparePendingCheckout(pending)

            if (commitServerBeforeKill) {
                val tx = orderRepo.submitOrderTransaction(pending)
                assertTrue(
                    "Server commit must succeed before simulated crash: $tx",
                    tx is OrderCreateTransactionResult.Created,
                )
            }
            // Add an extra item AFTER checkout snapshot so recovery MUST preserve it!
            cartRepo.addItem(owner, food2, 1, "Thêm sau khi gửi")

            val pidBefore = Process.myPid()
            appContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_PID_BEFORE, pidBefore)
                .putString(KEY_DB_NAME, dbName)
                .putString(KEY_ORDER_ID, orderId)
                .putString(KEY_UID, uid)
                .putBoolean(KEY_COMMITTED_BEFORE_KILL, commitServerBeforeKill)
                .commit()

            android.util.Log.i(
                "Task6ProcessDeath",
                "SETUP_READY pidBefore=$pidBefore orderId=$orderId committedBeforeKill=$commitServerBeforeKill",
            )
            menuKeeper.cancel()
            catKeeper.cancel()
            foodKeeper.cancel()
            settingsKeeper.cancel()
            offsetKeeper.cancel()
        } finally {
            roomDb.close()
            scope.cancel()
        }
    }

    private suspend fun verifyRecoveryInternal(requireNewPid: Boolean) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pidBefore = prefs.getInt(KEY_PID_BEFORE, -1)
        val pidAfter = Process.myPid()
        if (requireNewPid) {
            assertTrue("pidBefore must be recorded", pidBefore > 0)
            assertNotEquals("OS PID must change after force-stop", pidBefore, pidAfter)
        }

        val dbName = requireNotNull(prefs.getString(KEY_DB_NAME, null))
        val orderId = requireNotNull(prefs.getString(KEY_ORDER_ID, null))
        val expectedUid = requireNotNull(prefs.getString(KEY_UID, null))

        val ep = debugEntryPoint()
        val firebaseAuth = ep.firebaseAuth()
        val firebaseDb = ep.firebaseDatabase()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val roomDb =
            Room.databaseBuilder(appContext, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()

        try {
            val authRepo = FirebaseAuthRepositoryImpl(firebaseAuth, scope)
            val userRepo = FirebaseUserRepositoryImpl(firebaseDb)
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            // Reuse the single Hilt UserSessionManager to avoid racing AuthStateListener on
            // Users/{uid}
            val sessionManager = ep.userSessionManager()
            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    database = roomDb,
                    currentAuthUidProvider = { authRepo.currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    clockMillis = ::noonVietnamMillis,
                )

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
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == expectedUid
                }
            }

            // Confirm PendingCheckout survived process death in Room SQLite
            val activeBefore = roomDb.pendingCheckoutDao().findActiveForUid(expectedUid)
            assertEquals(orderId, activeBefore?.checkout?.orderId)

            val coordinator =
                CheckoutCoordinator(
                    orderRepository = orderRepo,
                    cartRepository = cartRepo,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    validateCheckoutUseCase = ValidateCheckoutUseCase(),
                    orderIdGenerator = { UUID.randomUUID().toString() },
                    clockMillis = ::noonVietnamMillis,
                )

            val outcome = coordinator.recoverPendingCheckout()
            assertEquals(CheckoutSubmitOutcome.Success(orderId), outcome)

            // Verify RTDB has exactly 1 order at the SAME orderId with 1 evt_created
            val snap =
                withTimeout(10_000L) {
                    suspendCancellableCoroutine { cont ->
                        firebaseDb
                            .getReference("Orders/$orderId")
                            .get()
                            .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                            .addOnFailureListener {
                                if (cont.isActive) cont.resumeWithException(it)
                            }
                    }
                }
            assertTrue(snap.exists())
            assertEquals(expectedUid, snap.child("userId").value)
            assertEquals(1L, snap.child("statusHistory").childrenCount)
            assertTrue(snap.child("statusHistory").hasChild(OrderRules.INITIAL_STATUS_EVENT_ID))

            // Verify ordered food_001 was deducted cleanly, while extra food_002 added after submit
            // was PRESERVED!
            val remainingCart = cartRepo.getCartSnapshot(CartOwner.Account(expectedUid))
            assertEquals(1, remainingCart.size)
            assertEquals("food_002", remainingCart.single().foodId)
            assertEquals(1, remainingCart.single().quantity)
            assertNull(roomDb.pendingCheckoutDao().findActiveForUid(expectedUid))

            android.util.Log.i(
                "Task6ProcessDeath",
                "RECOVERY_PASS pidBefore=$pidBefore pidAfter=$pidAfter orderId=$orderId",
            )
            sessionManager.signOut()
            menuKeeper.cancel()
            catKeeper.cancel()
            foodKeeper.cancel()
            settingsKeeper.cancel()
            offsetKeeper.cancel()
        } finally {
            roomDb.close()
            scope.cancel()
            appContext.deleteDatabase(dbName)
            prefs.edit().clear().commit()
            runCatching { rtdbAdminDeleteOrder(orderId) }
        }
    }

    companion object {
        private const val PREFS_NAME = "task6_process_death_harness"
        private const val KEY_PID_BEFORE = "pid_before"
        private const val KEY_DB_NAME = "db_name"
        private const val KEY_ORDER_ID = "order_id"
        private const val KEY_UID = "uid"
        private const val KEY_COMMITTED_BEFORE_KILL = "committed_before_kill"
    }
}
