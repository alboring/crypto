package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.MarketAssetRegime
import com.cryptoradar.app.domain.model.MarketRegimeContext
import com.cryptoradar.app.domain.model.SymbolMarketState

/**
 * Local market state context for held risk assets. Each symbol keeps its own data
 * and timestamp; BTC state is never substituted for another asset.
 */
object MarketRegimeContextBuilder {

    fun build(
        symbols: List<String>,
        markets: List<SymbolMarketState>,
        staleSymbols: Set<String>,
        nowMillis: Long,
    ): MarketRegimeContext {
        val requested = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        if (requested.isEmpty()) {
            return MarketRegimeContext(
                status = AnalysisModuleStatus.UNAVAILABLE,
                assets = emptyList(),
                missingSymbols = emptyList(),
                staleSymbols = emptyList(),
                note = "无持仓风险资产，不构建市场状态",
            )
        }
        val bySymbol = markets.associateBy { it.symbol.uppercase() }
        val missing = mutableListOf<String>()
        val stale = mutableListOf<String>()
        val assets = requested.map { symbol ->
            val market = bySymbol[symbol]
            if (market == null) {
                missing += symbol
                return@map MarketAssetRegime(
                    symbol = symbol,
                    status = AnalysisModuleStatus.UNAVAILABLE,
                    priceUsdt = null,
                    change24hPercent = null,
                    bottomScore = null,
                    topScore = null,
                    trendUp = null,
                    targetVolCeiling = null,
                    sigmaEff = null,
                    tailBrakeActive = null,
                    dataQualityStatus = null,
                    marketDataAtMillis = null,
                    note = "无该币种市场数据（不能用 BTC 状态替代）",
                )
            }
            val qualityStatus = market.dataQuality?.status
            val dataAt = market.dataQuality?.sourceTimestampMillis
                ?: market.lastTickReceivedAtMillis
                ?: market.lastTickerAtMillis
            val priceValid = market.latestPrice?.takeIf { it.isFinite() && it > 0.0 }
            val symbolIsStale = symbol in staleSymbols ||
                qualityStatus == DataQualityStatus.STALE ||
                qualityStatus == DataQualityStatus.INVALID ||
                qualityStatus == DataQualityStatus.UNAVAILABLE ||
                (dataAt != null && dataAt > nowMillis + 60_000L)
            if (symbolIsStale) stale += symbol
            val score = market.score
            val top = market.topScore
            val usable = priceValid != null && !symbolIsStale
            val bottomScore = score?.totalScore?.takeIf { usable }
            val topScore = top?.totalScore?.takeIf { usable }
            val status = when {
                priceValid == null -> AnalysisModuleStatus.UNAVAILABLE
                symbolIsStale -> AnalysisModuleStatus.PARTIAL
                score == null || top == null || market.trendVolPositionCap == null ||
                    qualityStatus != DataQualityStatus.HEALTHY -> AnalysisModuleStatus.PARTIAL
                else -> AnalysisModuleStatus.PASS
            }
            MarketAssetRegime(
                symbol = symbol,
                status = status,
                priceUsdt = priceValid,
                change24hPercent = market.change24hPercent?.takeIf { it.isFinite() },
                bottomScore = bottomScore,
                topScore = topScore,
                trendUp = if (usable) market.trendVolPositionCap?.trendUp else null,
                targetVolCeiling = if (usable) market.trendVolPositionCap?.targetVolUsed else null,
                sigmaEff = if (usable) market.trendVolPositionCap?.sigmaEff else null,
                tailBrakeActive = if (usable) market.trendVolPositionCap?.tailBrakeActive else null,
                dataQualityStatus = qualityStatus?.name,
                marketDataAtMillis = dataAt,
                note = when (status) {
                    AnalysisModuleStatus.UNAVAILABLE -> "缺少有效价格或行情不可用"
                    AnalysisModuleStatus.PARTIAL -> buildString {
                        append("市场状态部分可用")
                        if (symbolIsStale) append("；数据陈旧或异常")
                        if (bottomScore == null || topScore == null) append("；缺少四维评分")
                        if (market.trendVolPositionCap == null) append("；缺少趋势控波指标")
                    }
                    else -> "市场状态完整"
                },
            )
        }.sortedWith(compareBy<MarketAssetRegime> { it.status != AnalysisModuleStatus.PASS }
            .thenBy { it.symbol })
        val status = when {
            assets.all { it.status == AnalysisModuleStatus.PASS } -> AnalysisModuleStatus.PASS
            assets.all { it.status == AnalysisModuleStatus.UNAVAILABLE } -> AnalysisModuleStatus.UNAVAILABLE
            else -> AnalysisModuleStatus.PARTIAL
        }
        return MarketRegimeContext(
            status = status,
            assets = assets,
            missingSymbols = missing,
            staleSymbols = stale,
            note = buildString {
                append("逐资产市场状态，含各自数据时间")
                if (missing.isNotEmpty()) append("；缺少：${missing.joinToString("、")}")
                if (stale.isNotEmpty()) append("；陈旧：${stale.joinToString("、")}")
            },
        )
    }
}
