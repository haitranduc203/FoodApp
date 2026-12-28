package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.SessionWriteGuard

sealed interface ServerAllOrdersFetchResult {
    /**
     * Authoritative HTTP 200 response directly from Firebase RTDB server (bypassing SDK cache).
     * When [malformedCount] > 0, at least one child node under `/Orders` failed strict schema
     * parsing, so callers writing `PublicStats/BestSelling` MUST preserve the existing table rather
     * than overwriting with potentially incomplete totals.
     */
    data class Success(val orders: List<Order>, val malformedCount: Int = 0) :
        ServerAllOrdersFetchResult

    data class Error(val code: OrderErrorCode, val detail: String? = null) :
        ServerAllOrdersFetchResult
}

sealed interface BestSellingWriteResult {
    data class Success(val writtenFoodCount: Int, val clearedTable: Boolean) :
        BestSellingWriteResult

    data object Unauthorized : BestSellingWriteResult

    data object Offline : BestSellingWriteResult

    data class Failure(val code: OrderErrorCode, val detail: String? = null) :
        BestSellingWriteResult
}

interface StatisticsRepository {
    /**
     * Performs a server-authoritative, cache-bypassing read of the full `/Orders` collection using
     * the verified Admin's fresh Firebase ID token.
     */
    suspend fun fetchAllOrdersFromServer(expectedAdminUid: String): ServerAllOrdersFetchResult

    /**
     * Atomically replaces the entire `PublicStats/BestSelling` tree in a single `setValue(...)`
     * call matching schema `{ foodId: { soldCount: Long } }`, or clears it with `setValue(null)`
     * when [bestSellingCounts] is empty. Enforces [sessionWriteGuard] synchronously right before
     * handing the write to Firebase SDK.
     */
    suspend fun replaceBestSellingStats(
        bestSellingCounts: Map<String, Long>,
        expectedAdminUid: String,
        sessionWriteGuard: SessionWriteGuard,
    ): BestSellingWriteResult
}
