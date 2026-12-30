package com.example.foodapp.core.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodSharedImageOrigin
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.MotionTransitionPlan
import com.example.foodapp.core.ui.motion.resolveSessionTransitionPlan
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.address.AddressBookRoute
import com.example.foodapp.feature.admin.AdminAnalyticsRoute
import com.example.foodapp.feature.admin.AdminDashboardRoute
import com.example.foodapp.feature.admin.AdminMenuRoute
import com.example.foodapp.feature.admin.AdminNavTab
import com.example.foodapp.feature.admin.AdminOrdersRoute
import com.example.foodapp.feature.admin.AdminStoreSettingsRoute
import com.example.foodapp.feature.auth.ChangePasswordRoute
import com.example.foodapp.feature.auth.ForgotPasswordRoute
import com.example.foodapp.feature.auth.LoginRoute
import com.example.foodapp.feature.auth.RegisterRoute
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.checkout.CheckoutRoute
import com.example.foodapp.feature.favorite.FavoritesRoute
import com.example.foodapp.feature.fooddetail.FoodDetailRoute
import com.example.foodapp.feature.home.BOTTOM_NAV_CART
import com.example.foodapp.feature.home.BOTTOM_NAV_FAVORITE
import com.example.foodapp.feature.home.BOTTOM_NAV_HOME
import com.example.foodapp.feature.home.BOTTOM_NAV_ORDER
import com.example.foodapp.feature.home.BOTTOM_NAV_PROFILE
import com.example.foodapp.feature.home.HomeRoute
import com.example.foodapp.feature.itemlist.ItemListRoute
import com.example.foodapp.feature.notification.NotificationsRoute
import com.example.foodapp.feature.order.CustomerOrdersRoute
import com.example.foodapp.feature.order.OrderDetailRoute
import com.example.foodapp.feature.order.OrderSuccessRoute
import com.example.foodapp.feature.profile.ProfileRoute
import com.example.foodapp.feature.search.SearchRoute

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    sessionViewModel: SessionViewModel = hiltViewModel(),
) {
    val sessionState by sessionViewModel.sessionState.collectAsStateWithLifecycle()
    val sessionGeneration by sessionViewModel.sessionGeneration.collectAsStateWithLifecycle()
    val isSessionActionBusy by sessionViewModel.isActionInProgress.collectAsStateWithLifecycle()
    val unreadNotificationCount by
        sessionViewModel.unreadNotificationCount.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val motionConfig = LocalFoodAppMotion.current

    val currentMotionSession =
        remember(sessionState, sessionGeneration) {
            MotionSessionKey(
                ownerKey = UserSessionManager.sessionIdentityKey(sessionState),
                sessionGeneration = sessionGeneration,
            )
        }
    val committedSessionHolder = remember { arrayOf<MotionSessionKey?>(currentMotionSession) }
    val shouldInstantCutSession =
        resolveSessionTransitionPlan(
            previousSession = committedSessionHolder[0],
            currentSession = currentMotionSession,
            motionConfig = motionConfig,
        ) == MotionTransitionPlan.INSTANT_CUT
    SideEffect { committedSessionHolder[0] = currentMotionSession }
    val latestMotionConfig by rememberUpdatedState(motionConfig)
    val latestInstantCutSession by rememberUpdatedState(shouldInstantCutSession)

    LaunchedEffect(sessionViewModel, resources) {
        sessionViewModel.sessionEvents.collect { event ->
            val message =
                when (event) {
                    SessionEvent.SessionExpired -> {
                        navController.navigateClearingBackStack(Screen.Home.route)
                        resources.getString(R.string.session_expired_message)
                    }
                    SessionEvent.SignedOut -> {
                        navController.navigateClearingBackStack(Screen.Home.route)
                        resources.getString(R.string.session_signed_out_message)
                    }
                    SessionEvent.AdminRoleRevoked -> {
                        navController.navigateClearingBackStack(Screen.Home.route)
                        resources.getString(R.string.session_admin_role_revoked)
                    }
                    is SessionEvent.GuestCartMerged ->
                        resources.getString(
                            R.string.cart_merge_success,
                            event.mergedLineCount,
                            event.mergedTotalQuantity,
                        )
                }
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route

    // Enforce strict role-based navigation and clean back stack across auth transitions.
    LaunchedEffect(sessionState, currentRoute) {
        when (sessionState) {
            is UserSessionState.Admin -> {
                val allowedForAdmin =
                    currentRoute == Screen.AdminDashboard.route ||
                        currentRoute == Screen.AdminOrders.route ||
                        currentRoute == Screen.AdminMenu.route ||
                        currentRoute == Screen.AdminAnalytics.route ||
                        currentRoute == Screen.AdminStoreSettings.route ||
                        currentRoute == Screen.OrderDetail.route ||
                        currentRoute == Screen.Notifications.route ||
                        currentRoute == Screen.ChangePassword.route
                if (currentRoute != null && !allowedForAdmin) {
                    navController.navigateClearingBackStack(Screen.AdminDashboard.route)
                }
            }

            is UserSessionState.Customer -> {
                if (
                    currentRoute == Screen.AdminDashboard.route ||
                        currentRoute == Screen.AdminOrders.route ||
                        currentRoute == Screen.AdminMenu.route ||
                        currentRoute == Screen.AdminAnalytics.route ||
                        currentRoute == Screen.AdminStoreSettings.route
                ) {
                    navController.navigateClearingBackStack(Screen.Home.route)
                }
            }

            UserSessionState.Guest -> {
                val protectedForGuest =
                    currentRoute == Screen.AdminDashboard.route ||
                        currentRoute == Screen.AdminOrders.route ||
                        currentRoute == Screen.AdminMenu.route ||
                        currentRoute == Screen.AdminAnalytics.route ||
                        currentRoute == Screen.AdminStoreSettings.route ||
                        currentRoute == Screen.Addresses.route ||
                        currentRoute == Screen.ChangePassword.route ||
                        currentRoute == Screen.Checkout.route ||
                        currentRoute == Screen.Orders.route ||
                        currentRoute == Screen.OrderSuccess.route ||
                        currentRoute == Screen.OrderDetail.route ||
                        currentRoute == Screen.Favorites.route ||
                        currentRoute == Screen.Notifications.route
                if (protectedForGuest) {
                    navController.navigateClearingBackStack(Screen.Home.route)
                }
            }

            UserSessionState.Initializing,
            is UserSessionState.VerifyingRole,
            is UserSessionState.RoleVerificationFailed -> Unit
        }
    }

    fun handleAuthSuccess(role: UserRole, redirect: String) {
        if (role == UserRole.ADMIN) {
            navController.navigateClearingBackStack(Screen.AdminDashboard.route)
            return
        }
        val poppedAuth =
            navController.popBackStack(route = Screen.Login.route, inclusive = true) ||
                navController.popBackStack(route = Screen.Register.route, inclusive = true)
        when (redirect) {
            Screen.REDIRECT_CART -> navController.navigateToCartSingleTop()
            Screen.REDIRECT_CHECKOUT ->
                navController.navigate(Screen.Checkout.route) { launchSingleTop = true }
            Screen.REDIRECT_ORDERS ->
                navController.navigate(Screen.Orders.route) { launchSingleTop = true }
            Screen.REDIRECT_FAVORITES ->
                navController.navigate(Screen.Favorites.route) { launchSingleTop = true }
            Screen.REDIRECT_NOTIFICATIONS ->
                navController.navigate(Screen.Notifications.route) { launchSingleTop = true }
            Screen.REDIRECT_ADDRESSES ->
                navController.navigate(Screen.Addresses.route) { launchSingleTop = true }
            Screen.REDIRECT_PROFILE ->
                navController.navigate(Screen.Profile.route) { launchSingleTop = true }
            else -> {
                if (!poppedAuth) {
                    navController.navigateClearingBackStack(Screen.Home.route)
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (val state = sessionState) {
            UserSessionState.Initializing -> {
                SessionLoadingScreen(messageResId = R.string.session_initializing)
            }

            is UserSessionState.VerifyingRole -> {
                SessionLoadingScreen(messageResId = R.string.session_verifying_role)
            }

            is UserSessionState.RoleVerificationFailed -> {
                RoleVerificationErrorScreen(
                    email = state.user.email,
                    error = state.error,
                    isBusy = isSessionActionBusy,
                    onRetry = sessionViewModel::retryRoleVerification,
                    onSignOut = sessionViewModel::signOut,
                )
            }

            UserSessionState.Guest,
            is UserSessionState.Customer,
            is UserSessionState.Admin -> {
                val startDestination =
                    if (state is UserSessionState.Admin) {
                        Screen.AdminDashboard.route
                    } else {
                        Screen.Home.route
                    }

                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        NavHost(
                            navController = navController,
                            startDestination = startDestination,
                            modifier = Modifier.fillMaxSize(),
                            enterTransition = {
                                val cfg = latestMotionConfig
                                if (!cfg.isMotionEnabled || latestInstantCutSession) {
                                    EnterTransition.None
                                } else if (
                                    isAdminPeerTabRoute(initialState.destination.route) &&
                                        isAdminPeerTabRoute(targetState.destination.route)
                                ) {
                                    fadeIn(
                                        tween(
                                            durationMillis = FoodAppMotionDurations.SELECTION_MS,
                                            easing = FoodAppMotionEasings.Standard,
                                        )
                                    )
                                } else {
                                    fadeIn(
                                        tween(
                                            durationMillis = FoodAppMotionDurations.NAVIGATION_MS,
                                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                                        )
                                    ) +
                                        slideInHorizontally(
                                            tween(
                                                durationMillis =
                                                    FoodAppMotionDurations.NAVIGATION_MS,
                                                easing = FoodAppMotionEasings.EmphasizedDecelerate,
                                            )
                                        ) { fullWidth ->
                                            (fullWidth * 0.06f).toInt()
                                        }
                                }
                            },
                            exitTransition = {
                                val cfg = latestMotionConfig
                                if (!cfg.isMotionEnabled || latestInstantCutSession) {
                                    ExitTransition.None
                                } else if (
                                    isAdminPeerTabRoute(initialState.destination.route) &&
                                        isAdminPeerTabRoute(targetState.destination.route)
                                ) {
                                    fadeOut(
                                        tween(
                                            durationMillis =
                                                FoodAppMotionDurations.SELECTION_MIN_MS,
                                            easing = FoodAppMotionEasings.Standard,
                                        )
                                    )
                                } else {
                                    fadeOut(
                                        tween(
                                            durationMillis = FoodAppMotionDurations.SELECTION_MS,
                                            easing = FoodAppMotionEasings.EmphasizedAccelerate,
                                        )
                                    ) +
                                        slideOutHorizontally(
                                            tween(
                                                durationMillis =
                                                    FoodAppMotionDurations.SELECTION_MS,
                                                easing = FoodAppMotionEasings.EmphasizedAccelerate,
                                            )
                                        ) { fullWidth ->
                                            -(fullWidth * 0.04f).toInt()
                                        }
                                }
                            },
                            popEnterTransition = {
                                val cfg = latestMotionConfig
                                if (!cfg.isMotionEnabled || latestInstantCutSession) {
                                    EnterTransition.None
                                } else {
                                    fadeIn(
                                        tween(
                                            durationMillis = 260,
                                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                                        )
                                    ) +
                                        slideInHorizontally(
                                            tween(
                                                durationMillis = 260,
                                                easing = FoodAppMotionEasings.EmphasizedDecelerate,
                                            )
                                        ) { fullWidth ->
                                            -(fullWidth * 0.04f).toInt()
                                        }
                                }
                            },
                            popExitTransition = {
                                val cfg = latestMotionConfig
                                if (!cfg.isMotionEnabled || latestInstantCutSession) {
                                    ExitTransition.None
                                } else {
                                    fadeOut(
                                        tween(
                                            durationMillis = FoodAppMotionDurations.SELECTION_MS,
                                            easing = FoodAppMotionEasings.EmphasizedAccelerate,
                                        )
                                    ) +
                                        slideOutHorizontally(
                                            tween(
                                                durationMillis =
                                                    FoodAppMotionDurations.SELECTION_MS,
                                                easing = FoodAppMotionEasings.EmphasizedAccelerate,
                                            )
                                        ) { fullWidth ->
                                            (fullWidth * 0.06f).toInt()
                                        }
                                }
                            },
                        ) {
                            composable(route = Screen.Home.route) {
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    HomeRoute(
                                        selectedBottomTab = resolveCustomerBottomTab(currentRoute),
                                        onOpenItems = { id, title ->
                                            navController.navigate(Screen.Items.path(id, title))
                                        },
                                        onOpenDetail = { foodId ->
                                            navController.navigate(
                                                Screen.Detail.path(
                                                    foodId = foodId,
                                                    origin = FoodSharedImageOrigin.HOME_FEATURED,
                                                )
                                            )
                                        },
                                        onOpenDetailFromOrigin = { foodId, origin ->
                                            navController.navigate(
                                                Screen.Detail.path(foodId = foodId, origin = origin)
                                            )
                                        },
                                        onOpenSearch = {
                                            navController.navigate(Screen.Search.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOpenCart = { navController.navigateToCartSingleTop() },
                                        onOpenFavorites = {
                                            if (sessionState is UserSessionState.Guest) {
                                                navController.navigate(
                                                    Screen.Login.path(
                                                        redirect = Screen.REDIRECT_FAVORITES,
                                                        reason = Screen.REASON_FAVORITE,
                                                    )
                                                )
                                            } else {
                                                navController.navigate(Screen.Favorites.route) {
                                                    launchSingleTop = true
                                                }
                                            }
                                        },
                                        onOpenOrders = {
                                            if (sessionState is UserSessionState.Guest) {
                                                navController.navigate(
                                                    Screen.Login.path(
                                                        redirect = Screen.REDIRECT_ORDERS,
                                                        reason = Screen.REASON_ORDER,
                                                    )
                                                )
                                            } else {
                                                navController.navigate(Screen.Orders.route) {
                                                    launchSingleTop = true
                                                }
                                            }
                                        },
                                        onOpenProfile = {
                                            navController.navigate(Screen.Profile.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        unreadNotificationCount = unreadNotificationCount,
                                        onOpenNotifications = {
                                            if (sessionState is UserSessionState.Guest) {
                                                navController.navigate(
                                                    Screen.Login.path(
                                                        redirect = Screen.REDIRECT_NOTIFICATIONS,
                                                        reason = Screen.REASON_NOTIFICATIONS,
                                                    )
                                                )
                                            } else {
                                                navController.navigate(Screen.Notifications.route) {
                                                    launchSingleTop = true
                                                }
                                            }
                                        },
                                        onRequireLoginForFavorite = {
                                            navController.navigate(
                                                Screen.Login.path(reason = Screen.REASON_FAVORITE)
                                            )
                                        },
                                    )
                                }
                            }

                            composable(route = Screen.Search.route) {
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    SearchRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onOpenDetail = { foodId ->
                                            navController.navigate(
                                                Screen.Detail.path(
                                                    foodId = foodId,
                                                    origin = FoodSharedImageOrigin.SEARCH,
                                                )
                                            )
                                        },
                                        onRequireLoginForFavorite = {
                                            navController.navigate(
                                                Screen.Login.path(reason = Screen.REASON_FAVORITE)
                                            )
                                        },
                                    )
                                }
                            }

                            composable(route = Screen.Favorites.route) {
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    if (sessionState is UserSessionState.Customer) {
                                        FavoritesRoute(
                                            onBackClick = { navController.navigateUp() },
                                            onOpenDetail = { foodId ->
                                                navController.navigate(
                                                    Screen.Detail.path(
                                                        foodId = foodId,
                                                        origin = FoodSharedImageOrigin.FAVORITES,
                                                    )
                                                )
                                            },
                                            onExploreMenu = {
                                                navController.navigate(Screen.Search.route) {
                                                    launchSingleTop = true
                                                }
                                            },
                                        )
                                    } else {
                                        SessionLoadingScreen(
                                            messageResId = R.string.session_verifying_role
                                        )
                                    }
                                }
                            }

                            composable(
                                route = Screen.Items.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.Items.ARG_ID) {
                                            type = NavType.StringType
                                        },
                                        navArgument(Screen.Items.ARG_TITLE) {
                                            type = NavType.StringType
                                        },
                                    ),
                            ) { backStackEntry ->
                                val fallbackTitle =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Items.ARG_TITLE)
                                        .orEmpty()
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    ItemListRoute(
                                        fallbackTitle = fallbackTitle,
                                        onBackClick = { navController.navigateUp() },
                                        onOpenDetail = { foodId ->
                                            navController.navigate(
                                                Screen.Detail.path(
                                                    foodId = foodId,
                                                    origin = FoodSharedImageOrigin.ITEM_LIST,
                                                )
                                            )
                                        },
                                    )
                                }
                            }

                            composable(
                                route = Screen.Detail.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.Detail.ARG_FOOD_ID) {
                                            type = NavType.StringType
                                        },
                                        navArgument(Screen.Detail.ARG_ORIGIN) {
                                            type = NavType.StringType
                                            defaultValue = FoodSharedImageOrigin.DEFAULT
                                        },
                                    ),
                            ) { backStackEntry ->
                                val sharedImageOrigin =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Detail.ARG_ORIGIN)
                                        .orEmpty()
                                        .ifBlank { FoodSharedImageOrigin.DEFAULT }
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    FoodDetailRoute(
                                        sharedImageOrigin = sharedImageOrigin,
                                        onBackClick = { navController.navigateUp() },
                                        onOpenDetail = { nextFoodId ->
                                            navController.navigate(
                                                Screen.Detail.path(
                                                    foodId = nextFoodId,
                                                    origin =
                                                        FoodSharedImageOrigin.DETAIL_RECOMMENDED,
                                                )
                                            )
                                        },
                                        onOpenCart = { navController.navigateToCartSingleTop() },
                                        onRequireLoginForFavorite = {
                                            navController.navigate(
                                                Screen.Login.path(reason = Screen.REASON_FAVORITE)
                                            )
                                        },
                                    )
                                }
                            }

                            composable(route = Screen.Cart.route) {
                                val cartRecoveryUiState by
                                    sessionViewModel.cartRecoveryUiState
                                        .collectAsStateWithLifecycle()
                                val activePendingOrderId by
                                    sessionViewModel.activePendingCheckoutOrderId
                                        .collectAsStateWithLifecycle()
                                CartRoute(
                                    onBackClick = { navController.navigateUp() },
                                    onBackToMenu = {
                                        val poppedToHome =
                                            navController.popBackStack(
                                                route = Screen.Home.route,
                                                inclusive = false,
                                            )
                                        if (!poppedToHome) {
                                            navController.navigateUp()
                                        }
                                    },
                                    onLoginForCheckout = {
                                        navController.navigate(
                                            Screen.Login.path(
                                                redirect = Screen.REDIRECT_CHECKOUT,
                                                reason = Screen.REASON_ORDER,
                                            )
                                        )
                                    },
                                    onProceedToCheckout = {
                                        navController.navigate(Screen.Checkout.route) {
                                            launchSingleTop = true
                                        }
                                    },
                                    activePendingCheckoutOrderId = activePendingOrderId,
                                    onOpenPendingCheckoutRecovery = {
                                        navController.navigate(Screen.Checkout.route) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onRetryGuestCartMerge = sessionViewModel::retryGuestCartMerge,
                                    onDiscardPendingGuestCart =
                                        sessionViewModel::discardPendingGuestCart,
                                    onDismissMergeNotice = sessionViewModel::dismissMergeNotice,
                                    cartIsolationState = cartRecoveryUiState.isolationState,
                                    cartRecoveryDialogContextKey =
                                        cartRecoveryUiState.dialogContextKey,
                                    isCartRecoveryInProgress = cartRecoveryUiState.isInProgress,
                                    cartRecoveryErrorResId = cartRecoveryUiState.errorMessageResId,
                                    onRetryCartIsolationRecovery =
                                        sessionViewModel::retryCartIsolationRecovery,
                                    onConfirmResetUnreadableCartLock = {
                                        sessionViewModel.resetUnreadableCartIsolationLock()
                                    },
                                    onConfirmResetUnreadableCartLockWithContext =
                                        sessionViewModel::resetUnreadableCartIsolationLock,
                                    onDismissCartRecoveryError =
                                        sessionViewModel::dismissCartRecoveryError,
                                )
                            }

                            composable(route = Screen.Checkout.route) {
                                if (sessionState is UserSessionState.Customer) {
                                    CheckoutRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onBackToCart = {
                                            val poppedToCart =
                                                navController.popBackStack(
                                                    route = Screen.Cart.route,
                                                    inclusive = false,
                                                )
                                            if (!poppedToCart) {
                                                navController.navigateToCartSingleTop()
                                            }
                                        },
                                        onManageAddresses = {
                                            navController.navigate(Screen.Addresses.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOrderCreated = { orderId ->
                                            navController.navigate(
                                                Screen.OrderSuccess.path(orderId)
                                            ) {
                                                popUpTo(Screen.Checkout.route) { inclusive = true }
                                                launchSingleTop = true
                                            }
                                        },
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(
                                route = Screen.OrderSuccess.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.OrderSuccess.ARG_ORDER_ID) {
                                            type = NavType.StringType
                                        }
                                    ),
                            ) {
                                if (sessionState is UserSessionState.Customer) {
                                    OrderSuccessRoute(
                                        onTrackOrder = { orderId ->
                                            navController.navigate(
                                                Screen.OrderDetail.path(orderId)
                                            ) {
                                                popUpTo(Screen.OrderSuccess.route) {
                                                    inclusive = true
                                                }
                                                launchSingleTop = true
                                            }
                                        },
                                        onContinueShopping = {
                                            navController.navigateClearingBackStack(
                                                Screen.Home.route
                                            )
                                        },
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.Orders.route) {
                                if (sessionState is UserSessionState.Customer) {
                                    CustomerOrdersRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onOpenOrderDetail = { orderId ->
                                            navController.navigate(
                                                Screen.OrderDetail.path(orderId)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onNavigateToCart = {
                                            navController.navigateToCartSingleTop()
                                        },
                                        sessionKey = currentMotionSession,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.Notifications.route) {
                                if (
                                    sessionState is UserSessionState.Customer ||
                                        sessionState is UserSessionState.Admin
                                ) {
                                    NotificationsRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onOpenOrderDetail = { orderId ->
                                            navController.navigate(
                                                Screen.OrderDetail.path(orderId)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        },
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(
                                route = Screen.OrderDetail.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.OrderDetail.ARG_ORDER_ID) {
                                            type = NavType.StringType
                                        }
                                    ),
                            ) {
                                if (
                                    sessionState is UserSessionState.Customer ||
                                        sessionState is UserSessionState.Admin
                                ) {
                                    val homeTarget =
                                        if (sessionState is UserSessionState.Admin) {
                                            Screen.AdminDashboard.route
                                        } else {
                                            Screen.Home.route
                                        }
                                    OrderDetailRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onBackToHome = {
                                            navController.navigateClearingBackStack(homeTarget)
                                        },
                                        onNavigateToCart = {
                                            navController.navigateToCartSingleTop()
                                        },
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(
                                route = Screen.Login.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.Login.ARG_REDIRECT) {
                                            type = NavType.StringType
                                            defaultValue = Screen.REDIRECT_NONE
                                        },
                                        navArgument(Screen.Login.ARG_REASON) {
                                            type = NavType.StringType
                                            defaultValue = Screen.REASON_NONE
                                        },
                                    ),
                            ) { backStackEntry ->
                                val redirect =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Login.ARG_REDIRECT)
                                        .orEmpty()
                                val reason =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Login.ARG_REASON)
                                        .orEmpty()
                                val noticeResId =
                                    when (reason) {
                                        Screen.REASON_FAVORITE -> R.string.auth_required_favorite
                                        Screen.REASON_ORDER -> R.string.auth_required_order
                                        Screen.REASON_ADDRESS -> R.string.auth_required_address
                                        Screen.REASON_NOTIFICATIONS ->
                                            R.string.auth_redirect_notifications_notice
                                        else -> null
                                    }
                                LoginRoute(
                                    noticeMessageResId = noticeResId,
                                    onBackClick = { navController.navigateUp() },
                                    onAuthenticated = { role -> handleAuthSuccess(role, redirect) },
                                    onOpenRegister = {
                                        navController.navigate(
                                            Screen.Register.path(redirect = redirect)
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenForgotPassword = { email ->
                                        navController.navigate(
                                            Screen.ForgotPassword.path(email = email)
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                )
                            }

                            composable(
                                route = Screen.Register.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.Register.ARG_REDIRECT) {
                                            type = NavType.StringType
                                            defaultValue = Screen.REDIRECT_NONE
                                        }
                                    ),
                            ) { backStackEntry ->
                                val redirect =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Register.ARG_REDIRECT)
                                        .orEmpty()
                                RegisterRoute(
                                    onBackClick = { navController.navigateUp() },
                                    onAuthenticated = { role -> handleAuthSuccess(role, redirect) },
                                    onOpenLogin = {
                                        val poppedToLogin =
                                            navController.popBackStack(
                                                route = Screen.Login.route,
                                                inclusive = false,
                                            )
                                        if (!poppedToLogin) {
                                            navController.navigate(
                                                Screen.Login.path(redirect = redirect)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                )
                            }

                            composable(
                                route = Screen.ForgotPassword.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.ForgotPassword.ARG_EMAIL) {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        }
                                    ),
                            ) { backStackEntry ->
                                val initialEmail =
                                    backStackEntry.arguments
                                        ?.getString(Screen.ForgotPassword.ARG_EMAIL)
                                        .orEmpty()
                                ForgotPasswordRoute(
                                    initialEmail = initialEmail,
                                    onBackClick = { navController.navigateUp() },
                                )
                            }

                            composable(route = Screen.Profile.route) {
                                ProfileRoute(
                                    onBackClick = { navController.navigateUp() },
                                    onOpenLogin = {
                                        navController.navigate(
                                            Screen.Login.path(redirect = Screen.REDIRECT_PROFILE)
                                        )
                                    },
                                    onOpenRegister = {
                                        navController.navigate(
                                            Screen.Register.path(redirect = Screen.REDIRECT_PROFILE)
                                        )
                                    },
                                    onOpenAddresses = {
                                        if (sessionState is UserSessionState.Customer) {
                                            navController.navigate(Screen.Addresses.route) {
                                                launchSingleTop = true
                                            }
                                        } else {
                                            navController.navigate(
                                                Screen.Login.path(
                                                    redirect = Screen.REDIRECT_ADDRESSES,
                                                    reason = Screen.REASON_ADDRESS,
                                                )
                                            )
                                        }
                                    },
                                    onOpenChangePassword = {
                                        if (
                                            sessionState is UserSessionState.Customer ||
                                                sessionState is UserSessionState.Admin
                                        ) {
                                            navController.navigate(Screen.ChangePassword.route) {
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                )
                            }

                            composable(route = Screen.Addresses.route) {
                                if (sessionState is UserSessionState.Customer) {
                                    AddressBookRoute(onBackClick = { navController.navigateUp() })
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.ChangePassword.route) {
                                if (
                                    sessionState is UserSessionState.Customer ||
                                        sessionState is UserSessionState.Admin
                                ) {
                                    ChangePasswordRoute(
                                        onBackClick = { navController.navigateUp() }
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            val navigateToAdminTab: (AdminNavTab) -> Unit = { tab ->
                                val targetRoute =
                                    when (tab) {
                                        AdminNavTab.DASHBOARD -> Screen.AdminDashboard.route
                                        AdminNavTab.ORDERS -> Screen.AdminOrders.route
                                        AdminNavTab.MENU -> Screen.AdminMenu.route
                                        AdminNavTab.ANALYTICS -> Screen.AdminAnalytics.route
                                        AdminNavTab.SETTINGS -> Screen.AdminStoreSettings.route
                                    }
                                if (targetRoute == Screen.AdminDashboard.route) {
                                    val popped =
                                        navController.popBackStack(
                                            route = Screen.AdminDashboard.route,
                                            inclusive = false,
                                        )
                                    if (!popped) {
                                        navController.navigate(Screen.AdminDashboard.route) {
                                            launchSingleTop = true
                                        }
                                    }
                                } else {
                                    navController.navigate(targetRoute) {
                                        popUpTo(Screen.AdminDashboard.route) { saveState = false }
                                        launchSingleTop = true
                                    }
                                }
                            }

                            composable(route = Screen.AdminDashboard.route) {
                                val adminState = sessionState as? UserSessionState.Admin
                                if (adminState != null) {
                                    AdminDashboardRoute(
                                        adminSession = adminState,
                                        isActionInProgress = isSessionActionBusy,
                                        unreadNotificationCount = unreadNotificationCount,
                                        onOpenOrders = { navigateToAdminTab(AdminNavTab.ORDERS) },
                                        onOpenMenu = { navigateToAdminTab(AdminNavTab.MENU) },
                                        onOpenAnalytics = {
                                            navigateToAdminTab(AdminNavTab.ANALYTICS)
                                        },
                                        onOpenStoreSettings = {
                                            navigateToAdminTab(AdminNavTab.SETTINGS)
                                        },
                                        onOpenNotifications = {
                                            navController.navigate(Screen.Notifications.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOpenChangePassword = {
                                            navController.navigate(Screen.ChangePassword.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onSignOut = {
                                            sessionViewModel.signOut()
                                            navController.navigateClearingBackStack(
                                                Screen.Home.route
                                            )
                                        },
                                        onSelectAdminTab = navigateToAdminTab,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.AdminOrders.route) {
                                if (sessionState is UserSessionState.Admin) {
                                    AdminOrdersRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onOpenOrderDetail = { orderId ->
                                            navController.navigate(
                                                Screen.OrderDetail.path(orderId)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onSelectAdminTab = navigateToAdminTab,
                                        sessionKey = currentMotionSession,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.AdminMenu.route) {
                                if (sessionState is UserSessionState.Admin) {
                                    AdminMenuRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onSelectAdminTab = navigateToAdminTab,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.AdminAnalytics.route) {
                                if (sessionState is UserSessionState.Admin) {
                                    AdminAnalyticsRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onSelectAdminTab = navigateToAdminTab,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }

                            composable(route = Screen.AdminStoreSettings.route) {
                                if (sessionState is UserSessionState.Admin) {
                                    AdminStoreSettingsRoute(
                                        onBackClick = { navController.navigateUp() },
                                        onSelectAdminTab = navigateToAdminTab,
                                    )
                                } else {
                                    SessionLoadingScreen(
                                        messageResId = R.string.session_verifying_role
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FoodAppAnimatedSnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            motionConfig = motionConfig,
        )
    }
}

private fun isAdminPeerTabRoute(route: String?): Boolean =
    route == Screen.AdminDashboard.route ||
        route == Screen.AdminOrders.route ||
        route == Screen.AdminMenu.route ||
        route == Screen.AdminAnalytics.route ||
        route == Screen.AdminStoreSettings.route

internal fun resolveCustomerBottomTab(route: String?): String =
    when (route) {
        Screen.Cart.route -> BOTTOM_NAV_CART
        Screen.Favorites.route -> BOTTOM_NAV_FAVORITE
        Screen.Orders.route -> BOTTOM_NAV_ORDER
        Screen.Profile.route -> BOTTOM_NAV_PROFILE
        else -> BOTTOM_NAV_HOME
    }

internal fun NavHostController.navigateToCartSingleTop() {
    if (currentDestination?.route == Screen.Cart.route) return
    navigate(Screen.Cart.route) { launchSingleTop = true }
}

internal fun NavHostController.navigateClearingBackStack(targetRoute: String) {
    navigate(targetRoute) {
        popUpTo(0) { inclusive = true }
        launchSingleTop = true
    }
}
