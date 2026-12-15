package com.cryptoradar.app.data.local

import com.cryptoradar.app.domain.model.DriftExpectation
import com.cryptoradar.app.domain.model.DriftThresholds

import android.content.Context
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Read-only research snapshot produced by the CryptoRadar 2.0 research pipeline.
 *
 * The bundle is a frozen artifact: it carries the admission decision of every
 * model, labels uncalibrated probabilities explicitly, and never contains an
 * executable trading instruction. Parsing uses org.json only - no reflective
 * request/response DTOs are introduced.
 */
data class ResearchHorizon(
    val horizonDays: Int,
    val pPositive: Double?,
    val pNegative: Double?,
    val expectedReturn: Double?,
    val expectedDrawdown: Double?,
    val tailRisk: Double?,
    val model: String?,
    val decision: String?,
    val calibration: String?,
    val probabilityLabel: String?,
    val oosBrier: Double?,
    val oosBrierBaseline: Double?,
    val neffOos: Double?,
)

data class ResearchConfidence(
    val dataCompleteness: Double?,
    val calibrationConfidence: Double?,
    val modelUncertainty: Double?,
    val modelCertainty: Double?,
    val regimeSupport: Double?,
    val combined: Double?,
)

data class ResearchSymbolEntry(
    val symbol: String,
    val date: String,
    val marketRegime: String,
    val marketRegimeV2: String,
    val dataQualityOk: Boolean,
    val baselineBottomScore: Int,
    val baselineTopScore: Int,
    val confidence: ResearchConfidence,
    val horizonAgreement: Double?,
    val horizons: List<ResearchHorizon>,
)

data class ResearchTask(
    val task: String,
    val model: String?,
    val decision: String,
    val oosBrier: Double?,
    val m0Brier: Double?,
    val m1Brier: Double?,
    val oosEce: Double?,
    val calibration: String?,
    val neffOos: Double?,
    val sampleGate: Boolean,
)

data class ResearchHistoryRow(
    val date: String,
    val symbol: String,
    val pPositive30: Double?,
    val pNegative30: Double?,
    val baselineBottomScore: Int,
    val baselineTopScore: Int,
    val marketRegime: String,
)

data class ResearchConflictRow(
    val date: String,
    val symbol: String,
    val type: String,
    val resolution: String,
    val ruleVersion: String,
)

data class ResearchDecisionRow(
    val date: String,
    val symbol: String,
    val side: String,
    val status: String,
    val reason: String,
    val notional: Double?,
    val planId: String,
)

data class ResearchStrategyRow(
    val name: String,
    val totalReturn: Double?,
    val maxDrawdown: Double?,
    val sharpe: Double?,
    val nOrders: Int,
    val constraintViolations: Int,
)

data class ResearchConditionalCell(
    val symbol: String,
    val horizonDays: Int,
    val side: String,
    val regime: String,
    val bucket: String,
    val n: Int,
    val nEff: Double,
    val rate: Double?,
    val ciLo: Double?,
    val ciHi: Double?,
    val medianReturn: Double?,
    val event: String,
) {
    companion object {
        /** Thin cells are useful in the audit ledger but cannot stand alone as a conclusion. */
        const val MIN_CONCLUSION_N_EFF = 10.0
    }
}

