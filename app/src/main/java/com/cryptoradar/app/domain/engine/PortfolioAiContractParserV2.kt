package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.PortfolioAiOpinionV2
import com.cryptoradar.app.domain.model.PortfolioReadthroughV2
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

sealed interface PortfolioAiParseResult {
    data class Success(val opinion: PortfolioAiOpinionV2) : PortfolioAiParseResult
    data class Failure(val reason: String) : PortfolioAiParseResult
}

/**
 * Local parser for `account_opinion.v2`.
 *
 * Strict on semantics (all required fields, enum values, 1..3 findings, non-empty
 * evidence ids) but tolerant of harmless transport/format variance from the model:
 * a single wrapping Markdown code fence or leading/trailing prose around exactly
 * one JSON object is unwrapped; enum letter case is normalized; an over-long
 * executive summary is truncated to 80 code points; optional empty arrays
 * (`counter_evidence_ids`, `blind_spots`, `data_limitations`) may be omitted or
 * null. Truncated/malformed JSON, missing required fields and unknown evidence
 * ids still fail with a specific Chinese reason.
 */
object PortfolioAiContractParserV2 {

    private const val MAX_SUMMARY_CHARS = 80
    private const val MAX_FIELD_CHARS = 600
    private const val MAX_ARRAY_ITEMS = 20
    private const val MAX_TITLE_CHARS = 120
    private const val MAX_FINDING_ID_CHARS = 32
    private val CODE_FENCE = Regex("^```(?:json|JSON)?\\s*([\\s\\S]*?)\\s*```$")

    fun parse(raw: String): PortfolioAiOpinionV2? =
        (parseDetailed(raw) as? PortfolioAiParseResult.Success)?.opinion

