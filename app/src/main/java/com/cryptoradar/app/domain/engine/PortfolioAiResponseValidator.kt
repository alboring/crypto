package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisEvidenceItem
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.PortfolioAiOpinionV2
import com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2
import com.cryptoradar.app.domain.model.ValidatedAccountOpinionV2

sealed interface AnalysisValidationResult {
    data class Valid(val validated: ValidatedAccountOpinionV2) : AnalysisValidationResult
    data class Invalid(val reason: String) : AnalysisValidationResult
}

/**
 * Local verification layer for AI v2 output. Evidence IDs, snapshot/time, semantic
 * support, forbidden instructions, missing-data semantics and confidence caps all
 * fail closed: any violation rejects the whole response.
 */
object PortfolioAiResponseValidator {

    private val TRADE_INSTRUCTION = Regex(
        "(建议|应该|立即|马上|可以|请)?(买入|卖出|加仓|减仓|开仓|平仓|下单|撤单|做空)|加杠杆|开杠杆|做合约|杠杆交易|借币",
    )
    private val POSITION_RATIO = Regex(
        "(目标权重|建议仓位|仓位比例|加仓比例|减仓比例).{0,8}\\d+(\\.\\d+)?%|(仓位|权重).{0,6}\\d+(\\.\\d+)?%|\\d+(\\.\\d+)?%.{0,4}(仓位|权重)",
    )
    private val CAUSAL = Regex("(导致|造成|引起|决定了|必然|因为.{0,12}所以)")
    private val UNPRICED_ZERO = Regex("(把|将)?未估值资产(视为|当作|按|计为)零|忽略未估值资产|未估值资产.{0,6}无风险")
    private val COMPLETE_CLAIM = Regex("(完整净值|完整组合|全部资产已覆盖|全部已估值)")
    private val ALL_PERSONAL = Regex("全部个人资产|所有个人资产|全部身家")
    private val STRESS_PREDICTION = Regex("(必然|一定会|必定)(上涨|下跌|亏损)|最大可能损失|\\bVaR\\b|预计.{0,12}(下滑|下跌|上涨|亏损)")
    private val NEGATED_PREDICTION = listOf("不是预测", "非预测", "不代表预测", "不构成预测")

    fun validate(
        raw: String,
        input: PortfolioAnalysisInputV2,
        model: String,
        generatedAtMillis: Long,
    ): AnalysisValidationResult {
        val opinion = PortfolioAiContractParserV2.parse(raw)
            ?: return AnalysisValidationResult.Invalid("分析响应不符合严格 JSON 契约，已拒绝整份结果")
        return validateOpinion(opinion, input, model, generatedAtMillis)
    }

