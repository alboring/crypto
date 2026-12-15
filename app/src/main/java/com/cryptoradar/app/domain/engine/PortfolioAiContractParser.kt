package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.PortfolioAiOpinion
import com.cryptoradar.app.domain.model.PortfolioAiRiskObservation
import org.json.JSONObject

/**
 * Strict local parser for the App 2.3 portfolio opinion contract. A malformed or
 * partial response is rejected as a whole so half an answer is never displayed.
 */
object PortfolioAiContractParser {

    private const val MAX_ITEMS = 8
    private const val MAX_TEXT = 600

    fun parse(raw: String): PortfolioAiOpinion? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        val overall = json.optString("overall_assessment").trim().takeIf { it.isNotEmpty() } ?: return null
        val confidence = when {
            json.has("confidence") && !json.isNull("confidence") -> json.opt("confidence")?.toString()?.trim().orEmpty()
            else -> ""
        }
        if (confidence.isBlank()) return null
        val asOf = json.optString("as_of").trim().takeIf { it.isNotEmpty() } ?: return null
        val topRisksJson = json.optJSONArray("top_risks") ?: return null
        val topRisks = mutableListOf<PortfolioAiRiskObservation>()
        for (i in 0 until minOf(topRisksJson.length(), MAX_ITEMS)) {
            val item = topRisksJson.optJSONObject(i) ?: return null
            val claim = item.optString("claim").trim().takeIf { it.isNotEmpty() } ?: return null
            val evidence = item.optJSONArray("evidence_fields") ?: return null
            if (evidence.length() == 0) return null
            val evidenceFields = (0 until evidence.length()).mapNotNull { index ->
                evidence.optString(index).trim().takeIf { it.isNotEmpty() }
            }
            if (evidenceFields.size != evidence.length()) return null
            val severity = item.optString("severity").trim().takeIf { it.isNotEmpty() } ?: return null
            val reasoning = item.optString("reasoning").trim().takeIf { it.isNotEmpty() } ?: return null
            val change = item.optString("what_would_change_this_view").trim().takeIf { it.isNotEmpty() } ?: return null
            topRisks += PortfolioAiRiskObservation(
                claim = claim.take(MAX_TEXT),
                evidenceFields = evidenceFields.map { it.take(120) },
                severity = severity.take(40),
                reasoning = reasoning.take(MAX_TEXT),
                whatWouldChangeThisView = change.take(MAX_TEXT),
            )
        }
        val allocation = json.requireStringArray("allocation_observations") ?: return null
        val constraints = json.requireStringArray("system_constraints") ?: return null
        val counter = json.requireStringArray("counter_evidence") ?: return null
        val limitations = json.requireStringArray("data_limitations") ?: return null
        return PortfolioAiOpinion(
            overallAssessment = overall.take(MAX_TEXT),
            topRisks = topRisks,
            allocationObservations = allocation,
            systemConstraints = constraints,
            counterEvidence = counter,
            dataLimitations = limitations,
            confidence = confidence.take(40),
            asOf = asOf.take(64),
        )
    }

    private fun JSONObject.requireStringArray(key: String): List<String>? {
        val array = optJSONArray(key) ?: return null
        val out = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val text = array.optString(i).trim()
            if (text.isEmpty()) return null
            out += text.take(MAX_TEXT)
        }
        return out
    }
}
