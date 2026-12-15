package com.cryptoradar.app.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomMonitorWorkerIdsTest {
    @Test
    fun `top and bottom notifications use disjoint ID namespaces`() {
        val bottom = BottomMonitorWorker.notificationIdFor("BTC")
        val top = BottomMonitorWorker.topNotificationIdFor("BTC")

        assertTrue(bottom >= 0)
        assertTrue(top < 0)
        assertNotEquals(bottom, top)
    }

    @Test
    fun `per-symbol IDs never collide with the bookkeeping notifications`() {
        val symbols = listOf(
            "BTC", "ETH", "SOL", "DOGE", "XRP", "ADA", "AVAX", "LINK",
            "TRX", "TON", "SUI", "APT", "ARB", "OP", "PEPE", "WIF",
        )
        symbols.forEach { symbol ->
            val id = BottomMonitorWorker.notificationIdFor(symbol)
            assertTrue("$symbol produced a negative id", id >= 0)
            assertTrue(
                "$symbol collides with the foreground/test notification slot",
                id != BottomMonitorWorker.TEST_NOTIFICATION_ID &&
                    id != BottomMonitorWorker.FOREGROUND_NOTIFICATION_ID,
            )
            assertTrue(
                "$symbol escaped the symbol notification namespace",
                id <= 0x3FFFFFFF,
            )
        }
    }

    @Test
    fun `special notification slots are stable and distinct`() {
        assertEquals(0x40000000, BottomMonitorWorker.TEST_NOTIFICATION_ID)
        assertEquals(0x40000001, BottomMonitorWorker.FOREGROUND_NOTIFICATION_ID)
        assertNotEquals(
            BottomMonitorWorker.TEST_NOTIFICATION_ID,
            BottomMonitorWorker.FOREGROUND_NOTIFICATION_ID,
        )
    }
}
