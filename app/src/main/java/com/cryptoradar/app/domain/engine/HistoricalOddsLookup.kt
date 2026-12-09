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
}

/**
 * Pure lookup for the "historical odds" card.
 *
 * Three level fallback:
 *  1. the fine bucket that matches the current bottom score
 *     (>=75 -> "score>=75", 50..74 -> "score 50-74", <50 -> "score<50");
 *  2. when the score is >= 50 and the fine bucket has no data -> "score>=50";
 *  3. still nothing -> the "ALL" bucket of the same regime.
 */
object HistoricalOddsLookup {

    const val HORIZON_DAYS = 30
    const val SIDE = "bottom"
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
    ): HistoricalOdds? {
        if (regime.isBlank()) return null
        val entry = bundle.symbols.firstOrNull { it.symbol == symbol }
        val score = bottomScore ?: entry?.baselineBottomScore
        val cells = bundle.conditional.filter {
            it.symbol == symbol &&
                it.regime == regime &&
                it.horizonDays == HORIZON_DAYS &&
                it.side == SIDE &&
                it.rate != null
        }
        if (cells.isEmpty()) return null
        val pooled = bundle.conditional.filter {
            it.symbol == POOLED_SYMBOL &&
                it.regime == regime &&
                it.horizonDays == HORIZON_DAYS &&
                it.side == SIDE &&
                it.rate != null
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
}
