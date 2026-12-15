package com.example.foodapp.core.ui

import androidx.annotation.StringRes
import com.example.foodapp.R
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.StoreSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

sealed interface StoreSettingsUiState {
    data object Loading : StoreSettingsUiState

    data class Success(val settings: StoreSettings) : StoreSettingsUiState

    data object Empty : StoreSettingsUiState

    data class Error(
        @get:StringRes @param:StringRes val messageResId: Int,
        val lastKnownAcceptingOrders: Boolean? = null,
    ) : StoreSettingsUiState
}

/**
 * Maps the shared [StoreSettings] data stream into a 4-branch UI state while reading the latest
 * known `isAcceptingOrders` status dynamically on every subscription and error emission.
 *
 * This guarantees that when `SharingStarted.WhileSubscribed(5_000L)` stops and later restarts
 * upstream collection (e.g., returning to Home from Detail or foregrounding the app after >5s with
 * the same PID), the UI reflects the freshest verified status from the repository instead of a
 * stale value captured when the ViewModel was first constructed.
 */
fun Flow<DataStreamState<StoreSettings?>>.toStoreSettingsUiState(
    lastKnownAcceptingOrdersProvider: (() -> Boolean?)? = null
): Flow<StoreSettingsUiState> = flow {
    var localLastKnownAccepting: Boolean? = lastKnownAcceptingOrdersProvider?.invoke()
    collect { streamState ->
        val nextState =
            when (streamState) {
                is DataStreamState.Loading -> StoreSettingsUiState.Loading

                is DataStreamState.Success -> {
                    val settings = streamState.data
                    if (settings == null) {
                        localLastKnownAccepting = null
                        StoreSettingsUiState.Empty
                    } else {
                        localLastKnownAccepting = settings.isAcceptingOrders
                        StoreSettingsUiState.Success(settings)
                    }
                }

                is DataStreamState.Error -> {
                    val latestAccepting =
                        if (lastKnownAcceptingOrdersProvider != null) {
                            lastKnownAcceptingOrdersProvider.invoke()
                        } else {
                            localLastKnownAccepting
                        }
                    StoreSettingsUiState.Error(
                        messageResId = R.string.error_load_store_settings,
                        lastKnownAcceptingOrders = latestAccepting,
                    )
                }
            }
        emit(nextState)
    }
}
