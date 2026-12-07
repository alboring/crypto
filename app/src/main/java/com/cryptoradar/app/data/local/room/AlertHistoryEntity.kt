package com.cryptoradar.app.data.local.room

import androidx.room.Entity
import androidx.room.Index

/** Room copy of the legacy DataStore event log. DataStore remains the source until each row is imported. */
@Entity(
    tableName = "alert_history",
    primaryKeys = ["symbol", "type", "timestampMillis"],
    indices = [Index(value = ["symbol", "timestampMillis"])],
)
data class AlertHistoryEntity(
    val symbol: String,
    val type: String,
    val timestampMillis: Long,
    val score: Int? = null,
    val detail: String? = null,
)