    fun parseDetailed(raw: String): PortfolioAiParseResult {
        val jsonText = extractJsonObject(raw)
            ?: return fail("AI 返回不是有效的 JSON 对象（可能被截断或混入说明文字），请重试")
        val json = runCatching { JSONObject(jsonText) }.getOrNull()
            ?: return fail("AI 返回的 JSON 格式损坏（常见原因：输出被截断），请重试")

        if (json.optString("contract_version").trim() != "account_opinion.v2") {
            return fail("AI 返回的契约版本不匹配，请重试")
        }
        val inputSnapshotId = json.optString("input_snapshot_id").trim()
        if (inputSnapshotId.isEmpty()) return fail("AI 返回缺少输入快照标识")
        val overallStatus = enumValue<AccountAnalysisOverallStatus>(json.optString("overall_status"))
            ?: return fail("AI 返回的总体状态取值无效")
        val rawSummary = json.optString("executive_summary").trim()
        if (rawSummary.isEmpty()) return fail("AI 返回缺少核心结论摘要")
        val summary = truncateCodePoints(rawSummary, MAX_SUMMARY_CHARS)

        val findingsJson = json.optJSONArray("key_findings")
            ?: return fail("AI 返回缺少关键发现列表")
        if (findingsJson.length() !in 0..3) {
            return fail("AI 返回的关键发现数量需为 0–3 条（当前 ${findingsJson.length()} 条）")
        }
        val findings = mutableListOf<AiKeyFindingV2>()
        val ids = mutableSetOf<String>()
        for (i in 0 until findingsJson.length()) {
            val f = findingsJson.optJSONObject(i)
                ?: return fail("AI 返回的第 ${i + 1} 条关键发现格式无效")
            val prefix = "AI 返回的第 ${i + 1} 条关键发现"
            val findingId = f.optString("finding_id").trim()
            if (findingId.isEmpty()) return fail("$prefix 缺少发现编号")
            if (!ids.add(findingId)) return fail("$prefix 的发现编号重复")
            val title = f.optString("title").trim()
            if (title.isEmpty()) return fail("$prefix 缺少标题")
            val severity = enumValue<AnalysisSeverity>(f.optString("severity"))
                ?: return fail("$prefix 的风险等级取值无效")
            val confidence = enumValue<AnalysisConfidence>(f.optString("confidence"))
                ?: return fail("$prefix 的置信度取值无效")
            val claim = f.optString("claim").trim()
            if (claim.isEmpty()) return fail("$prefix 缺少判断内容")
            val evidenceArray = f.optJSONArray("evidence_ids")
                ?: return fail("$prefix 缺少证据编号列表")
            val evidenceIds = stringArray(evidenceArray, allowEmpty = false)
                ?: return fail("$prefix 的证据编号列表无效或为空")
            val riskPath = f.optString("risk_path").trim()
            if (riskPath.isEmpty()) return fail("$prefix 缺少风险传导路径")
            val counterIds = optionalStringArray(f, "counter_evidence_ids")
                ?: return fail("$prefix 的反面证据列表格式无效")
            val whatToWatch = f.optString("what_to_watch").trim()
            if (whatToWatch.isEmpty()) return fail("$prefix 缺少观察条件")
            val invalidatedIf = f.optString("invalidated_if").trim()
            if (invalidatedIf.isEmpty()) return fail("$prefix 缺少失效条件")
            findings += AiKeyFindingV2(
                findingId = findingId.take(MAX_FINDING_ID_CHARS),
                title = title.take(MAX_TITLE_CHARS),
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

        val rt = json.optJSONObject("portfolio_readthrough")
            ?: return fail("AI 返回缺少组合维度解读")
        fun readthroughPart(key: String, label: String): Result<String> {
            val value = rt.optString(key).trim()
            return if (value.isNotEmpty()) Result.success(value.take(MAX_FIELD_CHARS))
            else Result.failure(IllegalArgumentException("AI 返回的组合解读缺少「$label」"))
        }
        val structureText = readthroughPart("structure", "账户结构").getOrElse { return fail(it.message.orEmpty()) }
        val historyText = readthroughPart("history", "历史变化").getOrElse { return fail(it.message.orEmpty()) }
        val correlationText = readthroughPart("correlation", "资产联动").getOrElse { return fail(it.message.orEmpty()) }
        val marketText = readthroughPart("market", "市场环境").getOrElse { return fail(it.message.orEmpty()) }
        val stressText = readthroughPart("stress", "压力情景").getOrElse { return fail(it.message.orEmpty()) }

        val blindSpots = optionalStringArray(json, "blind_spots")
            ?: return fail("AI 返回的盲区列表格式无效")
        val dataLimitations = optionalStringArray(json, "data_limitations")
            ?: return fail("AI 返回的数据限制列表格式无效")
        val asOfRaw = json.opt("as_of_ms")
        val asOfMillis = (asOfRaw as? Number)?.toLong()
            ?: (asOfRaw as? String)?.trim()?.toLongOrNull()
            ?: return fail("AI 返回的分析时间戳无效")

        return PortfolioAiParseResult.Success(
            PortfolioAiOpinionV2(
                contractVersion = "account_opinion.v2",
                inputSnapshotId = inputSnapshotId,
                overallStatus = overallStatus,
                executiveSummary = summary,
                keyFindings = findings,
                readthrough = PortfolioReadthroughV2(
                    structure = structureText,
                    history = historyText,
                    correlation = correlationText,
                    market = marketText,
                    stress = stressText,
                ),
                blindSpots = blindSpots,
                dataLimitations = dataLimitations,
                asOfMillis = asOfMillis,
            ),
        )
    }

    /** Accepts strict JSON, one outer code fence, or a single JSON object surrounded by prose. */
    private fun extractJsonObject(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        CODE_FENCE.matchEntire(text)?.let { match ->
            text = match.groupValues[1].trim()
        }
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            end = i
                            break
                        }
                    }
                }
            }
        }
        if (end < 0) return null
        // Reject multiple concatenated JSON objects; harmless trailing prose is ignored.
        val trailing = text.substring(end + 1)
        if (trailing.contains('{') || trailing.contains('}')) return null
        return text.substring(start, end + 1)
    }

    private fun stringArray(array: JSONArray, allowEmpty: Boolean): List<String>? {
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

    private fun optionalStringArray(json: JSONObject, key: String): List<String>? {
        if (!json.has(key) || json.isNull(key)) return emptyList()
        val array = json.optJSONArray(key) ?: return null
        return stringArray(array, allowEmpty = true)
    }

    private inline fun <reified T : Enum<T>> enumValue(raw: String?): T? {
        val normalized = raw?.trim()?.uppercase(Locale.US) ?: return null
        return enumValues<T>().firstOrNull { it.name == normalized }
    }

    private fun truncateCodePoints(text: String, max: Int): String {
        val length = text.codePointCount(0, text.length)
        if (length <= max) return text
        val end = text.offsetByCodePoints(0, max - 1)
        return text.substring(0, end) + "…"
    }

    private fun fail(reason: String): PortfolioAiParseResult.Failure = PortfolioAiParseResult.Failure(reason)
}