data class ResearchBundle(
    val generatedAtUtc: String,
    val researchStatus: String,
    val ruleVersion: String,
    val dataSnapshotId: String,
    val disclaimer: String,
    val signalsEnabled: Boolean,
    val autoTradingEnabled: Boolean,
    val admitted: Int,
    val failed: Int,
    val insufficientEvidence: Int,
    val strategyDecision: String?,
    val tasks: List<ResearchTask>,
    val symbols: List<ResearchSymbolEntry>,
    val history: List<ResearchHistoryRow>,
    val conflicts: List<ResearchConflictRow>,
    val decisions: List<ResearchDecisionRow>,
    val strategyRows: List<ResearchStrategyRow>,
    val conditional: List<ResearchConditionalCell>,
    val costSensitivity: List<String>,
    val frozenBatchPlan: String?,
    val frozenPositionWeights: String?,
    val frozenRiskBudget: String?,
    val versionDataSha: String?,
    val versionConfigSha: String?,
    val versionPreregSha: String?,
    /** Pre-registered drift thresholds (A-06.2). Never re-tuned from observed data. */
    val driftThresholds: DriftThresholds = DriftThresholds(),
    /** Pooled research expectations used as the drift baseline (A-06.2). */
    val driftExpectations: List<DriftExpectation> = emptyList(),
    /** Bundle schema version from meta.bundle_version (App 2.2). */
    val bundleVersion: String = "",
    /** Strategy-gate admitted model count (`admission.strategy_gates.models_admitted`). */
    val modelAdmittedCount: Int = 0,
    /** Number of tasks whose raw task gate passed (e.g. ETH_7_top_risk). */
    val taskRawPassCount: Int = 0,
    val taskFailCount: Int = 0,
    val taskInsufficientEvidenceCount: Int = 0,
) {
    /** True only when a model is truly admitted AND the product signal switch is open. */
    val canEmitSignalReference: Boolean
        get() = signalsEnabled && modelAdmittedCount > 0 &&
            strategyDecision.equals("PASS", ignoreCase = true) && admitted > 0

    val isAdmitted: Boolean get() = admitted > 0 && signalsEnabled

    /**
     * Expectation lookup for the drift monitor (read-only).
     *
     * 1) the per-symbol conditional cell (score>=50, bottom side) of the same regime;
     * 2) the pooled research expectation for that regime;
     * 3) null -> the card shows "no comparable baseline" instead of guessing.
     */
    fun driftExpectationFor(symbol: String, regime: String, horizonDays: Int): DriftExpectation? {
        if (regime.isBlank()) return null
        val cell = conditional.firstOrNull {
            it.symbol == symbol && it.regime == regime && it.bucket == DRIFT_BUCKET &&
                it.horizonDays == horizonDays && it.side == "bottom" && it.rate.isUsableProbability() &&
                it.n > 0 && it.nEff.isFinite() && it.nEff >= ResearchConditionalCell.MIN_CONCLUSION_N_EFF
        }
        if (cell != null) {
            val base = conditional.firstOrNull {
                it.symbol == symbol && it.regime == regime && it.bucket == "ALL" &&
                    it.horizonDays == horizonDays && it.side == "bottom" && it.rate.isUsableProbability() &&
                    it.n > 0 && it.nEff.isFinite() && it.nEff >= ResearchConditionalCell.MIN_CONCLUSION_N_EFF
            }
            return DriftExpectation(
                symbol = symbol,
                regime = regime,
                horizonDays = horizonDays,
                bucket = DRIFT_BUCKET,
                rate = cell.rate,
                ciLo = cell.ciLo,
                ciHi = cell.ciHi,
                baseRate = base?.rate,
                sampleSize = cell.n,
                nEff = cell.nEff,
            )
        }
        return driftExpectations.firstOrNull {
            it.regime == regime && it.horizonDays == horizonDays && it.rate.isUsableProbability() &&
                it.sampleSize > 0 && it.nEff?.let { nEff ->
                    nEff.isFinite() && nEff >= ResearchConditionalCell.MIN_CONCLUSION_N_EFF
                } == true
        }
    }

    companion object {
        /** The expectation bucket the live drift population is conditioned on (A-06.2). */
        const val DRIFT_BUCKET = "score>=50"
    }
}

private fun Double?.isUsableProbability(): Boolean =
    this?.let { it.isFinite() && it in 0.0..1.0 } == true

/**
 * Outcome of loading the read-only research bundle.
 *
 * The failure modes are kept apart on purpose: a missing asset and a malformed
 * payload need different fixes. The loader used to collapse both into a silent
 * `null` via `getOrNull()`, which is why a single bare `NaN` token degraded the
 * whole research page to "unavailable" with no diagnostic at all.
 */
sealed interface ResearchBundleLoadResult {
    /** App 2.2: carries the byte-level SHA-256 and size of the asset that was parsed. */
    data class Loaded(
        val bundle: ResearchBundle,
        val sha256: String = "",
        val byteSize: Int = 0,
    ) : ResearchBundleLoadResult

