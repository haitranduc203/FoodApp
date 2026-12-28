package com.example.foodapp.data.repository

import com.example.foodapp.data.mapper.FoodMenuMapper
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.data.mapper.StrictSnapshotValueParser
import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.LiveFoodWriteValidity
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.repository.FoodRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class FoodRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    stopTimeoutMillis: Long,
    private val initialConnectTimeoutMillis: Long?,
    private val connectionController: FirebaseConnectionController =
        DefaultFirebaseConnectionController,
    private val observeConnectionStatus: Boolean = true,
    private val halfOpenReconnectThresholdMillis: Long? =
        DEFAULT_HALF_OPEN_RECONNECT_THRESHOLD_MILLIS,
    private val cartVerifyTimeoutMillis: Long = DEFAULT_CART_VERIFY_TIMEOUT_MILLIS,
    private val reconnectCooldownMillis: Long = DEFAULT_RECONNECT_COOLDOWN_MILLIS,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : FoodRepository {

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase,
        @ApplicationScope applicationScope: CoroutineScope,
        connectionController: FirebaseConnectionController,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        applicationScope = applicationScope,
        stopTimeoutMillis = DEFAULT_STOP_TIMEOUT_MILLIS,
        initialConnectTimeoutMillis = DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS,
        connectionController = connectionController,
        observeConnectionStatus = true,
    )

    internal constructor(
        firebaseDatabase: FirebaseDatabase,
        applicationScope: CoroutineScope,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        applicationScope = applicationScope,
        stopTimeoutMillis = DEFAULT_STOP_TIMEOUT_MILLIS,
        initialConnectTimeoutMillis = DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS,
        connectionController = DefaultFirebaseConnectionController,
        observeConnectionStatus = true,
    )

    internal constructor(
        firebaseDatabase: FirebaseDatabase,
        applicationScope: CoroutineScope,
        stopTimeoutMillis: Long,
        initialConnectTimeoutMillis: Long?,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        applicationScope = applicationScope,
        stopTimeoutMillis = stopTimeoutMillis,
        initialConnectTimeoutMillis = initialConnectTimeoutMillis,
        connectionController = DefaultFirebaseConnectionController,
        observeConnectionStatus = false,
    )

    private data class StreamRequest(
        val sequence: Long,
        val syncGeneration: Long,
        val preserveLastSuccessOnReload: Boolean,
    )

    private data class FoodOrderableSignature(
        val visible: Boolean,
        val isAvailable: Boolean,
        val canBeOrdered: Boolean,
        val priceVnd: Long,
        val isInvalid: Boolean,
    )

    private val syncGenerationCounter = AtomicLong(1L)
    private val lastVerifiedSyncGeneration = AtomicLong(0L)
    private val activeSyncIsCartVerifyOnly = AtomicBoolean(false)
    private val verificationEpochCounter = AtomicLong(0L)
    private val foodSignatures = ConcurrentHashMap<String, FoodOrderableSignature>()
    private val foodMutationEpochs = ConcurrentHashMap<String, AtomicLong>()
    private val completedCategoriesGen = AtomicLong(0L)
    private val completedFoodsGen = AtomicLong(0L)
    private val rtdbConnected = AtomicBoolean(!observeConnectionStatus)
    private val _isRtdbConnected = MutableStateFlow(!observeConnectionStatus)
    override val isRtdbConnected: StateFlow<Boolean> = _isRtdbConnected.asStateFlow()
    private val hasEverConnected = AtomicBoolean(false)
    private val isAppInForegroundFlag = AtomicBoolean(true)
    private val _isAppInForeground = MutableStateFlow(true)
    override val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()
    private val _clockRefreshEpoch = MutableStateFlow(0L)
    override val clockRefreshEpoch: StateFlow<Long> = _clockRefreshEpoch.asStateFlow()
    override val verificationEpoch: Long
        get() = verificationEpochCounter.get()

    override fun foodMutationEpoch(foodId: String): Long =
        foodMutationEpochs[foodId.trim()]?.get() ?: 0L

    private val lastReconnectMillis = AtomicLong(Long.MIN_VALUE)
    private val activeSyncWatchdog = AtomicReference<Job?>(null)
    private val verifyMutex = Mutex()

    private val lastValidCategories = AtomicReference<List<Category>?>(null)
    private val lastValidFoods = AtomicReference<List<Food>?>(null)
    private val lastKnownStoreSettingsRef = AtomicReference<StoreSettings?>(null)
    private val lastStoreSettingsErrorWasSchema = AtomicBoolean(false)

    private val categoriesRequest =
        MutableStateFlow(
            StreamRequest(sequence = 0L, syncGeneration = 1L, preserveLastSuccessOnReload = false)
        )
    private val foodsRequest =
        MutableStateFlow(
            StreamRequest(sequence = 0L, syncGeneration = 1L, preserveLastSuccessOnReload = false)
        )
    private val storeSettingsRetryTrigger = MutableStateFlow(0L)
    private val _menuSyncState = MutableStateFlow<MenuSyncState>(MenuSyncState.Syncing)
    private val _invalidFoodIds = MutableStateFlow<Set<String>>(emptySet())

    override val invalidFoodIds: StateFlow<Set<String>> = _invalidFoodIds

    private val connectionObserverFlow: Flow<Boolean> =
        if (!observeConnectionStatus) {
            MutableStateFlow(true)
        } else {
            callbackFlow {
                val ref = firebaseDatabase.getReference(NODE_INFO_CONNECTED)
                val listener =
                    object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val connected = snapshot.getValue(Boolean::class.java) == true
                            handleConnectionStateChanged(connected)
                            trySend(connected)
                        }

                        override fun onCancelled(error: DatabaseError) {
                            LOGGER.log(
                                Level.WARNING,
                                "Firebase .info/connected listener cancelled",
                                error.toException(),
                            )
                            handleConnectionStateChanged(false)
                            trySend(false)
                        }
                    }
                ref.addValueEventListener(listener)
                awaitClose { ref.removeEventListener(listener) }
            }
        }

    override val serverTimeOffsetMillis: StateFlow<Long?> =
        if (!observeConnectionStatus) {
            MutableStateFlow(0L)
        } else {
            callbackFlow<Long?> {
                    val ref = firebaseDatabase.getReference(NODE_INFO_SERVER_TIME_OFFSET)
                    val listener =
                        object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                val offset =
                                    StrictSnapshotValueParser.parseExactLong(snapshot.value)
                                trySend(offset)
                            }

                            override fun onCancelled(error: DatabaseError) {
                                LOGGER.log(
                                    Level.WARNING,
                                    "Firebase .info/serverTimeOffset listener cancelled",
                                    error.toException(),
                                )
                                trySend(null)
                            }
                        }
                    ref.addValueEventListener(listener)
                    awaitClose { ref.removeEventListener(listener) }
                }
                .stateIn(
                    scope = applicationScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                    initialValue = null,
                )
        }

    override val menuSyncState: StateFlow<MenuSyncState> = _menuSyncState.asStateFlow()

    init {
        if (observeConnectionStatus) {
            applicationScope.launch {
                var connectionJob: Job? = null
                var stopJob: Job? = null
                combine(_menuSyncState.subscriptionCount, _isRtdbConnected.subscriptionCount) {
                        menuCount,
                        connCount ->
                        menuCount > 0 || connCount > 0
                    }
                    .distinctUntilChanged()
                    .collect { hasSubscribers ->
                        if (hasSubscribers) {
                            stopJob?.cancel()
                            stopJob = null
                            if (connectionJob == null || connectionJob?.isActive != true) {
                                connectionJob = launch { connectionObserverFlow.collect {} }
                            }
                        } else {
                            stopJob?.cancel()
                            stopJob = launch {
                                if (stopTimeoutMillis > 0L) {
                                    delay(stopTimeoutMillis)
                                }
                                connectionJob?.cancel()
                                connectionJob = null
                            }
                        }
                    }
            }
        }
    }

    override val lastKnownStoreSettings: StoreSettings?
        get() = lastKnownStoreSettingsRef.get()

    override val categoriesState: StateFlow<DataStreamState<List<Category>>> =
        categoriesRequest
            .flatMapLatest { request ->
                observeNode(
                    nodePath = NODE_CATEGORY,
                    request = request,
                    lastValidValue = lastValidCategories,
                    onNodeResult = ::onCategoriesNodeResult,
                    parser = ::parseCategoriesSnapshot,
                )
            }
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                initialValue = DataStreamState.Loading,
            )

    override val foodsState: StateFlow<DataStreamState<List<Food>>> =
        foodsRequest
            .flatMapLatest { request ->
                observeNode(
                    nodePath = NODE_FOODS,
                    request = request,
                    lastValidValue = lastValidFoods,
                    onNodeResult = ::onFoodsNodeResult,
                    parser = ::parseFoodsSnapshot,
                )
            }
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                initialValue = DataStreamState.Loading,
            )

    override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> =
        storeSettingsRetryTrigger
            .flatMapLatest { seq ->
                observeNode(
                    nodePath = NODE_STORE_SETTINGS,
                    request =
                        StreamRequest(
                            sequence = seq,
                            syncGeneration = 0L,
                            preserveLastSuccessOnReload = false,
                        ),
                    lastValidValue = null,
                    onNodeResult = { _, state ->
                        when (state) {
                            is DataStreamState.Success -> lastStoreSettingsErrorWasSchema.set(false)
                            is DataStreamState.Error ->
                                lastStoreSettingsErrorWasSchema.set(
                                    state.cause is SchemaMappingException
                                )
                            is DataStreamState.Loading -> Unit
                        }
                    },
                    parser = ::parseStoreSettingsSnapshot,
                )
            }
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                initialValue = DataStreamState.Loading,
            )

    override val bestSellingCountsState: StateFlow<DataStreamState<Map<String, Long>>> =
        callbackFlow<DataStreamState<Map<String, Long>>> {
                val ref = firebaseDatabase.getReference(NODE_PUBLIC_STATS_BEST_SELLING)
                val listener =
                    object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            trySend(DataStreamState.Success(parseBestSellingSnapshot(snapshot)))
                        }

                        override fun onCancelled(error: DatabaseError) {
                            // Popularity stats are optional fallback; never fail Search screen.
                            LOGGER.log(
                                Level.WARNING,
                                "Read cancelled at /$NODE_PUBLIC_STATS_BEST_SELLING: ${error.message}",
                            )
                            trySend(DataStreamState.Success(emptyMap()))
                        }
                    }
                ref.addValueEventListener(listener)
                awaitClose { ref.removeEventListener(listener) }
            }
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                initialValue = DataStreamState.Success(emptyMap()),
            )

    override fun retryCategories() {
        verificationEpochCounter.incrementAndGet()
        startBoundedMenuResync(
            reason = "retry_categories",
            triggerReconnectIfDisconnected = true,
            allowHalfOpenReconnect = true,
            forceReloadCategories = true,
            forceReloadFoods = foodsState.value is DataStreamState.Error,
        )
    }

    override fun retryFoods() {
        verificationEpochCounter.incrementAndGet()
        startBoundedMenuResync(
            reason = "retry_foods",
            triggerReconnectIfDisconnected = true,
            allowHalfOpenReconnect = true,
            forceReloadCategories = categoriesState.value is DataStreamState.Error,
            forceReloadFoods = true,
        )
    }

    override fun retryStoreSettings() {
        if (observeConnectionStatus && !rtdbConnected.get()) {
            performCoalescedReconnect("retry_store_settings")
        }
        storeSettingsRetryTrigger.update { it + 1L }
    }

    override fun retryMenuSync() {
        verificationEpochCounter.incrementAndGet()
        startBoundedMenuResync(
            reason = "manual_retry_menu_sync",
            triggerReconnectIfDisconnected = true,
            allowHalfOpenReconnect = true,
            forceReloadCategories = categoriesState.value is DataStreamState.Error,
            forceReloadFoods = foodsState.value is DataStreamState.Error,
        )
    }

    override fun onAppBackgrounded() {
        isAppInForegroundFlag.set(false)
        _isAppInForeground.value = false
        activeSyncIsCartVerifyOnly.set(false)
        verificationEpochCounter.incrementAndGet()
        cancelActiveSyncWatchdog()
    }

    override fun onSystemTimeChanged() {
        _clockRefreshEpoch.value = _clockRefreshEpoch.value + 1L
    }

    override fun onAppForegrounded() {
        isAppInForegroundFlag.set(true)
        _isAppInForeground.value = true
        _clockRefreshEpoch.value = _clockRefreshEpoch.value + 1L
        activeSyncIsCartVerifyOnly.set(false)
        verificationEpochCounter.incrementAndGet()
        LOGGER.log(
            Level.INFO,
            "App returned to foreground (rtdbConnected=${rtdbConnected.get()}); starting fresh menu verification",
        )
        startBoundedMenuResync(
            reason = "foreground_resume",
            triggerReconnectIfDisconnected = true,
            allowHalfOpenReconnect = true,
            forceReloadCategories = false,
            forceReloadFoods = false,
        )
        // If StoreSettings previously closed due to a network timeout (NOT schema error),
        // also resubscribe it on foreground resume without disturbing lastKnownStoreSettings.
        if (
            storeSettingsState.value is DataStreamState.Error &&
                !lastStoreSettingsErrorWasSchema.get()
        ) {
            storeSettingsRetryTrigger.update { it + 1L }
        }
    }

    override fun validateLiveFoodForCartWrite(
        foodId: String,
        expectedPriceVnd: Long,
        verifiedSyncGeneration: Long?,
    ): LiveFoodWriteValidity {
        if (!isAppInForegroundFlag.get()) return LiveFoodWriteValidity.Unverified
        if (observeConnectionStatus && !rtdbConnected.get()) {
            return LiveFoodWriteValidity.Unverified
        }
        val currentSync = _menuSyncState.value
        val lastVerifiedGen = lastVerifiedSyncGeneration.get()
        val syncValid =
            when (currentSync) {
                is MenuSyncState.Verified ->
                    verifiedSyncGeneration == null ||
                        currentSync.syncGeneration >= verifiedSyncGeneration
                is MenuSyncState.Syncing ->
                    verifiedSyncGeneration != null &&
                        lastVerifiedGen >= verifiedSyncGeneration &&
                        activeSyncIsCartVerifyOnly.get()
                is MenuSyncState.Unverified -> false
            }
        if (!syncValid) return LiveFoodWriteValidity.Unverified
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isBlank()) return LiveFoodWriteValidity.Unavailable
        if (cleanFoodId in _invalidFoodIds.value) return LiveFoodWriteValidity.Unavailable
        val categories = lastValidCategories.get() ?: return LiveFoodWriteValidity.Unverified
        val foods = lastValidFoods.get() ?: return LiveFoodWriteValidity.Unverified
        val liveFood =
            MenuFilters.findVisibleFoodById(
                foods = foods,
                categories = categories,
                foodId = cleanFoodId,
            ) ?: return LiveFoodWriteValidity.Unavailable
        if (!liveFood.isAvailable) return LiveFoodWriteValidity.OutOfStock(liveFood)
        if (!liveFood.canBeOrdered) return LiveFoodWriteValidity.Unavailable
        if (liveFood.priceVnd != expectedPriceVnd) {
            return LiveFoodWriteValidity.PriceChanged(liveFood)
        }
        return LiveFoodWriteValidity.Valid(liveFood)
    }

    override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isBlank()) {
            return FoodVerificationResult.Unavailable
        }
        if (observeConnectionStatus && !rtdbConnected.get()) {
            markMenuUnverified(UnverifiedReason.DISCONNECTED)
            return FoodVerificationResult.Unverified(UnverifiedReason.DISCONNECTED)
        }
        if (!isAppInForegroundFlag.get()) {
            return FoodVerificationResult.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        }
        // Capture verification epoch BEFORE queuing on verifyMutex so any background/disconnect/
        // recovery cycle occurring while waiting for the lock permanently invalidates this request.
        val epochAtRequest = verificationEpochCounter.get()

        return verifyMutex.withLock {
            if (observeConnectionStatus && !rtdbConnected.get()) {
                markMenuUnverified(UnverifiedReason.DISCONNECTED)
                return@withLock FoodVerificationResult.Unverified(UnverifiedReason.DISCONNECTED)
            }
            if (!isAppInForegroundFlag.get() || verificationEpochCounter.get() != epochAtRequest) {
                return@withLock FoodVerificationResult.Unverified(
                    UnverifiedReason.VERIFICATION_FAILED
                )
            }

            coroutineScope {
                val syncKeeper = launch { menuSyncState.collect {} }
                val categoriesKeeper = launch { categoriesState.collect {} }
                val foodsKeeper = launch { foodsState.collect {} }
                try {
                    val verifyGen =
                        startBoundedMenuResync(
                            reason = "cart_verify_$cleanFoodId",
                            triggerReconnectIfDisconnected = false,
                            allowHalfOpenReconnect = false,
                            forceReloadCategories = false,
                            forceReloadFoods = false,
                            isCartVerifyOnly = true,
                        )

                    val terminalState =
                        withTimeoutOrNull(cartVerifyTimeoutMillis) {
                            _menuSyncState.first { state ->
                                (state is MenuSyncState.Verified &&
                                    state.syncGeneration >= verifyGen) ||
                                    (state is MenuSyncState.Unverified &&
                                        syncGenerationCounter.get() == verifyGen)
                            }
                        }

                    if (
                        terminalState !is MenuSyncState.Verified ||
                            terminalState.syncGeneration < verifyGen
                    ) {
                        val reason =
                            when {
                                terminalState is MenuSyncState.Unverified -> terminalState.reason
                                observeConnectionStatus && !rtdbConnected.get() ->
                                    UnverifiedReason.DISCONNECTED
                                else -> UnverifiedReason.SYNC_TIMEOUT
                            }
                        if (syncGenerationCounter.get() == verifyGen) {
                            cancelActiveSyncWatchdog()
                            markMenuUnverified(reason)
                        }
                        return@coroutineScope FoodVerificationResult.Unverified(reason)
                    }

                    val freshCategories =
                        lastValidCategories.get()
                            ?: return@coroutineScope FoodVerificationResult.Unverified(
                                UnverifiedReason.VERIFICATION_FAILED
                            )
                    val freshFoods =
                        lastValidFoods.get()
                            ?: return@coroutineScope FoodVerificationResult.Unverified(
                                UnverifiedReason.VERIFICATION_FAILED
                            )

                    val freshFood =
                        MenuFilters.findVisibleFoodById(
                            foods = freshFoods,
                            categories = freshCategories,
                            foodId = cleanFoodId,
                        ) ?: return@coroutineScope FoodVerificationResult.Unavailable

                    if (!freshFood.isAvailable) {
                        return@coroutineScope FoodVerificationResult.OutOfStock(freshFood)
                    }
                    if (!freshFood.canBeOrdered) {
                        return@coroutineScope FoodVerificationResult.Unavailable
                    }
                    if (
                        !isAppInForegroundFlag.get() ||
                            (observeConnectionStatus && !rtdbConnected.get()) ||
                            verificationEpochCounter.get() != epochAtRequest
                    ) {
                        return@coroutineScope FoodVerificationResult.Unverified(
                            UnverifiedReason.VERIFICATION_FAILED
                        )
                    }
                    FoodVerificationResult.Orderable(
                        food = freshFood,
                        verifiedSyncGeneration = terminalState.syncGeneration,
                        verificationEpoch = epochAtRequest,
                        foodMutationEpoch = foodMutationEpoch(cleanFoodId),
                    )
                } finally {
                    syncKeeper.cancel()
                    categoriesKeeper.cancel()
                    foodsKeeper.cancel()
                }
            }
        }
    }

    private fun handleConnectionStateChanged(connected: Boolean) {
        val previouslyConnected = rtdbConnected.getAndSet(connected)
        _isRtdbConnected.value = connected
        if (connected) {
            val hadConnectedBefore = hasEverConnected.getAndSet(true)
            val currentGen = syncGenerationCounter.get()
            val alreadySyncingCurrentGen =
                _menuSyncState.value is MenuSyncState.Syncing &&
                    (completedCategoriesGen.get() < currentGen ||
                        completedFoodsGen.get() < currentGen)

            if (hadConnectedBefore && !previouslyConnected) {
                LOGGER.log(
                    Level.INFO,
                    "RTDB .info/connected transitioned false -> true (alreadySyncing=$alreadySyncingCurrentGen)",
                )
                if (!alreadySyncingCurrentGen) {
                    startBoundedMenuResync(
                        reason = "rtdb_reconnected",
                        triggerReconnectIfDisconnected = false,
                        allowHalfOpenReconnect = false,
                        forceReloadCategories = categoriesState.value is DataStreamState.Error,
                        forceReloadFoods = foodsState.value is DataStreamState.Error,
                    )
                }
                if (
                    storeSettingsState.value is DataStreamState.Error &&
                        !lastStoreSettingsErrorWasSchema.get()
                ) {
                    storeSettingsRetryTrigger.update { it + 1L }
                }
            } else if (!previouslyConnected && _menuSyncState.value is MenuSyncState.Unverified) {
                startBoundedMenuResync(
                    reason = "rtdb_initial_recovery",
                    triggerReconnectIfDisconnected = false,
                    allowHalfOpenReconnect = false,
                    forceReloadCategories = categoriesState.value is DataStreamState.Error,
                    forceReloadFoods = foodsState.value is DataStreamState.Error,
                )
            } else {
                recomputeVerifiedIfReady()
            }
        } else {
            if (previouslyConnected || hasEverConnected.get()) {
                val inForegroundAtDrop = isAppInForegroundFlag.get()
                LOGGER.log(
                    Level.WARNING,
                    "RTDB .info/connected dropped to false (inForeground=$inForegroundAtDrop)",
                )
                cancelActiveSyncWatchdog()
                markMenuUnverified(UnverifiedReason.DISCONNECTED)
                if (previouslyConnected && inForegroundAtDrop) {
                    startBoundedMenuResync(
                        reason = "foreground_connection_drop",
                        triggerReconnectIfDisconnected = true,
                        allowHalfOpenReconnect = false,
                        forceReloadCategories = false,
                        forceReloadFoods = false,
                    )
                }
            }
        }
    }

    private fun startBoundedMenuResync(
        reason: String,
        triggerReconnectIfDisconnected: Boolean,
        allowHalfOpenReconnect: Boolean,
        forceReloadCategories: Boolean,
        forceReloadFoods: Boolean,
        isCartVerifyOnly: Boolean = false,
    ): Long {
        val nextGen = syncGenerationCounter.incrementAndGet()
        completedCategoriesGen.set(0L)
        completedFoodsGen.set(0L)
        activeSyncIsCartVerifyOnly.set(
            isCartVerifyOnly &&
                isAppInForegroundFlag.get() &&
                (!observeConnectionStatus || rtdbConnected.get()) &&
                lastVerifiedSyncGeneration.get() > 0L
        )
        _menuSyncState.value = MenuSyncState.Syncing

        val reconnectedAtStart =
            if (triggerReconnectIfDisconnected && observeConnectionStatus && !rtdbConnected.get()) {
                performCoalescedReconnect(reason)
            } else {
                false
            }

        val preserveCategories = lastValidCategories.get() != null && !forceReloadCategories
        val preserveFoods = lastValidFoods.get() != null && !forceReloadFoods

        LOGGER.log(
            Level.INFO,
            "Menu resync gen=$nextGen reason=$reason preserveCategories=$preserveCategories preserveFoods=$preserveFoods",
        )

        categoriesRequest.update { current ->
            if (nextGen < current.syncGeneration) {
                current
            } else {
                StreamRequest(
                    sequence = current.sequence + 1L,
                    syncGeneration = nextGen,
                    preserveLastSuccessOnReload = preserveCategories,
                )
            }
        }
        foodsRequest.update { current ->
            if (nextGen < current.syncGeneration) {
                current
            } else {
                StreamRequest(
                    sequence = current.sequence + 1L,
                    syncGeneration = nextGen,
                    preserveLastSuccessOnReload = preserveFoods,
                )
            }
        }

        val totalTimeoutMs = initialConnectTimeoutMillis
        if (
            totalTimeoutMs != null &&
                observeConnectionStatus &&
                syncGenerationCounter.get() == nextGen
        ) {
            val watchdog =
                applicationScope.launch {
                    val halfOpenMs =
                        if (allowHalfOpenReconnect && !reconnectedAtStart) {
                            halfOpenReconnectThresholdMillis?.coerceAtMost(totalTimeoutMs / 2L)
                        } else {
                            null
                        }

                    if (halfOpenMs != null && halfOpenMs > 0L) {
                        delay(halfOpenMs)
                        if (syncGenerationCounter.get() != nextGen) return@launch
                        if (isGenerationVerified(nextGen)) return@launch
                        if (
                            rtdbConnected.get() &&
                                categoriesRequest.subscriptionCount.value == 0 &&
                                foodsRequest.subscriptionCount.value == 0
                        ) {
                            LOGGER.log(
                                Level.INFO,
                                "Menu sync gen=$nextGen ($reason) has no active Category/Foods subscribers while RTDB is connected; skipping spurious reconnect",
                            )
                            return@launch
                        }

                        LOGGER.log(
                            Level.WARNING,
                            "Menu sync gen=$nextGen ($reason) unconfirmed after ${halfOpenMs}ms (connected=${rtdbConnected.get()}); attempting single bounded reconnect",
                        )
                        performCoalescedReconnect("half_open_$reason")
                        categoriesRequest.update { current ->
                            if (current.syncGeneration == nextGen) {
                                current.copy(sequence = current.sequence + 1L)
                            } else {
                                current
                            }
                        }
                        foodsRequest.update { current ->
                            if (current.syncGeneration == nextGen) {
                                current.copy(sequence = current.sequence + 1L)
                            } else {
                                current
                            }
                        }
                        delay((totalTimeoutMs - halfOpenMs).coerceAtLeast(1L))
                    } else {
                        delay(totalTimeoutMs)
                    }

                    if (syncGenerationCounter.get() != nextGen) return@launch
                    if (isGenerationVerified(nextGen)) return@launch

                    val timeoutReason =
                        if (observeConnectionStatus && !rtdbConnected.get()) {
                            UnverifiedReason.DISCONNECTED
                        } else {
                            UnverifiedReason.SYNC_TIMEOUT
                        }
                    LOGGER.log(
                        Level.WARNING,
                        "Menu sync gen=$nextGen ($reason) timed out after ${totalTimeoutMs}ms -> Unverified($timeoutReason)",
                    )
                    markMenuUnverified(timeoutReason)
                }
            activeSyncWatchdog.getAndSet(watchdog)?.cancel()
        } else {
            cancelActiveSyncWatchdog()
        }

        return nextGen
    }

    private fun performCoalescedReconnect(reason: String): Boolean {
        val now = clockMillis()
        while (true) {
            val prev = lastReconnectMillis.get()
            if (prev != Long.MIN_VALUE && now - prev < reconnectCooldownMillis) {
                LOGGER.log(
                    Level.FINE,
                    "Skipping reconnect ($reason) due to cooldown (${now - prev}ms < ${reconnectCooldownMillis}ms)",
                )
                return false
            }
            if (lastReconnectMillis.compareAndSet(prev, now)) {
                connectionController.reconnect(firebaseDatabase, reason)
                return true
            }
        }
    }

    private fun onCategoriesNodeResult(generation: Long, state: DataStreamState<List<Category>>) {
        if (generation < syncGenerationCounter.get()) return
        when (state) {
            is DataStreamState.Success -> {
                completedCategoriesGen.set(generation)
                recomputeVerifiedIfReady()
            }
            is DataStreamState.Error -> {
                completedCategoriesGen.set(0L)
                cancelActiveSyncWatchdog()
                val reason =
                    if (observeConnectionStatus && !rtdbConnected.get()) {
                        UnverifiedReason.DISCONNECTED
                    } else {
                        UnverifiedReason.VERIFICATION_FAILED
                    }
                markMenuUnverified(reason)
            }
            is DataStreamState.Loading -> Unit
        }
    }

    private fun onFoodsNodeResult(generation: Long, state: DataStreamState<List<Food>>) {
        if (generation < syncGenerationCounter.get()) return
        when (state) {
            is DataStreamState.Success -> {
                completedFoodsGen.set(generation)
                recomputeVerifiedIfReady()
            }
            is DataStreamState.Error -> {
                completedFoodsGen.set(0L)
                cancelActiveSyncWatchdog()
                val reason =
                    if (observeConnectionStatus && !rtdbConnected.get()) {
                        UnverifiedReason.DISCONNECTED
                    } else {
                        UnverifiedReason.VERIFICATION_FAILED
                    }
                markMenuUnverified(reason)
            }
            is DataStreamState.Loading -> Unit
        }
    }

    private fun markMenuUnverified(reason: UnverifiedReason) {
        activeSyncIsCartVerifyOnly.set(false)
        verificationEpochCounter.incrementAndGet()
        _menuSyncState.value = MenuSyncState.Unverified(reason)
    }

    private fun isGenerationVerified(generation: Long): Boolean {
        val connectedOk = !observeConnectionStatus || rtdbConnected.get()
        return connectedOk &&
            completedCategoriesGen.get() == generation &&
            completedFoodsGen.get() == generation &&
            lastValidCategories.get() != null &&
            lastValidFoods.get() != null
    }

    private fun recomputeVerifiedIfReady() {
        val currentGen = syncGenerationCounter.get()
        if (isGenerationVerified(currentGen)) {
            cancelActiveSyncWatchdog()
            activeSyncIsCartVerifyOnly.set(false)
            lastVerifiedSyncGeneration.set(currentGen)
            val prev = _menuSyncState.value
            if (prev !is MenuSyncState.Verified || prev.syncGeneration != currentGen) {
                LOGGER.log(Level.INFO, "Menu sync verified gen=$currentGen")
            }
            _menuSyncState.value = MenuSyncState.Verified(currentGen)
        }
    }

    private fun updateFoodOrderableSignatures() {
        val categories = lastValidCategories.get() ?: return
        val foods = lastValidFoods.get() ?: return
        val invalidIds = _invalidFoodIds.value
        val validCategoryIds = categories.mapTo(HashSet()) { it.id }
        val foodsById = foods.associateBy { it.id }
        val allTrackedIds =
            HashSet<String>(foodsById.keys.size + invalidIds.size + foodSignatures.size)
        allTrackedIds.addAll(foodsById.keys)
        allTrackedIds.addAll(invalidIds)
        allTrackedIds.addAll(foodSignatures.keys)
        for (foodId in allTrackedIds) {
            val food = foodsById[foodId]
            val isInvalid = foodId in invalidIds
            val visible =
                food != null && !isInvalid && food.isActive && food.categoryId in validCategoryIds
            val signature =
                FoodOrderableSignature(
                    visible = visible,
                    isAvailable = visible && food.isAvailable,
                    canBeOrdered = visible && food.canBeOrdered,
                    priceVnd = if (visible) food.priceVnd else -1L,
                    isInvalid = isInvalid,
                )
            val previous = foodSignatures.put(foodId, signature)
            if (previous != null && previous != signature) {
                foodMutationEpochs.computeIfAbsent(foodId) { AtomicLong(0L) }.incrementAndGet()
            }
        }
    }

    private fun cancelActiveSyncWatchdog() {
        activeSyncWatchdog.getAndSet(null)?.cancel()
    }

    private fun <T> observeNode(
        nodePath: String,
        request: StreamRequest,
        lastValidValue: AtomicReference<T?>?,
        onNodeResult: ((Long, DataStreamState<T>) -> Unit)?,
        parser: (DataSnapshot) -> DataStreamState<T>,
    ): Flow<DataStreamState<T>> = callbackFlow {
        if (!request.preserveLastSuccessOnReload) {
            trySend(DataStreamState.Loading)
        }

        val ref = firebaseDatabase.getReference(nodePath)
        val receivedFirstEvent = AtomicBoolean(false)

        val timeoutJob =
            if (!request.preserveLastSuccessOnReload && initialConnectTimeoutMillis != null) {
                launch {
                    delay(initialConnectTimeoutMillis)
                    if (receivedFirstEvent.compareAndSet(false, true)) {
                        val cause =
                            IllegalStateException(
                                "Timed out waiting for Firebase snapshot at /$nodePath after ${initialConnectTimeoutMillis}ms"
                            )
                        LOGGER.log(Level.WARNING, cause.message, cause)
                        val errorState = DataStreamState.Error(cause)
                        trySend(errorState)
                        onNodeResult?.invoke(request.syncGeneration, errorState)
                        close()
                    }
                }
            } else {
                null
            }

        val listener =
            object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (
                        request.syncGeneration > 0L &&
                            request.syncGeneration < syncGenerationCounter.get()
                    ) {
                        LOGGER.log(
                            Level.FINE,
                            "Ignoring stale /$nodePath snapshot from gen=${request.syncGeneration} (current=${syncGenerationCounter.get()})",
                        )
                        return
                    }
                    receivedFirstEvent.set(true)
                    timeoutJob?.cancel()
                    val mappedState =
                        try {
                            parser(snapshot)
                        } catch (exception: Exception) {
                            LOGGER.log(
                                Level.WARNING,
                                "Unexpected error parsing /$nodePath",
                                exception,
                            )
                            DataStreamState.Error(exception)
                        }
                    if (lastValidValue != null) {
                        when (mappedState) {
                            is DataStreamState.Success -> {
                                lastValidValue.set(mappedState.data)
                                updateFoodOrderableSignatures()
                            }
                            is DataStreamState.Error -> lastValidValue.set(null)
                            is DataStreamState.Loading -> Unit
                        }
                    }
                    trySend(mappedState)
                    onNodeResult?.invoke(request.syncGeneration, mappedState)
                }

                override fun onCancelled(error: DatabaseError) {
                    if (
                        request.syncGeneration > 0L &&
                            request.syncGeneration < syncGenerationCounter.get()
                    ) {
                        return
                    }
                    receivedFirstEvent.set(true)
                    timeoutJob?.cancel()
                    val exception = error.toException()
                    LOGGER.log(
                        Level.WARNING,
                        "Firebase listener cancelled at /$nodePath",
                        exception,
                    )
                    lastValidValue?.set(null)
                    val errorState = DataStreamState.Error(exception)
                    trySend(errorState)
                    onNodeResult?.invoke(request.syncGeneration, errorState)
                    close()
                }
            }

        ref.addValueEventListener(listener)
        awaitClose {
            timeoutJob?.cancel()
            ref.removeEventListener(listener)
        }
    }

    private fun parseCategoriesSnapshot(snapshot: DataSnapshot): DataStreamState<List<Category>> {
        if (!snapshot.exists() || snapshot.value == null) {
            return DataStreamState.Success(emptyList())
        }
        val rawRoot = snapshot.value
        if (rawRoot !is Map<*, *> && rawRoot !is List<*>) {
            return DataStreamState.Error(
                SchemaMappingException(
                    "Expected collection at /$NODE_CATEGORY, got ${rawRoot?.javaClass?.simpleName}"
                )
            )
        }
        val entries = mutableListOf<Pair<String?, CategoryDto?>>()
        for (child in snapshot.children) {
            val dto = StrictSnapshotValueParser.parseCategoryDto(child.value)
            if (dto == null) {
                LOGGER.log(
                    Level.WARNING,
                    "Failed strict raw validation for Category child key=${child.key}",
                )
            }
            entries.add(child.key to dto)
        }
        if (entries.isEmpty()) {
            return DataStreamState.Error(
                SchemaMappingException("Non-null /$NODE_CATEGORY node contained no child entries")
            )
        }
        val mapped = FoodMenuMapper.mapCategories(entries)
        if (mapped.skippedCount > 0) {
            LOGGER.log(
                Level.WARNING,
                "Skipped ${mapped.skippedCount}/${mapped.rawCount} invalid records in /$NODE_CATEGORY",
            )
        }
        if (mapped.items.isEmpty()) {
            return DataStreamState.Error(
                SchemaMappingException(
                    "All ${mapped.rawCount} records in /$NODE_CATEGORY failed schema validation"
                )
            )
        }
        return DataStreamState.Success(mapped.items)
    }

    private fun parseFoodsSnapshot(snapshot: DataSnapshot): DataStreamState<List<Food>> {
        if (!snapshot.exists() || snapshot.value == null) {
            _invalidFoodIds.value = emptySet()
            return DataStreamState.Success(emptyList())
        }
        val rawRoot = snapshot.value
        if (rawRoot !is Map<*, *> && rawRoot !is List<*>) {
            _invalidFoodIds.value = emptySet()
            return DataStreamState.Error(
                SchemaMappingException(
                    "Expected collection at /$NODE_FOODS, got ${rawRoot?.javaClass?.simpleName}"
                )
            )
        }
        val entries = mutableListOf<Pair<String?, FoodDto?>>()
        for (child in snapshot.children) {
            val dto = StrictSnapshotValueParser.parseFoodDto(child.value)
            if (dto == null) {
                LOGGER.log(
                    Level.WARNING,
                    "Failed strict raw validation for Food child key=${child.key}",
                )
            }
            entries.add(child.key to dto)
        }
        if (entries.isEmpty()) {
            _invalidFoodIds.value = emptySet()
            return DataStreamState.Error(
                SchemaMappingException("Non-null /$NODE_FOODS node contained no child entries")
            )
        }
        val mapped = FoodMenuMapper.mapFoods(entries)
        _invalidFoodIds.value = mapped.skippedKeys
        if (mapped.skippedCount > 0) {
            LOGGER.log(
                Level.WARNING,
                "Skipped ${mapped.skippedCount}/${mapped.rawCount} invalid records in /$NODE_FOODS",
            )
        }
        if (mapped.items.isEmpty()) {
            return DataStreamState.Error(
                SchemaMappingException(
                    "All ${mapped.rawCount} records in /$NODE_FOODS failed schema validation"
                )
            )
        }
        return DataStreamState.Success(mapped.items)
    }

    private fun parseStoreSettingsSnapshot(
        snapshot: DataSnapshot
    ): DataStreamState<StoreSettings?> {
        if (!snapshot.exists() || snapshot.value == null) {
            lastKnownStoreSettingsRef.set(null)
            return DataStreamState.Success(null)
        }
        val dto =
            StrictSnapshotValueParser.parseStoreSettingsDto(snapshot.value)
                ?: run {
                    LOGGER.log(
                        Level.WARNING,
                        "Failed strict raw validation at /$NODE_STORE_SETTINGS",
                    )
                    return DataStreamState.Error(
                        SchemaMappingException("Invalid raw schema at /$NODE_STORE_SETTINGS")
                    )
                }
        val mapped =
            FoodMenuMapper.mapStoreSettings(dto)
                ?: return DataStreamState.Error(
                    SchemaMappingException("Invalid schema at /$NODE_STORE_SETTINGS")
                )
        lastKnownStoreSettingsRef.set(mapped)
        return DataStreamState.Success(mapped)
    }

    internal fun parseBestSellingSnapshot(snapshot: DataSnapshot): Map<String, Long> {
        if (!snapshot.exists() || snapshot.value == null) return emptyMap()
        val counts = LinkedHashMap<String, Long>()
        for (child in snapshot.children) {
            val foodId = child.key?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val soldCount = parseBestSellingEntryCount(child.value)
            if (soldCount != null && soldCount > 0L) {
                counts[foodId] = soldCount
            }
        }
        return counts
    }

    internal companion object {
        internal fun parseBestSellingEntryCount(raw: Any?): Long? =
            when (raw) {
                is Map<*, *> -> {
                    val primary =
                        if (raw.containsKey("soldCount")) {
                            StrictSnapshotValueParser.parseExactLong(raw["soldCount"])
                        } else {
                            // Read-only backward compatibility for legacy stats formats.
                            val legacyRaw =
                                raw["totalQuantitySold"] ?: raw["quantity"] ?: raw["count"]
                            StrictSnapshotValueParser.parseExactLong(legacyRaw)
                        }
                    primary?.takeIf { it > 0L }
                }
                is Number -> StrictSnapshotValueParser.parseExactLong(raw)?.takeIf { it > 0L }
                else -> null
            }

        const val NODE_CATEGORY = "Category"
        const val NODE_FOODS = "Foods"
        const val NODE_STORE_SETTINGS = "StoreSettings"
        const val NODE_PUBLIC_STATS_BEST_SELLING = "PublicStats/BestSelling"
        const val NODE_INFO_CONNECTED = ".info/connected"
        const val NODE_INFO_SERVER_TIME_OFFSET = ".info/serverTimeOffset"
        const val DEFAULT_STOP_TIMEOUT_MILLIS = 5_000L
        const val DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS = 10_000L
        const val DEFAULT_HALF_OPEN_RECONNECT_THRESHOLD_MILLIS = 3_000L
        const val DEFAULT_CART_VERIFY_TIMEOUT_MILLIS = 4_000L
        const val DEFAULT_RECONNECT_COOLDOWN_MILLIS = 1_500L
        val LOGGER: Logger = Logger.getLogger(FoodRepositoryImpl::class.java.simpleName)
    }
}
