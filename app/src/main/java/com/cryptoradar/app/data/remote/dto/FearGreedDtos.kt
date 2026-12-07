package com.cryptoradar.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Alternative.me Fear & Greed Index response DTO (`https://api.alternative.me/fng/?limit=1`).
 */
@Serializable
data class FearGreedResponseDto(
    val name: String? = null,
    val data: List<FearGreedItemDto> = emptyList(),
    val metadata: FearGreedMetadataDto? = null,
)

@Serializable
data class FearGreedItemDto(
    val value: String? = null,
    @SerialName("value_classification")
    val valueClassification: String? = null,
    val timestamp: String? = null,
    @SerialName("time_until_update")
    val timeUntilUpdate: String? = null,
)

@Serializable
data class FearGreedMetadataDto(
    val error: String? = null,
)
