package com.cryptoradar.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BottomAlertPolicyTest {

    @Test
    fun `threshold is inclusive and each symbol has an independent cooldown`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("BTC" to 75, "ETH" to 80, "SOL" to 74)
        val lastAlerts = mapOf(
            "BTC" to now - BottomAlertPolicy.COOLDOWN_MILLIS + 1L,
            "SOL" to 0L,
        )

        assertEquals(
            listOf("ETH"),
            BottomAlertPolicy.dueSymbols(scores, 75, lastAlerts, now),
        )
    }

    @Test
    fun `exactly twelve hours is allowed and older timestamps are allowed`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("BTC" to 90, "ETH" to 90)
        val lastAlerts = mapOf(
            "BTC" to now - BottomAlertPolicy.COOLDOWN_MILLIS,
            "ETH" to now - BottomAlertPolicy.COOLDOWN_MILLIS - 1L,
        )

        assertEquals(
            listOf("BTC", "ETH"),
            BottomAlertPolicy.dueSymbols(scores, 75, lastAlerts, now),
        )
    }

    @Test
    fun `future timestamps from a clock rollback fail open`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("SOL" to 90, "DOGE" to 90)
        val lastAlerts = mapOf(
            "SOL" to now + 1L,
            "DOGE" to Long.MAX_VALUE,
        )

        assertEquals(
            listOf("SOL", "DOGE"),
            BottomAlertPolicy.dueSymbols(scores, 75, lastAlerts, now),
        )
    }
}
