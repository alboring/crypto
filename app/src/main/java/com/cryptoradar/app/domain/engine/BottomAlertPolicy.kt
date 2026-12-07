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
                nowMillis - lastAlert >= COOLDOWN_MILLIS
            }
            .map { it.key }
            .toList()
    }
}