    data class AssetMissing(val assetName: String) : ResearchBundleLoadResult

    data class ParseFailed(val assetName: String, val detail: String) : ResearchBundleLoadResult

    data class ReadFailed(val assetName: String, val detail: String) : ResearchBundleLoadResult
}

/** Single-line, length-capped summary of a failure so the UI can show it. */
private fun Throwable.describeForUser(): String {
    val raw = message?.takeIf { it.isNotBlank() } ?: this::class.java.simpleName
    return raw.replace(Regex("\\s+"), " ").trim().take(180)
}

object ResearchBundleLoader {

    const val ASSET_NAME = "research_bundle.json"

    /**
     * Process-wide memo of the frozen asset.
     *
     * The bundle is a ~260 KB immutable artifact that used to be re-read and re-parsed on
     * every worker invocation and again on every recomposition of the research tab. Parsing
     * it on the main thread during composition is a measurable jank source, so callers now
     * share one cached result and load it off the main thread.
     */
    @Volatile
    private var cached: ResearchBundleLoadResult? = null

    /** Loads and parses the bundle while keeping the failure reason visible. */
    fun load(context: Context): ResearchBundleLoadResult {
        cached?.let { return it }
        val result = readAndParse(context)
        cached = result
        return result
    }

    /** Convenience accessor for callers that only need the bundle itself. */
    fun loadBundle(context: Context): ResearchBundle? =
        (load(context) as? ResearchBundleLoadResult.Loaded)?.bundle

    private fun readAndParse(context: Context): ResearchBundleLoadResult = try {
        val bytes = context.assets.open(ASSET_NAME).use { it.readBytes() }
        val raw = String(bytes, Charsets.UTF_8)
        val bundle = parse(JSONObject(raw))
        ResearchBundleLoadResult.Loaded(
            bundle = bundle,
            sha256 = ResearchBundleIntegrityChecker.sha256Hex(bytes),
            byteSize = bytes.size,
        )
    } catch (e: FileNotFoundException) {
        ResearchBundleLoadResult.AssetMissing(ASSET_NAME)
    } catch (e: JSONException) {
        ResearchBundleLoadResult.ParseFailed(ASSET_NAME, e.describeForUser())
    } catch (e: IOException) {
        ResearchBundleLoadResult.ReadFailed(ASSET_NAME, e.describeForUser())
    } catch (e: RuntimeException) {
        ResearchBundleLoadResult.ParseFailed(ASSET_NAME, e.describeForUser())
    }