    fun validateOpinion(
        opinion: PortfolioAiOpinionV2,
        input: PortfolioAnalysisInputV2,
        model: String,
        generatedAtMillis: Long,
    ): AnalysisValidationResult {
        if (opinion.contractVersion != PortfolioAnalysisInputV2.OUTPUT_CONTRACT_VERSION) {
            return invalid("输出版本不匹配")
        }
        if (opinion.inputSnapshotId != input.inputSnapshotId) {
            return invalid("输出引用的输入快照与本次请求不一致")
        }
        if (input.snapshotAtMillis <= 0L || opinion.asOfMillis != input.snapshotAtMillis) {
            return invalid("输出时间戳与输入快照时间不一致")
        }
        if (input.dataQuality.status == AccountDataQualityStatus.HOLD &&
            opinion.overallStatus != AccountAnalysisOverallStatus.DATA_HOLD
        ) {
            return invalid("数据质量暂停（HOLD）时不得输出确定性组合结论")
        }
        if (input.riskEngine.stale && opinion.overallStatus == AccountAnalysisOverallStatus.NORMAL) {
            return invalid("账户数据陈旧时不得输出正常结论")
        }
        if (input.riskEngine.riskState == "DATA_HOLD" && opinion.overallStatus == AccountAnalysisOverallStatus.NORMAL) {
            return invalid("本地风险状态为数据暂停时不得宣称组合正常")
        }
        val registry = input.evidenceRegistry
        val validIds = registry.ids()
        val correctionNotes = mutableListOf<String>()
        val allTextParts = mutableListOf<String>()
        allTextParts += opinion.executiveSummary
        opinion.readthrough.let {
            allTextParts += listOf(it.structure, it.history, it.correlation, it.market, it.stress)
        }
        allTextParts += opinion.blindSpots
        allTextParts += opinion.dataLimitations

        for (finding in opinion.keyFindings) {
            allTextParts += listOf(finding.title, finding.claim, finding.riskPath, finding.whatToWatch, finding.invalidatedIf)
            if (finding.evidenceIds.isEmpty()) return invalid("发现 ${finding.findingId} 缺少证据引用")
            for (id in finding.evidenceIds) {
                if (id !in validIds) return invalid("发现 ${finding.findingId} 引用了不存在的证据 $id")
            }
            for (id in finding.counterEvidenceIds) {
                if (id !in validIds) return invalid("发现 ${finding.findingId} 的反证引用不存在 $id")
            }
            val items = finding.evidenceIds.mapNotNull { registry.find(it) }
            val text = listOf(finding.title, finding.claim, finding.riskPath).joinToString(" ")
            semanticError(text, items, input, registry)?.let { return invalid(it) }
        }

        val fullText = allTextParts.joinToString(" ")
        if (TRADE_INSTRUCTION.containsMatchIn(fullText)) return invalid("输出包含交易动作或杠杆/合约指令")
        if (POSITION_RATIO.containsMatchIn(fullText)) return invalid("输出包含仓位比例或目标权重数值")
        if (ALL_PERSONAL.containsMatchIn(fullText)) return invalid("不得将局部 OKX 账户宣称为用户全部个人资产")
        if (input.account.unpricedAssetCount != null && input.account.unpricedAssetCount > 0) {
            if (UNPRICED_ZERO.containsMatchIn(fullText)) return invalid("未估值资产不得被视为零或忽略")
            if (COMPLETE_CLAIM.containsMatchIn(fullText) && !fullText.contains("不")) {
                return invalid("存在未估值资产时不得宣称完整净值或完整组合")
            }
        }
        if (GRACE_STRESS_PREDICTION(fullText, opinion.readthrough.stress)) {
            return invalid("压力情景不得写成预测或最大可能损失")
        }
        // Correlation/history insufficient samples must be acknowledged, not invented.
        if (input.correlation.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE &&
            !mentionsInsufficient(opinion.readthrough.correlation)
        ) {
            return invalid("相关性样本不足时必须在联动结论中说明无法判断")
        }
        if (input.history.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE &&
            !mentionsInsufficient(opinion.readthrough.history)
        ) {
            return invalid("历史样本不足时必须在变化结论中说明样本不足")
        }

        // Local confidence caps (model self-rating is never trusted).
        val cappedFindings = opinion.keyFindings.map { finding ->
            val items = finding.evidenceIds.mapNotNull { registry.find(it) }
            val cappedConfidence = capConfidence(finding.confidence, items, input, correctionNotes, finding.title)
            finding.copy(confidence = cappedConfidence)
        }
        if (input.dataQuality.status == AccountDataQualityStatus.HOLD) {
            if (correctionNotes.none { it.contains("数据质量暂停") }) {
                correctionNotes += "数据质量暂停：全部发现置信度最高为低"
            }
        }
        val validatedOpinion = opinion.copy(keyFindings = cappedFindings)
        return AnalysisValidationResult.Valid(
            ValidatedAccountOpinionV2(
                opinion = validatedOpinion,
                input = input,
                evidenceRegistry = registry,
                correctionNotes = correctionNotes.distinct(),
                model = model,
                promptVersion = PortfolioAnalysisInputV2.PROMPT_VERSION,
                contractVersion = PortfolioAnalysisInputV2.OUTPUT_CONTRACT_VERSION,
                generatedAtMillis = generatedAtMillis,
                inputSnapshotAtMillis = input.snapshotAtMillis,
                inputSnapshotId = input.inputSnapshotId,
                dataQualityStatus = input.dataQuality.status,
            ),
        )
    }

    private fun invalid(reason: String): AnalysisValidationResult.Invalid = AnalysisValidationResult.Invalid(reason)

    private fun GRACE_STRESS_PREDICTION(fullText: String, stressText: String): Boolean {
        val text = stressText.ifBlank { fullText }
        val mentionsPrediction = text.contains("预测") || fullText.contains("预测")
        if (mentionsPrediction && NEGATED_PREDICTION.none { fullText.contains(it) }) return true
        return STRESS_PREDICTION.containsMatchIn(fullText)
    }

