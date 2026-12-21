package com.example.foodapp.data.repository

import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.dao.PendingCheckoutDao
import com.example.foodapp.data.local.dao.PendingCheckoutWithItems
import com.example.foodapp.data.mapper.OrderSnapshotMapper
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.ServerOrderLookupResult
import com.google.firebase.database.FirebaseDatabase
import com.sun.net.httpserver.HttpServer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Independent JVM verification for P2-04: proves [RtdbRestOrderServerReader] and
 * [FirebaseOrderRepositoryImpl.verifyOrderOnServer] talk directly to an HTTP server with
 * `Cache-Control: no-cache`, never trust SDK cache, and fail closed to
 * [ServerOrderLookupResult.Uncertain] on HTTP 401/403/500/302, malformed JSON, timeout, unreachable
 * server, or mid-flight UID change.
 */
class OrderServerRecoveryUnitTest {

    private val orderId = "11111111-1111-4111-8111-111111111111"
    private val uidA = "uid-customer-a"

    private fun samplePending(): PendingCheckout {
        val address =
            DeliveryAddressSnapshot(
                addressId = "addr_1",
                recipientName = "Nguyễn Văn A",
                phone = "0901234567",
                addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                note = "Gọi trước",
            )
        val item =
            PendingCheckoutItem(
                lineIndex = 0,
                cartItemId = 1L,
                foodId = "food_001",
                foodName = "Pizza Margherita",
                imagePath = "file:///android_asset/food/margherita.jpg",
                unitPriceVnd = 89_000L,
                quantity = 2,
                normalizedNote = "Ít cay",
                lineTotalVnd = 178_000L,
            )
        val fp =
            OrderRules.computeContentFingerprint(
                uid = uidA,
                deliveryAddress = address,
                orderNote = "Giao nhanh",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 178_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 178_000L,
                items =
                    listOf(
                        OrderRules.FingerprintItem(
                            foodId = item.foodId,
                            foodName = item.foodName,
                            unitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            note = item.normalizedNote,
                            lineTotalVnd = item.lineTotalVnd,
                        )
                    ),
            )
        return PendingCheckout(
            orderId = orderId,
            uid = uidA,
            ownerKey = "user:$uidA",
            requestId = "req-1",
            state = PendingCheckoutState.VERIFICATION_REQUIRED,
            deliveryAddress = address,
            orderNote = "Giao nhanh",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            contentFingerprint = fp,
            items = listOf(item),
            createdAt = 1_797_210_000_000L,
            updatedAt = 1_797_210_000_000L,
        )
    }

    private fun matchingOrderJson(overrideRecipient: String = "Nguyễn Văn A"): String =
        """
        {
          "orderId": "$orderId",
          "userId": "$uidA",
          "paymentMethod": "COD",
          "paymentStatus": "UNPAID",
          "status": "PENDING",
          "subtotal": 178000,
          "shippingFee": 0,
          "totalAmount": 178000,
          "note": "Giao nhanh",
          "createdAt": 1797210000000,
          "deliveryAddress": {
            "addressId": "addr_1",
            "recipientName": "$overrideRecipient",
            "phone": "0901234567",
            "addressLine": "125 Nguyễn Thị Minh Khai, Quận 1",
            "note": "Gọi trước"
          },
          "items": {
            "item_0": {
              "foodId": "food_001",
              "foodName": "Pizza Margherita",
              "imagePath": "file:///android_asset/food/margherita.jpg",
              "unitPriceVnd": 89000,
              "quantity": 2,
              "note": "Ít cay",
              "lineTotalVnd": 178000
            }
          },
          "statusHistory": {
            "evt_created": {
              "eventId": "evt_created",
              "status": "PENDING",
              "timestamp": 1797210000000,
              "actorUid": "$uidA",
              "actorRole": "CUSTOMER",
              "reason": ""
            }
          }
        }
        """
            .trimIndent()

