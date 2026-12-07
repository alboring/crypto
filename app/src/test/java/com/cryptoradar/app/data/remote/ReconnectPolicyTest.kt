package com.cryptoradar.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectPolicyTest {

    @Test
    fun `retry delays double from one second and cap at thirty seconds`() {
        assertEquals(0L, ReconnectPolicy.delayAfterFailure(0))
        assertEquals(1_000L, ReconnectPolicy.delayAfterFailure(1))
        assertEquals(2_000L, ReconnectPolicy.delayAfterFailure(2))
        assertEquals(4_000L, ReconnectPolicy.delayAfterFailure(3))
        assertEquals(8_000L, ReconnectPolicy.delayAfterFailure(4))
        assertEquals(16_000L, ReconnectPolicy.delayAfterFailure(5))
        assertEquals(30_000L, ReconnectPolicy.delayAfterFailure(6))
        assertEquals(30_000L, ReconnectPolicy.delayAfterFailure(100))
        assertEquals(30_000L, ReconnectPolicy.delayAfterFailure(Int.MAX_VALUE))
    }
}
