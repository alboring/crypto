package com.cryptoradar.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TopAlertPolicyTest {

    @Test
    fun `top alerts keep their own inclusive cooldown`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("BTC" to 70, "ETH" to 69, "SOL" to 90)
        val lastAlerts = mapOf(
            "BTC" to now - TopAlertPolicy.COOLDOWN_MILLIS + 1L,
            "SOL" to now - TopAlertPolicy.COOLDOWN_MILLIS,
        )

        assertEquals(
            listOf("SOL"),
            TopAlertPolicy.dueSymbols(scores, 70, lastAlerts, now),
        )
    }

    @Test
    fun `future top timestamps from a clock rollback fail open`() {
        val now = 2_000_000_000_000L
        val scores = mapOf("BTC" to 80)

        assertEquals(
            listOf("BTC"),
            TopAlertPolicy.dueSymbols(scores, 70, mapOf("BTC" to now + 60_000L), now),
        )
    }
}
