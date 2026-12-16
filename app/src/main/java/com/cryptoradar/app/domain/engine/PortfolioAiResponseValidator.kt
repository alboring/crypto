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
import java.util.Locale

sealed interface AnalysisValidationResult {
    data class Valid(val validated: ValidatedAccountOpinionV2) : AnalysisValidationResult
    data class Invalid(val reason: String) : AnalysisValidationResult
}

/**
 * Local verification layer for AI v2 output. Evidence IDs, snapshot/time, semantic
 * support, forbidden instructions, missing-data semantics and confidence caps all
 * fail closed: any violation rejects the whole response.
 *
 * Semantic dimension checks are clause-aware: a clause that only states a data
 * limitation ("市场数据不足，无法判断趋势") does not require market evidence, and
 * generic weight/share mentions may be backed by structure, account or risk-engine
 * evidence. Affirmative conclusions still require evidence from the matching module.
 */
object PortfolioAiResponseValidator {

    private val TRADE_ACTION = Regex(
        "买入|卖出|加仓|减仓|开仓|平仓|下单|撤单|做空|做多|加杠杆|开杠杆|做合约|杠杆交易|借币",
    )
    private val NEGATION_TOKEN = Regex("(不|不要|不应|不得|不可|不能|不宜|无需|无须|避免|禁止|并非|不是|不构成|没有|别|勿|未)")
    private val NEGATED_TRADE_TAIL = Regex(
        "^(建议|急于|考虑|需要|要|必|用|应|能|可|得|是|构成|属于|代表|进行|做|操作|再|直接|立即|马上|现在|盲目|任何|" +
            "频繁|追高|追涨|杀跌|轻易|随便|过度|激进|重仓|大幅|继续|一次性|加|减|仓|或|和|与|及|的|地|买|卖|开|平|下|撤|" +
            "空|多|杠杆|合约|交易|信号|动作|追|高|杀|跌|持|有|再|也|都|均|并)*$",
    )
    private val TARGET_RATIO_DIRECT = Regex(
        "(目标权重|目标仓位|建议仓位|建议权重|仓位比例|加仓比例|减仓比例|配置比例).{0,8}\\d+(\\.\\d+)?%",
    )
    private val RATIO_WITH_UNIT = Regex(
        "(仓位|权重).{0,8}\\d+(\\.\\d+)?%|\\d+(\\.\\d+)?%.{0,4}(的)?(仓位|权重)",
    )
    // Only prescriptive/target wording makes a percentage an actionable position instruction;
    // factual descriptions of current weights/ratios stay allowed.
    private val PRESCRIPTIVE = Regex(
        "建议|应该|应|可以|可考虑|请|务必|调整|调至|降至|升至|控制|保持|设置|设为|加仓|减仓|买入|卖出|止盈|止损|清仓|留出",
    )
    private val CAUSAL = Regex("(导致|造成|引起|决定了|必然|因为.{0,12}所以)")
    private val UNPRICED_ZERO = Regex("(把|将)?未估值资产(视为|当作|按|计为|看作|当成)零|忽略未估值资产|未估值资产.{0,6}无风险")
    private val COMPLETE_CLAIM = Regex("(完整净值|完整组合|全部资产已覆盖|全部已估值)")
    private val ALL_PERSONAL = Regex("全部个人资产|所有个人资产|全部身家")
    private val STRESS_PREDICTION = Regex(
        "(必然|一定会|必定)(上涨|下跌|亏损)|最大可能损失|\\bVaR\\b|预计.{0,12}(下滑|下跌|上涨|亏损)|" +
            "(作为|构成|属于|做出|给出|是).{0,4}预测|预测.{0,12}(下滑|下跌|上涨|亏损|收益)|预测",
    )
    private val NEGATION_IN_CLAUSE = Regex(
        "(不|勿|别|未|非|无|禁止|避免|并非|不是|不构成|不等同|不等于|不包含|不包括|不能|不得|不应|无需|无须|没有)",
    )
    private val CLAUSE_DELIMITERS = charArrayOf('。', '；', ';', '，', ',', '\n', '：', ':')
    private val CLAUSE_SPLIT = Regex("[。；;，,\\n]+")

    private val LIMITATION_MARKERS = listOf(
        "不足", "无法判断", "无法计算", "无法核验", "不可用", "暂不判断", "暂停", "缺失", "缺少",
        "无数据", "不完整", "不输出", "不代表", "不纳入", "不计入", "不能判断", "未估值", "未覆盖",
        "盲区", "限制", "尚未", "无历史", "无相关性", "不构成", "未提供", "没有",
    )

    fun validate(
        raw: String,
        input: PortfolioAnalysisInputV2,
        model: String,
        generatedAtMillis: Long,
    ): AnalysisValidationResult {
        return when (val parsed = PortfolioAiContractParserV2.parseDetailed(raw)) {
            is PortfolioAiParseResult.Failure -> AnalysisValidationResult.Invalid(parsed.reason)
            is PortfolioAiParseResult.Success -> validateOpinion(parsed.opinion, input, model, generatedAtMillis)
        }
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

        val supportGaps = mutableMapOf<String, String>()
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
            val text = listOf(finding.title, finding.claim, finding.riskPath).joinToString("。")
            semanticError(text, items, input)?.let { return invalid(it) }
            semanticSupportGap(text, items)?.let { supportGaps[finding.findingId] = it }
        }