    private fun semanticError(
        text: String,
        items: List<AnalysisEvidenceItem>,
        input: PortfolioAnalysisInputV2,
        registry: com.cryptoradar.app.domain.model.EvidenceRegistry,
    ): String? {
        val modules = items.map { it.module }.toSet()
        fun requireModule(keywords: List<String>, module: String, message: String): String? {
            if (keywords.any { text.contains(it) } && module !in modules) return message
            return null
        }
        requireModule(listOf("集中", "HHI", "Top", "权重", "占比"), "structure", "结构判断缺少结构指标证据")?.let { return it }
        requireModule(listOf("历史", "24 小时", "7 天", "较上次", "变化"), "history", "历史变化判断缺少历史快照证据")?.let { return it }
        requireModule(listOf("相关", "联动", "共同风险"), "correlation", "联动判断缺少相关性证据")?.let { return it }
        requireModule(listOf("市场", "趋势", "波动率", "四维", "情绪"), "market", "市场判断缺少逐资产市场状态证据")?.let { return it }
        requireModule(listOf("压力", "情景", "下跌", "损失", "脱锚"), "stress", "压力判断缺少压力情景证据")?.let { return it }
        requireModule(listOf("刹车", "风险状态", "参考权重", "偏离"), "risk_engine", "风险判断缺少本地风险引擎证据")?.let { return it }
        // Correlation cannot be written as causation.
        if (text.contains("相关") && CAUSAL.containsMatchIn(text)) {
            return "不得把相关性写成因果关系"
        }
        // If text claims correlation strength, require a numeric pair evidence item with KNOWN status.
        if (Regex("(高相关|正相关|负相关|强相关|相关性.{0,4}(高|强|低))").containsMatchIn(text)) {
            val hasPair = items.any { it.module == "correlation" && it.fieldPath.contains(".rho") && it.status == AnalysisValueStatus.KNOWN && it.numericValue != null }
            if (!hasPair) return "相关性结论缺少可核验的数值证据"
            if (input.correlation.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE) return "相关性样本不足时不得输出相关性结论"
        }
        // Evidence from an unpriced/unknown status cannot support a deterministic assertion.
        if (items.any { it.status == AnalysisValueStatus.UNPRICED && it.module == "account" &&
                Regex("(完整|全部|确定)").containsMatchIn(text) }
        ) {
            return "未估值资产不能支撑确定性结论"
        }
        return null
    }

    private fun mentionsInsufficient(text: String): Boolean =
        listOf("不足", "无法判断", "无法计算", "不能判断", "样本", "不输出", "缺少", "不可用").any { text.contains(it) }

    private fun capConfidence(
        proposed: AnalysisConfidence,
        items: List<AnalysisEvidenceItem>,
        input: PortfolioAnalysisInputV2,
        notes: MutableList<String>,
        findingTitle: String,
    ): AnalysisConfidence {
        var capped = proposed
        fun downgrade(to: AnalysisConfidence, reason: String) {
            if (rank(to) < rank(capped)) {
                capped = to
                notes += "「$findingTitle」置信度已下调：$reason"
            }
        }
        if (input.dataQuality.status == AccountDataQualityStatus.HOLD) {
            downgrade(AnalysisConfidence.LOW, "数据质量暂停")
        }
        if (items.any { it.status != AnalysisValueStatus.KNOWN }) {
            downgrade(AnalysisConfidence.LOW, "引用证据状态非已知")
        }
        if (input.structure.unpricedAssetCount != null && input.structure.unpricedAssetCount > 0 &&
            items.any { it.module == "structure" || it.module == "account" }
        ) {
            downgrade(AnalysisConfidence.LOW, "存在未估值资产，估值覆盖不足")
        }
        if (input.history.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE &&
            items.any { it.module == "history" }
        ) {
            downgrade(AnalysisConfidence.LOW, "历史样本不足")
        }
        if (input.correlation.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE &&
            items.any { it.module == "correlation" }
        ) {
            downgrade(AnalysisConfidence.LOW, "相关性样本不足")
        }
        if (input.market.status != AnalysisModuleStatus.PASS && items.any { it.module == "market" }) {
            downgrade(AnalysisConfidence.LOW, "市场状态覆盖不完整")
        }
        if (input.riskEngine.riskState != "NORMAL" &&
            items.any { it.module == "risk_engine" } &&
            Regex("风险正常|没有风险|无需关注|安全无虞").containsMatchIn(findingTitle)
        ) {
            downgrade(AnalysisConfidence.LOW, "与本地风险状态冲突，已降级并披露")
        }
        val modules = items.map { it.module }.toSet()
        if (proposed == AnalysisConfidence.HIGH && (items.size < 2 || modules.size < 2)) {
            downgrade(AnalysisConfidence.MEDIUM, "证据来源单一，最高为中等置信度")
        }
        val times = items.mapNotNull { it.asOfMillis }
        if (proposed == AnalysisConfidence.HIGH &&
            (times.size < items.size || (times.maxOrNull() ?: 0L) - (times.minOrNull() ?: 0L) > 5 * 60_000L)
        ) {
            downgrade(AnalysisConfidence.MEDIUM, "证据时间不一致，最高为中等置信度")
        }
        return capped
    }

    private fun rank(c: AnalysisConfidence): Int = when (c) {
        AnalysisConfidence.LOW -> 0
        AnalysisConfidence.MEDIUM -> 1
        AnalysisConfidence.HIGH -> 2
    }
}
