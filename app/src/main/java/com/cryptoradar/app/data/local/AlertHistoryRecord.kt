package com.cryptoradar.app.data.local

enum class AlertHistoryType(val wireValue: String, val label: String) {
    BOTTOM_SCORE("bottom_score", "底部评分预警"),
    TOP_SCORE("top_score", "顶部评分预警"),
    FLASH_CRASH("flash_crash", "1m 插针预警"),
}

data class AlertHistoryRecord(
    val symbol: String,
    val type: AlertHistoryType,
    val timestampMillis: Long,
    val score: Int? = null,
    val detail: String? = null,
)
