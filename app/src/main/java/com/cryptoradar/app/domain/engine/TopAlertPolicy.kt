package com.cryptoradar.app.domain.engine

/** Cooldown policy for top-score notifications, kept separate from the bottom alert timestamps. */
object TopAlertPolicy {
    const val COOLDOWN_MILLIS: Long = BottomAlertPolicy.COOLDOWN_MILLIS

    fun dueSymbols(
        scores: Map<String, Int>,
        threshold: Int,
        lastAlertTimestamps: Map<String, Long>,
        nowMillis: Long,
    ): List<String> {
        return scores.asSequence()
            .filter { (_, score) -> score >= threshold }
            .filter { (symbol, _) ->
                val lastAlert = lastAlertTimestamps[symbol] ?: return@filter true
                // Same clock-rollback guard as the bottom policy: a future timestamp
                // must not mute the top alert until the wall clock catches up.
                lastAlert > nowMillis || nowMillis - lastAlert >= COOLDOWN_MILLIS
            }
            .map { it.key }
            .toList()
    }
}
