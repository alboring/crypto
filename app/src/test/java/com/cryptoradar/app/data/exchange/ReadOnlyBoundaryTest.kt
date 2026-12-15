package com.cryptoradar.app.data.exchange

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Static read-only boundary checks: no write capability exists in the exchange layer. */
class ReadOnlyBoundaryTest {

    private fun exchangeSources(): List<File> {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var root: File? = null
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/cryptoradar/app/data/exchange")
            if (candidate.isDirectory) {
                root = candidate
                break
            }
            dir = dir.parentFile
        }
        requireNotNull(root) { "exchange source directory not found" }
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    @Test
    fun privateClientHasNoWriteHttpMethodOrOrderEndpoints() {
        val source = exchangeSources().joinToString("\n") { it.readText() }
        assertTrue(source.contains("OkxReadOnlyGuard"))
        assertTrue(source.contains("PRIVATE_GET_PATHS"))
        // No OkHttp write method calls anywhere in the exchange layer.
        listOf(".post(", ".delete(", ".patch(", ".method(\"POST\"", "RequestBody").forEach { token ->
            assertFalse("forbidden write call $token", source.contains(token))
        }
        // No trading / transfer / withdrawal endpoint strings.
        listOf(
            "/api/v5/trade/order", "/api/v5/asset/withdrawal", "/api/v5/asset/transfer",
            "/api/v5/account/set-leverage", "/api/v5/account/borrow", "/api/v5/account/repay",
        ).forEach { endpoint ->
            // The only allowed mention is the negative test / rejection context in comments none.
            assertFalse("forbidden endpoint $endpoint", source.contains("\"$endpoint\""))
        }
    }

    @Test
    fun exchangeAdapterOnlyExposesReadOperations() {
        val adapterFile = exchangeSources().first { it.name == "ExchangeAdapter.kt" }.readText()
        listOf("placeOrder", "cancelOrder", "withdraw", "transfer", "setLeverage", "borrow", "repay", "createOrder")
            .forEach { name ->
                assertFalse("write capability $name must not exist", adapterFile.contains("fun $name"))
            }
        val allowed = adapterFile.substringAfter("interface ExchangeAdapter").substringBefore("companion object")
            .lines().map { it.trim().removePrefix("suspend ").trim() }
            .filter { it.startsWith("fun ") }.map { it.substringBefore("(") }.toSet()
        val expected = setOf(
            "fun validateReadOnlyCredentials",
            "fun fetchAccountBalances",
            "fun fetchFundingBalances",
            "fun connectBalanceStream",
            "fun disconnect",
            "fun syncServerTime",
        )
        assertEquals(expected, allowed)
    }

    @Test
    fun credentialsAreExcludedFromBackupAndNeverSentToAi() {
        val main = run {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                val candidate = File(dir, "app/src/main/java/com/cryptoradar/app")
                if (candidate.isDirectory) return@run candidate
                dir = dir.parentFile
            }
            error("app source not found")
        }
        val xmlDir = File(main, "../../../../res/xml").normalize()
        val backup = File(xmlDir, "data_extraction_rules.xml").readText() +
            File(xmlDir, "backup_rules.xml").readText()
        assertTrue(backup.contains("path=\"datastore\""))
        val aiContext = File(main, "domain/engine/PortfolioAiContextBuilder.kt").readText()
        assertFalse(aiContext.contains("apiKey"))
        assertFalse(aiContext.contains("secretKey"))
        assertFalse(aiContext.contains("passphrase"))
        assertFalse(aiContext.contains("alias"))
    }
}
