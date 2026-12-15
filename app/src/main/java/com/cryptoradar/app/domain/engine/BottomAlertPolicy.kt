package com.cryptoradar.app.domain.engine

object BottomAlertPolicy {
    const val COOLDOWN_MILLIS: Long = 12L * 60L * 60L * 1000L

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
                // A timestamp in the future can only come from a clock rollback or a
                // corrupted preference. Treating it as "still cooling down" would mute
                // the symbol until the wall clock caught up, so fail open instead.
                lastAlert > nowMillis || nowMillis - lastAlert >= COOLDOWN_MILLIS
            }
            .map { it.key }
            .toList()
    }
}
