package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchConditionalCell

/**
 * Which conditional bucket the odds card matched (App 1.1).
 *
 * The hard coded "score>=50" lookup missed the case where the live bottom score
 * sits below 50: SOL only has the "score<50" and "ALL" cells in its current
 * regime, so the card rendered an empty probability.
 */
enum class OddsBucketMatch {
    /** The fine grained bucket that matches the current score band. */
    SCORE_BAND,
    /** The merged "score>=50" bucket (used when the score is >= 50). */
    SCORE_50_PLUS,
    /** Every sample of the same regime. */
    REGIME_ALL,
    /** Pooled (BTC+ETH+SOL, same regime) score band. */
    POOLED_SCORE_BAND,
    /** Pooled (BTC+ETH+SOL, same regime) merged "score>=50" bucket. */
    POOLED_SCORE_50_PLUS,
    /** Pooled (BTC+ETH+SOL, same regime) full sample. */
    POOLED_REGIME_ALL,
}

/** One resolved row for the "historical odds" card. */
data class HistoricalOdds(
    val cell: ResearchConditionalCell,
    val match: OddsBucketMatch,
    val bucket: String,
    val regime: String,
    val score: Int?,
) {
    val rate: Double? get() = cell.rate

    /**
     * App 1.4: a human readable caliber for the matched cell, so the AI audit
     * knows exactly which bucket it is reasoning about.
     */
    val caliberLabel: String
        get() = when (match) {
            OddsBucketMatch.SCORE_BAND ->
                "分数段 " + HistoricalOddsLookup.bandLabel(bucket) + "（本币）"
            OddsBucketMatch.SCORE_50_PLUS -> "分数段 ≥50 合并段（本币）"
            OddsBucketMatch.REGIME_ALL -> "该状态全样本基准（本币）"
            OddsBucketMatch.POOLED_SCORE_BAND ->
                "跨币池化 · 分数段 " + HistoricalOddsLookup.bandLabel(bucket)
            OddsBucketMatch.POOLED_SCORE_50_PLUS -> "跨币池化 · 分数段 ≥50"
            OddsBucketMatch.POOLED_REGIME_ALL -> "跨币池化 · 该状态全样本基准"
        }
}

/**
 * Pure lookup for the "historical odds" card.
 *
 * Fallback order:
 *  1. the fine bucket that matches the current bottom score
 *     (>=75 -> "score>=75", 50..74 -> "score 50-74", <50 -> "score<50");
 *  2. when the score is >= 50 and the fine bucket has no data -> "score>=50";
 *  3. cross-coin pooled score bucket;
 *  4. the local or pooled "ALL" bucket.
 *
 * App 1.4: the horizon is a parameter, so the card can show the 7 / 30 / 90
 * day odds of the same score band. The fallback chain is unchanged.
 */
object HistoricalOddsLookup {

    /**
     * App 1.4: the odds card can switch between the horizons the research
     * table ships (7 / 30 / 90 days). 30 days stays the default because that is
     * the horizon the research conclusion and the AI context were built on.
     */
    const val DEFAULT_HORIZON_DAYS = 30

    /** Backwards compatible alias for the default horizon. */
    const val HORIZON_DAYS = DEFAULT_HORIZON_DAYS

    const val SIDE = "bottom"

    /**
     * The horizons the conditional table ships. A function rather than a
     * property on purpose: a non-const val inside an object trips a Kotlin
     * analysis crash in lint.
     */
    fun supportedHorizons(): List<Int> = listOf(7, 30, 90)
    const val BUCKET_ALL = "ALL"
    const val BUCKET_SCORE_50_PLUS = "score>=50"

    /** The research table marks the cross-coin pooled cells with this symbol value. */
    const val POOLED_SYMBOL = "ALL"

    /** The fine grained bucket id for a bottom score. */
    fun bucketForScore(score: Int): String = when {
        score >= 75 -> "score>=75"
        score >= 50 -> "score 50-74"
        else -> "score<50"
    }

    /** Human readable band, e.g. "score<50" -> "<50", "score 50-74" -> "50-74". */
    fun bandLabel(bucket: String): String =
        bucket.removePrefix("score").replace(" ", "").replace(">=", "≥")

    /**
     * @param bottomScore The live bottom score; the snapshot value is used when
     *   it is null.
     */
    fun lookup(
        bundle: ResearchBundle,
        symbol: String,
        regime: String,
        bottomScore: Int? = null,
        horizonDays: Int = DEFAULT_HORIZON_DAYS,
    ): HistoricalOdds? {
        if (regime.isBlank()) return null
        val entry = bundle.symbols.firstOrNull { it.symbol == symbol }
        val score = bottomScore ?: entry?.baselineBottomScore
        val cells = bundle.conditional.filter {
            it.symbol == symbol &&
                it.regime == regime &&
                it.horizonDays == horizonDays &&
                it.side == SIDE &&
                it.isConclusionQuality()
        }
        val pooled = bundle.conditional.filter {
            it.symbol == POOLED_SYMBOL &&
                it.regime == regime &&
                it.horizonDays == horizonDays &&
                it.side == SIDE &&
                it.isConclusionQuality()
        }
        fun find(bucket: String): ResearchConditionalCell? = cells.firstOrNull { it.bucket == bucket }
        fun findPooled(bucket: String): ResearchConditionalCell? = pooled.firstOrNull { it.bucket == bucket }

        if (score != null) {
            val band = bucketForScore(score)
            val exact = find(band)
            if (exact != null) {
                return HistoricalOdds(exact, OddsBucketMatch.SCORE_BAND, band, regime, score)
            }
            if (score >= 50) {
                val wide = find(BUCKET_SCORE_50_PLUS)
                if (wide != null) {
                    return HistoricalOdds(wide, OddsBucketMatch.SCORE_50_PLUS, BUCKET_SCORE_50_PLUS, regime, score)
                }
            }
            // Sparse single-coin score bands fall back to the cross-coin pooled cells.
            val pooledBand = findPooled(band)
            if (pooledBand != null) {
                return HistoricalOdds(pooledBand, OddsBucketMatch.POOLED_SCORE_BAND, band, regime, score)
            }
            if (score >= 50) {
                val pooledWide = findPooled(BUCKET_SCORE_50_PLUS)
                if (pooledWide != null) {
                    return HistoricalOdds(pooledWide, OddsBucketMatch.POOLED_SCORE_50_PLUS, BUCKET_SCORE_50_PLUS, regime, score)
                }
            }
        }
        val all = find(BUCKET_ALL)
        if (all != null) {
            return HistoricalOdds(all, OddsBucketMatch.REGIME_ALL, BUCKET_ALL, regime, score)
        }
        val pooledAll = findPooled(BUCKET_ALL)
        if (pooledAll != null) {
            return HistoricalOdds(pooledAll, OddsBucketMatch.POOLED_REGIME_ALL, BUCKET_ALL, regime, score)
        }
        return null
    }

    private fun ResearchConditionalCell.isConclusionQuality(): Boolean =
        rate != null && rate.isFinite() && rate in 0.0..1.0 &&
            n > 0 && nEff.isFinite() && nEff >= ResearchConditionalCell.MIN_CONCLUSION_N_EFF
}
