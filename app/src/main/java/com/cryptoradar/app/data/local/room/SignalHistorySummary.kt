package com.cryptoradar.app.data.local.room

data class SignalHistorySummary(
    val highScoreCount: Int = 0,
    val sevenDay: HorizonSummary = HorizonSummary(),
    val thirtyDay: HorizonSummary = HorizonSummary(),
)

data class HorizonSummary(
    val resolvedCount: Int = 0,
    val winRatePercent: Double? = null,
    val averageWinLossRatio: Double? = null,
)