    private fun parse(root: JSONObject): ResearchBundle {
        val meta = root.optJSONObject("meta") ?: JSONObject()
        val admission = root.optJSONObject("admission") ?: JSONObject()
        val symbols = root.optJSONArray("symbols").mapObjects { obj ->
            val confidence = obj.optJSONObject("confidence") ?: JSONObject()
            ResearchSymbolEntry(
                symbol = obj.optString("symbol"),
                date = obj.optString("date"),
                marketRegime = obj.optString("market_regime"),
                marketRegimeV2 = obj.optString("market_regime_v2"),
                dataQualityOk = obj.optBoolean("data_quality_ok", true),
                baselineBottomScore = obj.optInt("baseline_bottom_score"),
                baselineTopScore = obj.optInt("baseline_top_score"),
                confidence = ResearchConfidence(
                    dataCompleteness = confidence.optDoubleOrNull("data_completeness"),
                    calibrationConfidence = confidence.optDoubleOrNull("calibration_confidence"),
                    modelUncertainty = confidence.optDoubleOrNull("model_uncertainty"),
                    modelCertainty = confidence.optDoubleOrNull("model_certainty"),
                    regimeSupport = confidence.optDoubleOrNull("regime_support"),
                    combined = confidence.optDoubleOrNull("combined"),
                ),
                horizonAgreement = obj.optDoubleOrNull("horizon_agreement"),
                horizons = obj.optJSONArray("horizons").mapObjects { horizon ->
                    ResearchHorizon(
                        horizonDays = horizon.optInt("horizon_days"),
                        pPositive = horizon.optDoubleOrNull("p_positive"),
                        pNegative = horizon.optDoubleOrNull("p_negative"),
                        expectedReturn = horizon.optDoubleOrNull("expected_return"),
                        expectedDrawdown = horizon.optDoubleOrNull("expected_drawdown"),
                        tailRisk = horizon.optDoubleOrNull("tail_risk"),
                        model = horizon.optString("model"),
                        decision = horizon.optString("decision"),
                        calibration = horizon.optString("calibration"),
                        probabilityLabel = horizon.optString("probability_label"),
                        oosBrier = horizon.optDoubleOrNull("oos_brier"),
                        oosBrierBaseline = horizon.optDoubleOrNull("oos_brier_baseline"),
                        neffOos = horizon.optDoubleOrNull("neff_oos"),
                    )
                },
            )
        }
        val history = root.optJSONArray("history").mapObjects { obj ->
            ResearchHistoryRow(
                date = obj.optString("date"),
                symbol = obj.optString("symbol"),
                pPositive30 = obj.optDoubleOrNull("p_positive_30"),
                pNegative30 = obj.optDoubleOrNull("p_negative_30"),
                baselineBottomScore = obj.optInt("baseline_bottom_score"),
                baselineTopScore = obj.optInt("baseline_top_score"),
                marketRegime = obj.optString("market_regime"),
            )
        }
        val conflicts = root.optJSONArray("conflicts").mapObjects { obj ->
            ResearchConflictRow(
                date = obj.optString("date"),
                symbol = obj.optString("symbol"),
                type = obj.optString("conflict_type"),
                resolution = obj.optString("resolution"),
                ruleVersion = obj.optString("rule_version"),
            )
        }
        val decisions = root.optJSONArray("decisions").mapObjects { obj ->
            ResearchDecisionRow(
                date = obj.optString("date"),
                symbol = obj.optString("symbol"),
                side = obj.optString("side"),
                status = obj.optString("status"),
                reason = obj.optString("reason"),
                notional = obj.optDoubleOrNull("notional"),
                planId = obj.optString("plan_id"),
            )
        }
        val oos = root.optJSONObject("oos") ?: JSONObject()
        val strategyRows = oos.optJSONArray("strategy_table").mapObjects { obj ->
            ResearchStrategyRow(
                name = obj.optString("strategy"),
                totalReturn = obj.optDoubleOrNull("total_return"),
                maxDrawdown = obj.optDoubleOrNull("max_drawdown"),
                sharpe = obj.optDoubleOrNull("sharpe"),
                nOrders = obj.optInt("n_orders"),
                constraintViolations = obj.optInt("constraint_violations"),
            )
        }
        val costSensitivity = oos.optJSONArray("cost_sensitivity").mapObjects { obj ->
            val scenario = obj.optString("scenario")
            val roundTrip = "%.4f".format(obj.optDouble("round_trip"))
            val ret = obj.optDoubleOrNull("total_return")
            val retText = ret?.let { "%.4f".format(it) } ?: "-"
            scenario + ": 往返 " + roundTrip + " -> 收益 " + retText
        }
        val frozen = root.optJSONObject("frozen_decision_layer") ?: JSONObject()
        val versions = root.optJSONObject("versions") ?: JSONObject()
        val parsedTasks = admission.optJSONArray("tasks").mapObjects { obj ->
            ResearchTask(
                task = obj.optString("task"),
                model = obj.optString("model"),
                decision = obj.optString("decision"),
                oosBrier = obj.optDoubleOrNull("oos_brier"),
                m0Brier = obj.optDoubleOrNull("m0_brier"),
                m1Brier = obj.optDoubleOrNull("m1_brier"),
                oosEce = obj.optDoubleOrNull("oos_ece"),
                calibration = obj.optString("calibration"),
                neffOos = obj.optDoubleOrNull("neff_oos"),
                sampleGate = obj.optBoolean("sample_gate"),
            )
        }
        return ResearchBundle(
            generatedAtUtc = meta.optString("generated_at_utc"),
            researchStatus = meta.optString("research_status"),
            ruleVersion = meta.optString("rule_version"),
            dataSnapshotId = meta.optString("data_snapshot_id"),
            disclaimer = meta.optString("disclaimer"),
            signalsEnabled = meta.optBoolean("signals_enabled", false),
            autoTradingEnabled = meta.optBoolean("auto_trading_enabled", false),
            admitted = admission.optInt("admitted"),
            failed = admission.optInt("failed"),
            insufficientEvidence = admission.optInt("insufficient_evidence"),
            strategyDecision = admission.optString("strategy_decision"),
            tasks = parsedTasks,
            symbols = symbols,
            history = history,
            conflicts = conflicts,
            decisions = decisions,
            strategyRows = strategyRows,
            conditional = root.optJSONObject("conditional_statistics")
                ?.optJSONArray("cells")
                ?.mapObjects { obj ->
                    ResearchConditionalCell(
                        symbol = obj.optString("symbol"),
                        horizonDays = obj.optInt("horizon_days"),
                        side = obj.optString("side"),
                        regime = obj.optString("regime"),
                        bucket = obj.optString("bucket"),
                        n = obj.optInt("n"),
                        nEff = obj.optDouble("n_eff", 0.0),
                        rate = obj.optDoubleOrNull("rate"),
                        ciLo = obj.optDoubleOrNull("ci_lo"),
                        ciHi = obj.optDoubleOrNull("ci_hi"),
                        medianReturn = obj.optDoubleOrNull("median_return"),
                        event = obj.optString("event"),
                    )
                }
                ?: emptyList(),
            costSensitivity = costSensitivity,
            frozenBatchPlan = frozen.optString("plan"),
            frozenPositionWeights = frozen.optJSONObject("position_weights")?.toString(),
            frozenRiskBudget = frozen.optJSONObject("risk_budget")?.toString(),
            versionDataSha = versions.optString("data_snapshot_sha256"),
            versionConfigSha = versions.optString("research_config_sha256"),
            versionPreregSha = versions.optString("prereg_sha256"),
            driftThresholds = DriftThresholds(
                normalMinSamples = root.optJSONObject("drift_expectations")
                    ?.optJSONObject("thresholds")
                    ?.optInt("normal_min_samples", 8) ?: 8,
                pauseMinSamples = root.optJSONObject("drift_expectations")
                    ?.optJSONObject("thresholds")
                    ?.optInt("pause_min_samples", 20) ?: 20,
                pauseShortfall = root.optJSONObject("drift_expectations")
                    ?.optJSONObject("thresholds")
                    ?.optDouble("pause_shortfall", 0.10) ?: 0.10,
            ),
            driftExpectations = root.optJSONObject("drift_expectations")
                ?.optJSONArray("expectations")
                ?.mapObjects { obj ->
                    DriftExpectation(
                        symbol = null,
                        regime = obj.optString("scope_value"),
                        horizonDays = obj.optInt("horizon_days"),
                        bucket = obj.optString("bucket"),
                        rate = obj.optDoubleOrNull("rate"),
                        ciLo = obj.optDoubleOrNull("ci_lo"),
                        ciHi = obj.optDoubleOrNull("ci_hi"),
                        baseRate = obj.optDoubleOrNull("base_rate"),
                        sampleSize = obj.optInt("n"),
                        nEff = obj.optDoubleOrNull("n_eff"),
                    )
                }
                ?: emptyList(),
            bundleVersion = meta.optString("bundle_version"),
            modelAdmittedCount = admission.optJSONObject("strategy_gates")
                ?.optInt("models_admitted", 0) ?: 0,
            taskRawPassCount = parsedTasks.count { it.decision.equals("PASS", ignoreCase = true) },
            taskFailCount = parsedTasks.count { it.decision.equals("FAIL", ignoreCase = true) },
            taskInsufficientEvidenceCount = parsedTasks.count {
                it.decision.equals("INSUFFICIENT_EVIDENCE", ignoreCase = true)
            },
        )
    }
}

private inline fun <T> JSONArray?.mapObjects(block: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (index in 0 until length()) {
        val item = optJSONObject(index) ?: continue
        out.add(block(item))
    }
    return out
}

private fun JSONObject.optDoubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val value = optDouble(key, Double.NaN)
    return if (value.isFinite()) value else null
}
