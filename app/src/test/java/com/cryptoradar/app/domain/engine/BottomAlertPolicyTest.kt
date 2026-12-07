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
    fun `exactly twelve hours is allowed and future timestamps remain suppressed`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("BTC" to 90, "ETH" to 90, "SOL" to 90)
        val lastAlerts = mapOf(
            "BTC" to now - BottomAlertPolicy.COOLDOWN_MILLIS,
            "ETH" to now - BottomAlertPolicy.COOLDOWN_MILLIS - 1L,
            "SOL" to now + 1L,
        )

        assertEquals(
            listOf("BTC", "ETH"),
            BottomAlertPolicy.dueSymbols(scores, 75, lastAlerts, now),
        )
    }
}
