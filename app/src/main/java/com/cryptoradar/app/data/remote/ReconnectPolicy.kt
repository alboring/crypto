package com.cryptoradar.app.data.remote

object ReconnectPolicy {
    const val INITIAL_DELAY_MILLIS: Long = 1_000L
    const val MAX_DELAY_MILLIS: Long = 30_000L

    /** failureNumber is one-based: 1 -> 1s, 2 -> 2s, 3 -> 4s, capped at 30s. */
    fun delayAfterFailure(failureNumber: Int): Long {
        if (failureNumber <= 0) return 0L
        // Clamp the shift to 30 so `1_000L shl shift` can never overflow Long.
        val shift = (failureNumber - 1).coerceIn(0, 30)
        return (INITIAL_DELAY_MILLIS shl shift).coerceAtMost(MAX_DELAY_MILLIS)
    }
}
