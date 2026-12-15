package com.example.foodapp.core.ui.components

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodImageDebugLogFormatterTest {

    private val sentinels =
        listOf(
            "demo:dummy",
            "demo@",
            "SENTINEL_USER_401",
            "SENTINEL_PASS_401",
            "SENTINEL_PATH_TOKEN_401",
            "SENTINEL_QUERY_401",
            "SENTINEL_FRAG_401",
            "SENTINEL_RAW_BAD_401",
            "SENTINEL_EX_MSG_401",
            "test=yes",
            "preview",
            "secret-bucket",
        )

    private fun assertNoSentinelLeak(output: String, contextLabel: String) {
        assertFalse("$contextLabel must never contain '@' (output=$output)", output.contains('@'))
        assertFalse("$contextLabel must never contain '?' (output=$output)", output.contains('?'))
        assertFalse("$contextLabel must never contain '#' (output=$output)", output.contains('#'))
        for (sentinel in sentinels) {
            assertFalse(
                "$contextLabel leaked sentinel '$sentinel' in output: $output",
                output.contains(sentinel, ignoreCase = true),
            )
        }
    }

    @Test
    fun summarizeSourceForDebugLog_handlesNullBlankAndMalformedInputsWithoutLeakingRawText() {
        assertEquals("source=none", FoodImageDebugLogFormatter.summarizeSourceForDebugLog(null))
        assertEquals("source=none", FoodImageDebugLogFormatter.summarizeSourceForDebugLog(""))
        assertEquals("source=none", FoodImageDebugLogFormatter.summarizeSourceForDebugLog("   "))

        val malformedInputs =
            listOf(
                "not a url SENTINEL_RAW_BAD_401",
                "ht!tp://SENTINEL_RAW_BAD_401/img.png",
                "https://SENTINEL_USER_401:SENTINEL_PASS_401@bad host/SENTINEL_PATH_TOKEN_401",
                "https://SENTINEL_USER_401@evil@example.org/SENTINEL_PATH_TOKEN_401",
                "https://SENTINEL_USER_401%40example.org/SENTINEL_PATH_TOKEN_401",
                "https://example.org/path\nSENTINEL_RAW_BAD_401",
                "https:///SENTINEL_PATH_TOKEN_401",
                "https://example.org:notaport/SENTINEL_PATH_TOKEN_401",
                "file:///android_asset/food/../SENTINEL_PATH_TOKEN_401.jpg",
                "file:///android_asset/food/a.jpg?sig=SENTINEL_QUERY_401",
                "file:///android_asset/food/a.jpg#SENTINEL_FRAG_401",
            )

        for (bad in malformedInputs) {
            val summary = FoodImageDebugLogFormatter.summarizeSourceForDebugLog(bad)
            assertTrue(
                "Expected invalid summary for '$bad', got '$summary'",
                summary.startsWith("source=invalid"),
            )
            assertNoSentinelLeak(summary, "malformed($bad)")
        }
    }

    @Test
    fun formatter_independentlyStripsUserInfoSensitivePathQueryFragmentAndExceptionMessage() {
        // Exact Codex P3-01 reproduction URL tested directly against the log formatter
        // (independent of FoodMenuMapper!)
        val codexSample = "https://demo:dummy@example.org/image.png?test=yes#preview"
        val codexSummary = FoodImageDebugLogFormatter.summarizeSourceForDebugLog(codexSample)
        assertEquals("source=network scheme=https host=example.org userinfo=redacted", codexSummary)
        assertNoSentinelLeak(codexSummary, "codexSample")
        assertFalse(codexSummary.contains("image.png"))

        // Full sentinel payload across userinfo, path token, query, fragment, and exception message
        val fullSentinelUrl =
            "https://SENTINEL_USER_401:SENTINEL_PASS_401@example.org/secret-bucket/SENTINEL_PATH_TOKEN_401/photo.png?token=SENTINEL_QUERY_401#SENTINEL_FRAG_401"
        val noisyException =
            IOException("HTTP 401 for $fullSentinelUrl (detail=SENTINEL_EX_MSG_401)")

        val successLog =
            FoodImageDebugLogFormatter.formatSuccessLog(
                rawUri = fullSentinelUrl,
                dataSourceName = "NETWORK",
                width = 600,
                height = 400,
            )
        assertEquals(
            "onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=example.org userinfo=redacted",
            successLog,
        )
        assertNoSentinelLeak(successLog, "successLog(fullSentinelUrl)")

        val errorLog =
            FoodImageDebugLogFormatter.formatErrorLog(
                rawUri = fullSentinelUrl,
                throwable = noisyException,
            )
        assertEquals(
            "onError error=IOException source=network scheme=https host=example.org userinfo=redacted",
            errorLog,
        )
        assertNoSentinelLeak(errorLog, "errorLog(fullSentinelUrl)")

        // Single username, encoded userinfo, and cleartext HTTP with credentials
        val otherCredUrls =
            listOf(
                "https://SENTINEL_USER_401@example.org/SENTINEL_PATH_TOKEN_401?q=SENTINEL_QUERY_401",
                "https://SENTINEL_USER_401%3ASENTINEL_PASS_401@example.org/SENTINEL_PATH_TOKEN_401",
                "http://SENTINEL_USER_401:SENTINEL_PASS_401@example.org/SENTINEL_PATH_TOKEN_401",
            )
        for (url in otherCredUrls) {
            val formattedSuccess =
                FoodImageDebugLogFormatter.formatSuccessLog(url, "NETWORK", 120, 120)
            val formattedError =
                FoodImageDebugLogFormatter.formatErrorLog(
                    url,
                    IllegalStateException("SENTINEL_EX_MSG_401"),
                )
            assertNoSentinelLeak(formattedSuccess, "otherCredSuccess($url)")
            assertNoSentinelLeak(formattedError, "otherCredError($url)")
            assertTrue(formattedSuccess.contains("host=example.org"))
            assertTrue(formattedError.contains("error=IllegalStateException"))
        }
    }

    @Test
    fun formatter_emitsSafeStructuredFieldsForValidHttpsAssetsAndOtherSchemes() {
        // Valid HTTPS with signed path, query, and fragment -> only scheme + host emitted
        val validHttps =
            "https://cdn.example.org/secret-bucket/SENTINEL_PATH_TOKEN_401/img.png?sig=SENTINEL_QUERY_401#SENTINEL_FRAG_401"
        val httpsSuccess =
            FoodImageDebugLogFormatter.formatSuccessLog(validHttps, "NETWORK", 600, 400)
        assertEquals(
            "onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=cdn.example.org",
            httpsSuccess,
        )
        assertNoSentinelLeak(httpsSuccess, "validHttpsSuccess")

        val httpsError =
            FoodImageDebugLogFormatter.formatErrorLog(
                rawUri = "https://tc28-nonexistent.invalid/SENTINEL_PATH_TOKEN_401.png",
                throwable = IOException("Unable to resolve host SENTINEL_EX_MSG_401"),
            )
        assertEquals(
            "onError error=IOException source=network scheme=https host=tc28-nonexistent.invalid",
            httpsError,
        )
        assertNoSentinelLeak(httpsError, "validHttpsError")

        // Valid internal assets (encoded special chars + raw spaces + sentinel filename)
        val encodedAsset = "file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg"
        val rawSpaceAsset = "file:///android_asset/food/Spicy Jalapeño Burger.jpg"
        val sentinelAsset = "file:///android_asset/food/SENTINEL_PATH_TOKEN_401.jpg"
        for (asset in listOf(encodedAsset, rawSpaceAsset, sentinelAsset)) {
            val log = FoodImageDebugLogFormatter.formatSuccessLog(asset, "DISK", 512, 512)
            assertEquals("onSuccess dataSource=DISK size=512x512 source=asset scheme=file", log)
            assertNoSentinelLeak(log, "asset($asset)")
        }

        // Other schemes (content, data, non-asset file) -> never echo path or payload
        val contentLog =
            FoodImageDebugLogFormatter.summarizeSourceForDebugLog(
                "content://com.example.provider/SENTINEL_PATH_TOKEN_401"
            )
        assertEquals("source=other scheme=content", contentLog)
        assertNoSentinelLeak(contentLog, "content")

        val dataLog =
            FoodImageDebugLogFormatter.summarizeSourceForDebugLog(
                "data:image/png;base64,SENTINEL_RAW_BAD_401"
            )
        assertEquals("source=other scheme=data", dataLog)
        assertNoSentinelLeak(dataLog, "data")

        val externalFileLog =
            FoodImageDebugLogFormatter.summarizeSourceForDebugLog(
                "file:///etc/SENTINEL_PATH_TOKEN_401"
            )
        assertEquals("source=other scheme=file", externalFileLog)
        assertNoSentinelLeak(externalFileLog, "externalFile")
    }
}
