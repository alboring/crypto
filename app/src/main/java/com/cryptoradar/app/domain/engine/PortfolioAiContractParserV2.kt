package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.PortfolioAiOpinionV2
import com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2
import com.cryptoradar.app.domain.model.PortfolioReadthroughV2
import org.json.JSONArray
import org.json.JSONObject

/**
 * Strict parser for `account_opinion.v2`. Requires raw JSON (no Markdown fences),
 * all fields, exact enum values, 1..3 findings and all finding keys. Any violation
 * rejects the whole response; no partial result is ever returned.
 */
object PortfolioAiContractParserV2 {

    private const val MAX_SUMMARY_CHARS = 80
    private const val MAX_FIELD_CHARS = 600
    private const val MAX_ARRAY_ITEMS = 12

    fun parse(raw: String): PortfolioAiOpinionV2? {
        val text = raw.trim()
        // Reject Markdown/code fences, truncated JSON and any non-object wrapper.
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (json.opt("contract_version") != "account_opinion.v2") return null
        val inputSnapshotId = json.optString("input_snapshot_id").trim().takeIf { it.isNotEmpty() } ?: return null
        val overallStatus = enumValue<AccountAnalysisOverallStatus>(json.optString("overall_status")) ?: return null
        val summary = json.optString("executive_summary").trim().takeIf { it.isNotEmpty() && codePointLength(it) <= MAX_SUMMARY_CHARS }
            ?: return null
        val findingsJson = json.optJSONArray("key_findings") ?: return null
        if (findingsJson.length() !in 1..3) return null
        val findings = mutableListOf<AiKeyFindingV2>()
        val ids = mutableSetOf<String>()
        for (i in 0 until findingsJson.length()) {
            val f = findingsJson.optJSONObject(i) ?: return null
            val findingId = f.optString("finding_id").trim().takeIf { it.isNotEmpty() } ?: return null
            if (!ids.add(findingId)) return null
            val title = f.optString("title").trim().takeIf { it.isNotEmpty() } ?: return null
            val severity = enumValue<AnalysisSeverity>(f.optString("severity")) ?: return null
            val confidence = enumValue<AnalysisConfidence>(f.optString("confidence")) ?: return null
            val claim = f.optString("claim").trim().takeIf { it.isNotEmpty() } ?: return null
            val evidenceIds = stringArray(f.optJSONArray("evidence_ids"), allowEmpty = false) ?: return null
            val riskPath = f.optString("risk_path").trim().takeIf { it.isNotEmpty() } ?: return null
            if (!f.has("counter_evidence_ids") || f.isNull("counter_evidence_ids")) return null
            val counterIds = stringArray(f.optJSONArray("counter_evidence_ids"), allowEmpty = true) ?: return null
            val whatToWatch = f.optString("what_to_watch").trim().takeIf { it.isNotEmpty() } ?: return null
            val invalidatedIf = f.optString("invalidated_if").trim().takeIf { it.isNotEmpty() } ?: return null
            findings += AiKeyFindingV2(
                findingId = findingId.take(32),
                title = title.take(120),
                severity = severity,
                confidence = confidence,
                claim = claim.take(MAX_FIELD_CHARS),
                evidenceIds = evidenceIds.distinct(),
                riskPath = riskPath.take(MAX_FIELD_CHARS),
                counterEvidenceIds = counterIds.distinct(),
                whatToWatch = whatToWatch.take(MAX_FIELD_CHARS),
                invalidatedIf = invalidatedIf.take(MAX_FIELD_CHARS),
            )
        }
        val rt = json.optJSONObject("portfolio_readthrough") ?: return null
        val readthrough = PortfolioReadthroughV2(
            structure = rt.optString("structure").trim().takeIf { it.isNotEmpty() } ?: return null,
            history = rt.optString("history").trim().takeIf { it.isNotEmpty() } ?: return null,
            correlation = rt.optString("correlation").trim().takeIf { it.isNotEmpty() } ?: return null,
            market = rt.optString("market").trim().takeIf { it.isNotEmpty() } ?: return null,
            stress = rt.optString("stress").trim().takeIf { it.isNotEmpty() } ?: return null,
        )
        val blindSpots = stringArray(json.optJSONArray("blind_spots"), allowEmpty = true) ?: return null
        val dataLimitations = stringArray(json.optJSONArray("data_limitations"), allowEmpty = true) ?: return null
        val asOfRaw = json.opt("as_of_ms") ?: return null
        val asOfMillis = when (asOfRaw) {
            is Number -> asOfRaw.toLong()
            else -> return null
        }
        return PortfolioAiOpinionV2(
            contractVersion = "account_opinion.v2",
            inputSnapshotId = inputSnapshotId,
            overallStatus = overallStatus,
            executiveSummary = summary,
            keyFindings = findings,
            readthrough = readthrough,
            blindSpots = blindSpots,
            dataLimitations = dataLimitations,
            asOfMillis = asOfMillis,
        )
    }

    private fun stringArray(array: JSONArray?, allowEmpty: Boolean): List<String>? {
        if (array == null) return null
        if (!allowEmpty && array.length() == 0) return null
        if (array.length() > MAX_ARRAY_ITEMS) return null
        val out = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val value = array.opt(i)
            if (value !is String) return null
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return null
            out += trimmed.take(MAX_FIELD_CHARS)
        }
        return out
    }

    private inline fun <reified T : Enum<T>> enumValue(raw: String): T? =
        enumValues<T>().firstOrNull { it.name == raw.trim() }

    private fun codePointLength(text: String): Int = text.codePointCount(0, text.length)
}