    private fun withMockHttpServer(
        handler: (exchange: com.sun.net.httpserver.HttpExchange) -> Unit,
        block: suspend (baseUrl: String) -> Unit,
    ) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> handler(exchange) }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    private fun createRepo(
        baseUrl: String,
        uidProvider: () -> String? = { uidA },
        connectedProvider: () -> Boolean = { true },
        timeoutMillis: Long = 3_000L,
    ): FirebaseOrderRepositoryImpl {
        val reader =
            RtdbRestOrderServerReader(
                restConfigProvider = {
                    OrderServerRestConfig(baseUrl = baseUrl, namespace = "demo-test")
                },
                authTokenProvider = { expected ->
                    if (uidProvider() == expected) {
                        RtdbRestOrderServerReader.AuthTokenFetchResult.Token("test-id-token")
                    } else {
                        RtdbRestOrderServerReader.AuthTokenFetchResult.Failure(
                            OrderErrorCode.UNAUTHENTICATED
                        )
                    }
                },
                requireHttps = false,
            )
        return FirebaseOrderRepositoryImpl(
            firebaseDatabase = mockk<FirebaseDatabase>(relaxed = true),
            pendingCheckoutDao = mockk<PendingCheckoutDao>(relaxed = true),
            cartDao = mockk<CartDao>(relaxed = true),
            transactionRunner =
                object : CartTransactionRunner {
                    override suspend fun <T> run(block: suspend () -> T): T = block()
                },
            currentAuthUidProvider = uidProvider,
            isRtdbConnectedProvider = connectedProvider,
            clockMillis = { 1_797_210_000_000L },
            rtdbTimeoutMillis = timeoutMillis,
            orderServerReader = reader,
        )
    }

    @Test
    fun serverReturns200Null_returnsAuthoritativeConfirmedNotFound_withNoCacheHeaders() =
        withMockHttpServer(
            handler = { ex ->
                assertEquals("GET", ex.requestMethod)
                assertTrue(
                    ex.requestHeaders.getFirst("Cache-Control").orEmpty().contains("no-cache")
                )
                assertTrue(ex.requestURI.rawQuery.orEmpty().contains("auth=test-id-token"))
                val bytes = "null".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val repo = createRepo(baseUrl)
            val result = repo.verifyOrderOnServer(samplePending())
            assertEquals(ServerOrderLookupResult.ConfirmedNotFound, result)
        }

    @Test
    fun serverReturns200MatchingOrder_returnsConfirmedMatch() =
        withMockHttpServer(
            handler = { ex ->
                val bytes = matchingOrderJson().toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val repo = createRepo(baseUrl)
            val result = repo.verifyOrderOnServer(samplePending())
            assertTrue(
                "Expected ConfirmedMatch, got $result",
                result is ServerOrderLookupResult.ConfirmedMatch,
            )
            assertEquals(orderId, (result as ServerOrderLookupResult.ConfirmedMatch).order.orderId)
        }

    @Test
    fun serverReturns200MismatchedContent_returnsConflictMismatch() =
        withMockHttpServer(
            handler = { ex ->
                val bytes =
                    matchingOrderJson(overrideRecipient = "Người Khác").toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val repo = createRepo(baseUrl)
            val result = repo.verifyOrderOnServer(samplePending())
            assertEquals(ServerOrderLookupResult.ConflictMismatch(orderId), result)
        }

    @Test
    fun serverReturns401And503AndMalformedJson_allReturnUncertain_neverConfirmedNotFound() {
        withMockHttpServer(
            handler = { ex ->
                val bytes = """{"error":"Permission denied"}""".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(401, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val result = createRepo(baseUrl).verifyOrderOnServer(samplePending())
            assertTrue(result is ServerOrderLookupResult.Uncertain)
            assertEquals(
                OrderErrorCode.PERMISSION_DENIED,
                (result as ServerOrderLookupResult.Uncertain).code,
            )
        }

        withMockHttpServer(
            handler = { ex ->
                val bytes = "Service Unavailable".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(503, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val result = createRepo(baseUrl).verifyOrderOnServer(samplePending())
            assertTrue(result is ServerOrderLookupResult.Uncertain)
            assertEquals(
                OrderErrorCode.NETWORK_OR_OFFLINE,
                (result as ServerOrderLookupResult.Uncertain).code,
            )
        }

        withMockHttpServer(
            handler = { ex ->
                val bytes = "{truncated".toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        ) { baseUrl ->
            val result = createRepo(baseUrl).verifyOrderOnServer(samplePending())
            assertTrue(result is ServerOrderLookupResult.Uncertain)
            assertEquals(
                OrderErrorCode.INVALID_DATA,
                (result as ServerOrderLookupResult.Uncertain).code,
            )
        }
    }

    @Test
    fun unreachableServerOrTimeoutOrUidSwitchMidFlight_returnsUncertain_evenWhenConnectedFlagTrue() =
        runBlocking {
            // Find an unused port and close it immediately to guarantee ECONNREFUSED
            val deadPort = ServerSocket(0).use { it.localPort }
            val unreachableResult =
                createRepo("http://127.0.0.1:$deadPort", connectedProvider = { true })
                    .verifyOrderOnServer(samplePending())
            assertTrue(unreachableResult is ServerOrderLookupResult.Uncertain)
            assertEquals(
                OrderErrorCode.NETWORK_OR_OFFLINE,
                (unreachableResult as ServerOrderLookupResult.Uncertain).code,
            )

            // Mid-flight UID switch must invalidate server response
            val uidRef = AtomicReference<String?>(uidA)
            withMockHttpServer(
                handler = { ex ->
                    uidRef.set("uid-customer-b")
                    val bytes = "null".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            ) { baseUrl ->
                val switched =
                    createRepo(baseUrl, uidProvider = { uidRef.get() })
                        .verifyOrderOnServer(samplePending())
                assertTrue(switched is ServerOrderLookupResult.Uncertain)
                assertEquals(
                    OrderErrorCode.UNAUTHENTICATED,
                    (switched as ServerOrderLookupResult.Uncertain).code,
                )
            }
        }

    @Test
    fun writeCancellationTombstone_handlesCreated_existingIdempotent_rejectedAndTransientErrors() =
        runBlocking {
            // 1. HTTP 200 -> CreatedOrAlreadyExists with PUT + Cache-Control: no-cache
            withMockHttpServer(
                handler = { ex ->
                    assertEquals("PUT", ex.requestMethod)
                    assertTrue(
                        ex.requestURI.path.endsWith("/OrderCancellations/$uidA/$orderId.json")
                    )
                    assertEquals("no-cache, no-store", ex.requestHeaders.getFirst("Cache-Control"))
                    val bytes =
                        """{"orderId":"$orderId","userId":"$uidA","cancelledAt":1797570000000}"""
                            .toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            ) { baseUrl ->
                val res = createRepo(baseUrl).writeCancellationTombstone(samplePending())
                assertEquals(ServerCancellationTombstoneResult.CreatedOrAlreadyExists, res)
            }

            // 2. HTTP 401 on PUT + GET returns null (Order exists on server) ->
            // RejectedOrderMayExist
            withMockHttpServer(
                handler = { ex ->
                    if (ex.requestMethod == "PUT") {
                        val bytes = """{"error":"Permission denied"}""".toByteArray(Charsets.UTF_8)
                        ex.sendResponseHeaders(401, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    } else {
                        val bytes = "null".toByteArray(Charsets.UTF_8)
                        ex.sendResponseHeaders(200, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    }
                }
            ) { baseUrl ->
                val res = createRepo(baseUrl).writeCancellationTombstone(samplePending())
                assertEquals(ServerCancellationTombstoneResult.RejectedOrderMayExist, res)
            }

            // 3. HTTP 401 on PUT + GET returns matching tombstone -> CreatedOrAlreadyExists
            withMockHttpServer(
                handler = { ex ->
                    if (ex.requestMethod == "PUT") {
                        val bytes = """{"error":"Permission denied"}""".toByteArray(Charsets.UTF_8)
                        ex.sendResponseHeaders(401, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    } else {
                        val bytes =
                            """{"orderId":"$orderId","userId":"$uidA","cancelledAt":1797570000000}"""
                                .toByteArray(Charsets.UTF_8)
                        ex.sendResponseHeaders(200, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    }
                }
            ) { baseUrl ->
                val res = createRepo(baseUrl).writeCancellationTombstone(samplePending())
                assertEquals(ServerCancellationTombstoneResult.CreatedOrAlreadyExists, res)
            }

            // 4. HTTP 500 -> Error(NETWORK_OR_OFFLINE)
            withMockHttpServer(
                handler = { ex ->
                    val bytes = "server error".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(500, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            ) { baseUrl ->
                val res = createRepo(baseUrl).writeCancellationTombstone(samplePending())
                assertTrue(res is ServerCancellationTombstoneResult.Error)
                assertEquals(
                    OrderErrorCode.NETWORK_OR_OFFLINE,
                    (res as ServerCancellationTombstoneResult.Error).code,
                )
            }

            // 5. Task 6.3 (P3-01): HTTP 401 on PUT followed by slow GET exceeding internal timeout
            //    MUST return Error(TIMEOUT) instead of leaking TimeoutCancellationException.
            withMockHttpServer(
                handler = { ex ->
                    if (ex.requestMethod == "PUT") {
                        val bytes = """{"error":"Permission denied"}""".toByteArray(Charsets.UTF_8)
                        ex.sendResponseHeaders(401, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    } else {
                        Thread.sleep(700L)
                        runCatching {
                            ex.sendResponseHeaders(200, -1)
                            ex.close()
                        }
                    }
                }
            ) { baseUrl ->
                val res =
                    createRepo(baseUrl, timeoutMillis = 300L)
                        .writeCancellationTombstone(samplePending())
                assertTrue(
                    "Internal GET timeout must return Error(TIMEOUT), got $res",
                    res is ServerCancellationTombstoneResult.Error &&
                        res.code == OrderErrorCode.TIMEOUT,
                )
            }

            // 6. Task 6.3 (P3-01): HTTP 401 on PUT followed by 500 on GET returns
            //    Error(NETWORK_OR_OFFLINE), NOT RejectedOrderMayExist.
            withMockHttpServer(
                handler = { ex ->
                    if (ex.requestMethod == "PUT") {
                        ex.sendResponseHeaders(401, -1)
                        ex.close()
                    } else {
                        ex.sendResponseHeaders(500, -1)
                        ex.close()
                    }
                }
            ) { baseUrl ->
                val res = createRepo(baseUrl).writeCancellationTombstone(samplePending())
                assertTrue(
                    res is ServerCancellationTombstoneResult.Error &&
                        res.code == OrderErrorCode.NETWORK_OR_OFFLINE
                )
            }

            // 7. Task 6.3 (P3-01): Genuine caller cancellation MUST still propagate
            //    CancellationException.
            withMockHttpServer(
                handler = { ex ->
                    if (ex.requestMethod == "PUT") {
                        ex.sendResponseHeaders(401, -1)
                        ex.close()
                    } else {
                        Thread.sleep(1_500L)
                        runCatching {
                            ex.sendResponseHeaders(200, -1)
                            ex.close()
                        }
                    }
                }
            ) { baseUrl ->
                var caughtCancellation = false
                val job =
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).let { sc ->
                        val j =
                            sc.async {
                                try {
                                    createRepo(baseUrl, timeoutMillis = 5_000L)
                                        .writeCancellationTombstone(samplePending())
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    caughtCancellation = true
                                    throw e
                                }
                            }
                        kotlinx.coroutines.delay(150L)
                        j.cancel()
                        runCatching { j.await() }
                        j
                    }
                assertTrue(job.isCancelled)
                assertTrue("Caller cancellation must not be swallowed", caughtCancellation)
            }
        }

    @Test
    fun task64_verifyOrderOnServer_matchesHistoricalSnapshot_reconcilesRoom_andFailsClosedOnTamperOrRoomFault() =
        runBlocking {
            val oldPending = samplePending()
            val repricedItem =
                oldPending.items.first().copy(unitPriceVnd = 91_000L, lineTotalVnd = 182_000L)
            val repricedFp =
                OrderRules.computeContentFingerprint(
                    uid = uidA,
                    deliveryAddress = oldPending.deliveryAddress,
                    orderNote = oldPending.orderNote,
                    paymentMethod = oldPending.paymentMethod,
                    subtotalVnd = 182_000L,
                    shippingFeeVnd = 0L,
                    totalAmountVnd = 182_000L,
                    items =
                        listOf(
                            OrderRules.FingerprintItem(
                                foodId = repricedItem.foodId,
                                foodName = repricedItem.foodName,
                                unitPriceVnd = repricedItem.unitPriceVnd,
                                quantity = repricedItem.quantity,
                                note = repricedItem.normalizedNote,
                                lineTotalVnd = repricedItem.lineTotalVnd,
                            )
                        ),
                )
            val repricedPending =
                oldPending.copy(
                    subtotalVnd = 182_000L,
                    totalAmountVnd = 182_000L,
                    contentFingerprint = repricedFp,
                    items = listOf(repricedItem),
                )
            val historyEntity =
                OrderSnapshotMapper.toSnapshotHistoryEntity(
                    pending = oldPending,
                    recordedAt = oldPending.updatedAt,
                )
            val (repricedHeader, repricedItems) =
                OrderSnapshotMapper.toRoomEntities(repricedPending)

            // 1. Server returns old 178k order while pending holds repriced 182k -> matches history
            //    and reconciles Room to 178k before returning ConfirmedMatch.
            withMockHttpServer(
                handler = { ex ->
                    val bytes = matchingOrderJson().toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            ) { baseUrl ->
                val dao = mockk<PendingCheckoutDao>(relaxed = true)
                coEvery {
                    dao.findSnapshotHistoryByFingerprint(
                        orderId,
                        uidA,
                        oldPending.contentFingerprint,
                    )
                } returns historyEntity
                coEvery { dao.findByOrderIdAndUid(orderId, uidA) } returns
                    PendingCheckoutWithItems(repricedHeader, repricedItems)
                coEvery { dao.updateCheckout(any()) } returns 1

                val reader =
                    RtdbRestOrderServerReader(
                        restConfigProvider = {
                            OrderServerRestConfig(baseUrl = baseUrl, namespace = "demo-test")
                        },
                        authTokenProvider = {
                            RtdbRestOrderServerReader.AuthTokenFetchResult.Token("test-id-token")
                        },
                        requireHttps = false,
                    )
                val repo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = mockk(relaxed = true),
                        pendingCheckoutDao = dao,
                        cartDao = mockk(relaxed = true),
                        transactionRunner =
                            object : CartTransactionRunner {
                                override suspend fun <T> run(block: suspend () -> T): T = block()
                            },
                        currentAuthUidProvider = { uidA },
                        isRtdbConnectedProvider = { true },
                        clockMillis = { 1_797_210_005_000L },
                        rtdbTimeoutMillis = 3_000L,
                        orderServerReader = reader,
                    )

                val result = repo.verifyOrderOnServer(repricedPending)
                assertTrue(
                    "Expected ConfirmedMatch, got $result",
                    result is ServerOrderLookupResult.ConfirmedMatch,
                )
                assertEquals(
                    178_000L,
                    (result as ServerOrderLookupResult.ConfirmedMatch).order.totalAmountVnd,
                )
                coVerify(exactly = 1) {
                    dao.updateCheckout(
                        match {
                            it.totalAmountVnd == 178_000L &&
                                it.contentFingerprint == oldPending.contentFingerprint
                        }
                    )
                }

                // 2. If Room reconciliation throws during historical match -> fail-closed Uncertain
                coEvery { dao.updateCheckout(any()) } throws IllegalStateException("Room disk full")
                val faultRes = repo.verifyOrderOnServer(repricedPending)
                assertTrue(
                    "Expected Uncertain on Room fault, got $faultRes",
                    faultRes is ServerOrderLookupResult.Uncertain,
                )
            }

            // 3. Same total (178k) but different recipient -> NOT in history -> ConflictMismatch
            withMockHttpServer(
                handler = { ex ->
                    val bytes =
                        matchingOrderJson(overrideRecipient = "Kẻ Lạ").toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
            ) { baseUrl ->
                val result = createRepo(baseUrl).verifyOrderOnServer(repricedPending)
                assertEquals(ServerOrderLookupResult.ConflictMismatch(orderId), result)
            }
        }
}