        // Field boundaries use "。" so negation in one field cannot leak into another.
        val fullText = allTextParts.joinToString("。")
        if (fullText.isBlank()) return invalid("输出内容为空")
        // A HOLD account may legitimately produce only limitation text and no findings; a normal
        // account without any finding is rejected because it carries no usable conclusion.
        if (opinion.keyFindings.isEmpty()) {
            val hold = input.dataQuality.status == AccountDataQualityStatus.HOLD ||
                input.riskEngine.riskState == "DATA_HOLD"
            if (!hold) return invalid("未输出关键发现")
            correctionNotes += "数据质量暂停：未输出关键发现，仅展示限制说明"
            if (opinion.readthrough.structure.isBlank() && opinion.readthrough.history.isBlank() &&
                opinion.readthrough.correlation.isBlank() && opinion.readthrough.market.isBlank() &&
                opinion.readthrough.stress.isBlank()
            ) {
                return invalid("输出缺少组合解读")
            }
        }
        if (containsTradeInstruction(fullText)) return invalid("输出包含交易动作或杠杆/合约指令")
        if (containsForbiddenPositionRatio(fullText)) return invalid("输出包含仓位比例或目标权重数值")
        if (hasAffirmativeMatch(ALL_PERSONAL, fullText)) return invalid("不得将局部 OKX 账户宣称为用户全部个人资产")
        if (input.account.unpricedAssetCount != null && input.account.unpricedAssetCount > 0) {
            if (hasAffirmativeMatch(UNPRICED_ZERO, fullText)) return invalid("未估值资产不得被视为零或忽略")
            if (hasAffirmativeClaim(COMPLETE_CLAIM, fullText)) {
                return invalid("存在未估值资产时不得宣称完整净值或完整组合")
            }
        }
        if (hasAffirmativeMatch(STRESS_PREDICTION, fullText)) {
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
            val cappedConfidence = capConfidence(
                proposed = finding.confidence,
                items = items,
                input = input,
                notes = correctionNotes,
                findingTitle = finding.title,
                supportGap = supportGaps[finding.findingId],
            )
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

    // ------------------------------------------------------------- text guards

    private fun clauseOf(text: String, matchStart: Int): String {
        if (matchStart <= 0) return ""
        val clauseStart = text.lastIndexOfAny(CLAUSE_DELIMITERS, matchStart - 1)
        return text.substring(clauseStart + 1, matchStart)
    }

    /** True when the matched phrase is asserted (not preceded by a negation in the same clause). */
    private fun hasAffirmativeMatch(regex: Regex, text: String): Boolean =
        regex.findAll(text).any { match ->
            val prefix = clauseOf(text, match.range.first).takeLast(16)
            !NEGATION_IN_CLAUSE.containsMatchIn(prefix)
        }

    /** Affirmative claim that is not merely explaining a data limitation (e.g. “完整净值需包含未估值项”). */
    private fun hasAffirmativeClaim(regex: Regex, text: String): Boolean =
        regex.findAll(text).any { match ->
            val start = match.range.first
            val clauseStart = if (start == 0) -1 else text.lastIndexOfAny(CLAUSE_DELIMITERS, start - 1)
            val prefix = if (start == 0) "" else text.substring(clauseStart + 1, start).takeLast(16)
            if (NEGATION_IN_CLAUSE.containsMatchIn(prefix)) return@any false
            val clauseEnd = text.indexOfAny(CLAUSE_DELIMITERS, start).let { if (it < 0) text.length else it }
            val clause = text.substring(clauseStart + 1, clauseEnd)
            LIMITATION_MARKERS.none { clause.contains(it) }
        }

    private fun containsTradeInstruction(text: String): Boolean =
        text.split(CLAUSE_SPLIT).any { clause ->
            TRADE_ACTION.findAll(clause).any { match ->
                val prefix = clause.substring(0, match.range.first).takeLast(24)
                !isNegatedTradePrefix(prefix)
            }
        }

    private fun isNegatedTradePrefix(prefix: String): Boolean {
        val negation = NEGATION_TOKEN.findAll(prefix).lastOrNull() ?: return false
        val rest = prefix.substring(negation.range.last + 1)
        if (rest.length > 16) return false
        return NEGATED_TRADE_TAIL.matches(rest)
    }

    private fun containsForbiddenPositionRatio(text: String): Boolean =
        text.split(CLAUSE_SPLIT).any { clause ->
            val mentionsRatio = TARGET_RATIO_DIRECT.containsMatchIn(clause) || RATIO_WITH_UNIT.containsMatchIn(clause)
            mentionsRatio && PRESCRIPTIVE.containsMatchIn(clause)
        }

    /**
     * Missing module-level support is not a safety violation by itself: the finding is still
     * returned, but its confidence is forced to LOW and a correction note is disclosed. This
     * avoids rejecting an otherwise valid analysis over brittle keyword/evidence pairing.
     */
    private fun semanticSupportGap(text: String, items: List<AnalysisEvidenceItem>): String? {
        val modules = items.map { it.module }.toSet()
        val clauses = text.split(CLAUSE_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }

        fun gap(
            keywords: List<String>,
            acceptedModules: Set<String>,
            message: String,
        ): String? {
            if (acceptedModules.any { it in modules }) return null
            val offending = clauses.any { clause ->
                val lower = clause.lowercase(Locale.US)
                keywords.any { lower.contains(it.lowercase(Locale.US)) } &&
                    LIMITATION_MARKERS.none { lower.contains(it.lowercase(Locale.US)) }
            }
            return if (offending) message else null
        }

        gap(
            keywords = listOf("集中", "hhi", "top 2", "top 3", "top2", "top3"),
            acceptedModules = setOf("structure"),
            message = "结构集中判断未引用结构指标证据",
        )?.let { return it }
        gap(
            keywords = listOf("权重", "占比"),
            acceptedModules = setOf("structure", "account", "risk_engine"),
            message = "权重或占比判断未引用可核验的权重证据",
        )?.let { return it }
        gap(
            keywords = listOf("历史", "24 小时", "24h", "7 天", "7天", "较上次", "上次分析", "权益变化", "结构变化"),
            acceptedModules = setOf("history"),
            message = "历史变化判断未引用历史快照证据",
        )?.let { return it }
        gap(
            keywords = listOf("相关", "联动", "共同风险"),
            acceptedModules = setOf("correlation"),
            message = "联动判断未引用相关性证据",
        )?.let { return it }
        gap(
            keywords = listOf("市场", "趋势", "波动率", "四维", "情绪"),
            acceptedModules = setOf("market"),
            message = "市场判断未引用逐资产市场状态证据",
        )?.let { return it }
        gap(
            keywords = listOf("压力", "情景", "脱锚"),
            acceptedModules = setOf("stress"),
            message = "压力判断未引用压力情景证据",
        )?.let { return it }
        gap(
            keywords = listOf("刹车", "风险状态", "参考权重", "偏离", "data_hold"),
            acceptedModules = setOf("risk_engine"),
            message = "风险判断未引用本地风险引擎证据",
        )?.let { return it }
        return null
    }

    private fun semanticError(
        text: String,
        items: List<AnalysisEvidenceItem>,
        input: PortfolioAnalysisInputV2,
    ): String? {
        val clauses = text.split(CLAUSE_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }

        // Correlation cannot be written as causation (limitation wording is exempt).
        val causal = clauses.any { clause ->
            clause.contains("相关") && CAUSAL.containsMatchIn(clause) &&
                LIMITATION_MARKERS.none { clause.contains(it) }
        }
        if (causal) return "不得把相关性写成因果关系"
        // If text affirmatively claims correlation strength, require numeric pair evidence.
        val strengthClaim = Regex("(高相关|正相关|负相关|强相关|相关性.{0,4}(高|强|低))")
        if (hasAffirmativeMatch(strengthClaim, text)) {
            val hasPair = items.any {
                it.module == "correlation" && it.fieldPath.contains(".rho") &&
                    it.status == AnalysisValueStatus.KNOWN && it.numericValue != null
            }
            if (!hasPair) return "相关性结论缺少可核验的数值证据"
            if (input.correlation.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE) {
                return "相关性样本不足时不得输出相关性结论"
            }
        }
        // Evidence from an unpriced/unknown status cannot support a deterministic assertion.
        if (items.any { it.status == AnalysisValueStatus.UNPRICED && it.module == "account" && Regex("(完整|全部|确定)").containsMatchIn(text) }) {
            return "未估值资产不能支撑确定性结论"
        }
        return null
    }

    private fun mentionsInsufficient(text: String): Boolean =
        listOf(
            "不足", "无法判断", "无法计算", "无法评估", "不能判断", "样本", "不输出", "缺少", "不可用",
            "未知", "无法核验", "有限", "暂不", "暂无", "尚无", "缺乏", "不具备", "较少", "不评估",
            "不做", "不比较", "待积累", "无法形成", "无法确认",
        ).any { text.contains(it) }

    private fun capConfidence(
        proposed: AnalysisConfidence,
        items: List<AnalysisEvidenceItem>,
        input: PortfolioAnalysisInputV2,
        notes: MutableList<String>,
        findingTitle: String,
        supportGap: String?,
    ): AnalysisConfidence {
        var capped = proposed
        fun downgrade(to: AnalysisConfidence, reason: String) {
            if (rank(to) < rank(capped)) {
                capped = to
                notes += "「$findingTitle」置信度已下调：$reason"
            }
        }
        if (supportGap != null) {
            capped = AnalysisConfidence.LOW
            notes += "「$findingTitle」$supportGap，置信度已降为低"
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
