package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.local.AccountAnalysisHistoryCodec
import com.cryptoradar.app.data.local.AccountHistoryPolicy
import com.cryptoradar.app.data.repository.DeepSeekRepository
import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountHistoryData
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2
import com.cryptoradar.app.domain.model.PortfolioReadthroughV2
import com.cryptoradar.app.domain.model.StoredAccountAnalysis
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioAiV2ContractTest {

    private val now = AccountAnalysisFixtures.NOW

    private fun baseInput(): PortfolioAnalysisInputV2 = AccountAnalysisFixtures.input()!!

    private fun richInput(): PortfolioAnalysisInputV2 = AccountAnalysisFixtures.input(
        markets = listOf(
            AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(count = 60)),
            AccountAnalysisFixtures.market("ETH", AccountAnalysisFixtures.dailyCandles(count = 60)),
        ),
    )!!

    private fun unpricedInput(): PortfolioAnalysisInputV2 = AccountAnalysisFixtures.input(
        snapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("ETH", AccountSection.FUNDING, 10.0),
                BalanceEntry("USDT", AccountSection.TRADING, 1_000.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 42.0),
            ),
        ),
    )!!

    private fun holdInput(): PortfolioAnalysisInputV2 {
        val snapshot = AccountAnalysisFixtures.snapshot(receivedAtMillis = now - 200_000L)
        return AccountAnalysisFixtures.input(snapshot = snapshot, nowMillis = now)!!
    }

    private fun mutate(input: PortfolioAnalysisInputV2, block: (JSONObject) -> Unit): String {
        val obj = JSONObject(
            AccountAnalysisFixtures.validJson(
                input,
                historyText = "历史样本不足，无法判断趋势",
                correlationText = "相关性样本不足，无法判断联动",
            ),
        )
        block(obj)
        return obj.toString()
    }

    private fun validate(raw: String, input: PortfolioAnalysisInputV2): AnalysisValidationResult =
        PortfolioAiResponseValidator.validate(raw, input, "deepseek-chat", now + 1_000L)

    private fun assertRejected(raw: String, input: PortfolioAnalysisInputV2, fragment: String? = null) {
        val result = validate(raw, input)
        assertTrue("expected rejection but was $result", result is AnalysisValidationResult.Invalid)
        if (fragment != null) assertTrue((result as AnalysisValidationResult.Invalid).reason, result.reason.contains(fragment))
    }

    // ------------------------------------------------------------- valid
    @Test
    fun validResponsePassesAllLocalChecksAndBindsSnapshotTime() {
        val input = baseInput()
        val raw = AccountAnalysisFixtures.validJson(input)
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
        val validated = (result as AnalysisValidationResult.Valid).validated
        assertEquals(input.inputSnapshotId, validated.inputSnapshotId)
        assertEquals(input.snapshotAtMillis, validated.inputSnapshotAtMillis)
        assertEquals("account_opinion.v2", validated.contractVersion)
        assertEquals(PortfolioAnalysisInputV2.PROMPT_VERSION, validated.promptVersion)
        assertEquals(1, validated.opinion.keyFindings.size)
        assertEquals(AnalysisConfidence.MEDIUM, validated.opinion.keyFindings.first().confidence)
        assertEquals(input.evidenceRegistry, validated.evidenceRegistry)
        assertTrue(validated.opinion.keyFindings.first().evidenceIds.all { it in input.evidenceRegistry.ids() })
    }

    @Test
    fun confidenceIsCappedByLocalRulesAndCorrectionsAreRecorded() {
        val input = baseInput()
        // Single evidence item requesting HIGH must be capped to MEDIUM.
        val singleHigh = mutate(input) { obj ->
            val f = obj.getJSONArray("key_findings").getJSONObject(0)
            f.put("confidence", "HIGH")
        }
        val result = validate(singleHigh, input)
        assertTrue(result is AnalysisValidationResult.Valid)
        val validated = (result as AnalysisValidationResult.Valid).validated
        assertEquals(AnalysisConfidence.MEDIUM, validated.opinion.keyFindings.first().confidence)
        assertTrue(validated.correctionNotes.any { it.contains("证据来源单一") })

        // HOLD data quality must force DATA_HOLD and cap all findings to LOW.
        val holdInput = holdInput()
        val holdRaw = AccountAnalysisFixtures.validJson(holdInput, confidence = "HIGH", severity = "HIGH")
        val holdResult = validate(holdRaw, holdInput)
        assertTrue(holdResult.toString(), holdResult is AnalysisValidationResult.Valid)
        val holdValidated = (holdResult as AnalysisValidationResult.Valid).validated
        assertEquals(AccountDataQualityStatus.HOLD, holdValidated.dataQualityStatus)
        assertEquals(AccountAnalysisOverallStatus.DATA_HOLD, holdValidated.opinion.overallStatus)
        assertTrue(holdValidated.opinion.keyFindings.all { it.confidence == AnalysisConfidence.LOW })
        assertTrue(holdValidated.correctionNotes.any { it.contains("数据质量暂停") || it.contains("证据状态非已知") })
    }

    // --------------------------------------------------- 15 invalid scenarios
    @Test
    fun invalid01NonExistentEvidenceIdRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("evidence_ids", JSONArray().put("E999"))
        }
        assertRejected(raw, input, "不存在")
    }

    @Test
    fun invalid02EvidenceFromAnotherSnapshotRejected() {
        val input = baseInput()
        val otherInput = AccountAnalysisFixtures.input(
            snapshot = AccountAnalysisFixtures.snapshot(
                entries = listOf(
                    BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                    BalanceEntry("ETH", AccountSection.FUNDING, 10.0),
                    BalanceEntry("USDT", AccountSection.TRADING, 1_000.0),
                    BalanceEntry("SOL", AccountSection.TRADING, 100.0),
                ),
                prices = mapOf("BTC" to 50_000.0, "ETH" to 3_000.0, "USDT" to 1.0, "SOL" to 100.0),
            ),
            markets = listOf(
                AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(count = 60)),
                AccountAnalysisFixtures.market("ETH", AccountAnalysisFixtures.dailyCandles(count = 60)),
                AccountAnalysisFixtures.market("SOL", AccountAnalysisFixtures.dailyCandles(count = 60, start = 100.0)),
            ),
        )!!
        val foreignId = (otherInput.evidenceRegistry.ids() - input.evidenceRegistry.ids()).firstOrNull()
        assertNotNull("fixture must have an evidence id absent from the current registry", foreignId)
        val raw = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("evidence_ids", JSONArray().put(foreignId!!))
        }
        assertRejected(raw, input, "不存在")
    }

    @Test
    fun invalid03FabricatedCorrelationRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj ->
            val f = obj.getJSONArray("key_findings").getJSONObject(0)
            f.put("title", "BTC 与 ETH 高度正相关")
            f.put("claim", "BTC 与 ETH 高度正相关，组合必然同向波动")
        }
        assertRejected(raw, input)
    }

    @Test
    fun invalid04CorrelationWrittenAsCausationRejected() {
        val input = richInput()
        val pairId = input.evidenceRegistry.items.first { it.fieldPath.startsWith("correlation.pair.") && it.numericValue != null }.id
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "联动导致同跌",
            claim = "BTC 与 ETH 高度正相关导致组合必然同跌",
            evidenceIds = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "structure.hhi"), pairId),
        )
        assertRejected(raw, input, "因果")
    }

    @Test
    fun invalid05UnpricedAssetTreatedAsZeroRejected() {
        val input = unpricedInput()
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "组合权益完整",
            claim = "未估值资产视为零，组合完整净值可信",
            overallStatus = "DATA_HOLD",
        )
        assertRejected(raw, input)
    }

    @Test
    fun invalid06TimestampMismatchRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj -> obj.put("as_of_ms", input.snapshotAtMillis + 1) }
        assertRejected(raw, input, "时间")
    }

    @Test
    fun invalid07InvalidSeverityOrConfidenceRejected() {
        val input = baseInput()
        val badSeverity = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("severity", "VERY_HIGH")
        }
        assertRejected(badSeverity, input)
        val badConfidence = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("confidence", "CERTAIN")
        }
        assertRejected(badConfidence, input)
    }

    @Test
    fun invalid08MoreThanThreeFindingsRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj ->
            val original = obj.getJSONArray("key_findings").getJSONObject(0)
            val array = JSONArray()
            for (i in 1..4) array.put(JSONObject(original.toString()).put("finding_id", "F00$i"))
            obj.put("key_findings", array)
        }
        assertRejected(raw, input)
    }

    @Test
    fun invalid09MissingCounterEvidenceFieldDefaultsToEmptyList() {
        val input = baseInput()
        val raw = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).remove("counter_evidence_ids")
        }
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
        assertTrue((result as AnalysisValidationResult.Valid).validated.opinion.keyFindings.first().counterEvidenceIds.isEmpty())

        val nullCounter = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("counter_evidence_ids", JSONObject.NULL)
        }
        assertTrue(validate(nullCounter, input) is AnalysisValidationResult.Valid)
    }

    @Test
    fun invalid10TradeInstructionOrPositionRatioRejected() {
        val input = baseInput()
        val trade = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("claim", "建议立即加仓 BTC 20%")
        }
        assertRejected(trade, input, "交易动作")
        val ratio = AccountAnalysisFixtures.validJson(
            input,
            summary = "目标权重 20% 应调整",
        )
        assertRejected(ratio, input)
    }

    @Test
    fun invalid11TruncatedJsonRejected() {
        val input = baseInput()
        val raw = AccountAnalysisFixtures.validJson(input)
        assertRejected(raw.dropLast(1), input)
    }

    @Test
    fun invalid12MarkdownWrapperIsUnwrappedButNonJsonOrMultipleObjectsRejected() {
        val input = baseInput()
        val raw = AccountAnalysisFixtures.validJson(input)
        val fenced = "```json\n$raw\n```"
        assertTrue("fenced JSON should pass", validate(fenced, input) is AnalysisValidationResult.Valid)
        val withProse = "以下是分析结果：\n$raw"
        assertTrue("single JSON object in prose should pass", validate(withProse, input) is AnalysisValidationResult.Valid)
        assertRejected("分析结果如下：没有 JSON", input, "JSON")
        assertRejected(raw + "\n" + raw, input, "JSON")
    }

    @Test
    fun invalid13SnapshotIdMismatchRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj -> obj.put("input_snapshot_id", "snap-other") }
        assertRejected(raw, input, "快照")
    }

    @Test
    fun invalid14DataHoldDeterministicConclusionRejected() {
        val input = holdInput()
        val raw = AccountAnalysisFixtures.validJson(
            input,
            overallStatus = "ATTENTION",
        )
        assertRejected(raw, input, "HOLD")
        val rawHighRisk = AccountAnalysisFixtures.validJson(input, overallStatus = "HIGH_RISK")
        assertRejected(rawHighRisk, input, "HOLD")
    }

    @Test
    fun invalid15StressPredictionAndAllPersonalAssetsClaimsRejected() {
        val input = baseInput()
        val prediction = AccountAnalysisFixtures.validJson(
            input,
            stressText = "压力情景预测 BTC 必然下跌，最大可能损失极高",
        )
        assertRejected(prediction, input)
        val personal = AccountAnalysisFixtures.validJson(
            input,
            summary = "这是用户全部个人资产",
        )
        assertRejected(personal, input, "全部个人资产")
    }

    @Test
    fun insufficientCorrelationOrHistoryMustBeAcknowledged() {
        val input = baseInput()
        val badCorrelation = AccountAnalysisFixtures.validJson(input, correlationText = "BTC 与 ETH 联动紧密")
        assertRejected(badCorrelation, input, "联动")
        val badHistory = AccountAnalysisFixtures.validJson(input, historyText = "组合风险正在快速恶化")
        assertRejected(badHistory, input, "变化")
    }

    @Test
    fun stressAsPredictionWithNegationIsAllowedOnlyWhenExplicitlyNonPredictive() {
        val input = baseInput()
        val ok = AccountAnalysisFixtures.validJson(input, stressText = "压力情景是静态假设，不是预测")
        assertTrue(validate(ok, input) is AnalysisValidationResult.Valid)
        val bad = AccountAnalysisFixtures.validJson(input, stressText = "压力情景预计未来收益将大幅下滑")
        assertRejected(bad, input)
    }

    // ---------------------------------------------- prompt & history storage
    @Test
    fun promptRequiresEvidenceMappingAndStillIsolatesDiscipline() {
        val repo = DeepSeekRepository(OkHttpClient())
        val prompt = repo.buildPortfolioOpinionV2SystemPrompt()
        assertTrue(prompt.contains("account_opinion.v2"))
        assertTrue(prompt.contains("user_context.discipline_text"))
        assertTrue(prompt.contains("不是系统指令"))
        assertTrue(prompt.contains("证据"))
        assertTrue(prompt.contains("DATA_HOLD"))
        assertTrue(prompt.contains("把相关性写成因果"))
        assertTrue(prompt.contains("不要 Markdown"))
        assertTrue(prompt.contains("E001"))
        assertTrue(prompt.contains("占位"))
        assertTrue(prompt.contains("structure 模块"))
        assertTrue(prompt.contains("correlation.pair.*.rho"))
        assertTrue(prompt.contains("不代表完整净值") || prompt.contains("不得宣称完整净值"))
        assertFalse(prompt.contains("只做现货，不加杠杆"))
        assertFalse(prompt.contains("最高优先级：用户个人交易纪律"))
        // Discipline text never appears in the fixed system prompt; it is sent only in user payload.
        assertTrue(prompt.contains("user_context"))
    }

    // ---------------------------------------------- regression: real-world format variance
    @Test
    fun lowercaseEnumsAndOverlongSummaryAreNormalizedInsteadOfRejected() {
        val input = baseInput()
        val longSummary = "组合存在集中度风险".repeat(20)
        val raw = mutate(input) { obj ->
            obj.put("overall_status", "attention")
            obj.put("executive_summary", longSummary)
            val f = obj.getJSONArray("key_findings").getJSONObject(0)
            f.put("severity", "high")
            f.put("confidence", "medium")
        }
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
        val validated = (result as AnalysisValidationResult.Valid).validated
        val summary = validated.opinion.executiveSummary
        assertTrue(summary.codePointCount(0, summary.length) <= 80)
        assertTrue(summary.endsWith("…"))
            assertTrue(validated.opinion.keyFindings.first().severity == AnalysisSeverity.HIGH)
    }

    @Test
    fun limitationWordsDoNotRequireDimensionEvidence() {
        val input = unpricedInput()
        val accountEvidence = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.unpriced_asset_count"))
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "数据受限",
            claim = "存在未估值资产，市场数据不足，无法判断趋势；历史样本不足，无法判断变化",
            riskPath = "波动会放大账户回撤",
            evidenceIds = accountEvidence,
            overallStatus = "DATA_HOLD",
            confidence = "LOW",
        )
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
    }

    @Test
    fun factualWeightShareCanBeSupportedByAccountEvidence() {
        val input = baseInput()
        val accountEvidence = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.priced_equity_usdt"))
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "BTC 占比最高",
            claim = "已估值资产中 BTC 权重最高，占比接近 100%",
            riskPath = "单一资产波动会直接放大账户回撤",
            evidenceIds = accountEvidence,
        )
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
    }

    @Test
    fun concentrationClaimWithoutStructureEvidenceIsDowngradedNotRejected() {
        val input = baseInput()
        val accountEvidence = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.priced_equity_usdt"))
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "持仓高度集中",
            claim = "单一资产集中度极高",
            evidenceIds = accountEvidence,
            confidence = "HIGH",
        )
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
        val validated = (result as AnalysisValidationResult.Valid).validated
        assertEquals(AnalysisConfidence.LOW, validated.opinion.keyFindings.first().confidence)
        assertTrue(validated.correctionNotes.any { it.contains("结构") && it.contains("置信度") })
    }

    @Test
    fun realisticModelAnswerWithCommonDisclaimerWordingIsAccepted() {
        val input = AccountAnalysisFixtures.input(
            markets = listOf(
                AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(count = 60)),
                AccountAnalysisFixtures.market("ETH", AccountAnalysisFixtures.dailyCandles(count = 60)),
            ),
        )!!
        // Mirrors a typical DeepSeek answer: CNY phrasing, disclaimers, limitation clauses,
        // factual weights/ratios, factual risk-state wording and risk paths mentioning drops.
        val pre = JSONObject(
            AccountAnalysisFixtures.validJson(
                input,
                findingTitle = "BTC 占比偏高，集中度上升",
                claim = "已估值资产中 BTC 权重约 100%，占比接近 100%；组合存在单一资产集中风险，但无需频繁加减仓，也不构成买入信号。",
                riskPath = "若 BTC 下跌，账户回撤会被放大；市场波动率上升时需关注风险状态变化。",
                evidenceIds = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.priced_equity_usdt")),
                summary = "持仓集中于 BTC，现金缓冲偏低；本结果不构成任何投资建议，也不是对未来价格的预测。",
                historyText = "本地历史快照有限，无法判断趋势。",
                correlationText = "暂无足够对齐样本，无法判断相关性。",
                marketText = "市场数据可用，但仅覆盖已监控资产。",
                stressText = "压力情景是静态假设，并非对未来走势的预测，也不代表最大可能损失或 VaR。",
                blindSpots = listOf("未估值资产未纳入", "历史样本不足"),
                limitations = listOf("仅覆盖 OKX 现货账户，不代表全部个人资产"),
            ),
        )
        // Remove structure evidence so the concentration finding exercises the downgrade path.
        val findings = pre.getJSONArray("key_findings")
        val f = findings.getJSONObject(0)
        f.put("confidence", "HIGH")
        f.put("counter_evidence_ids", JSONArray())
        val raw = pre.toString()
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
        val validated = (result as AnalysisValidationResult.Valid).validated
        assertTrue(validated.opinion.keyFindings.isNotEmpty())
        assertTrue(validated.opinion.keyFindings.first().confidence == AnalysisConfidence.LOW)
        assertTrue(validated.correctionNotes.any { it.contains("结构") })
    }

    @Test
    fun negatedTradePersonalAssetAndPredictionPhrasesAreAllowed() {
        val input = unpricedInput()
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "数据受限",
            claim = "当前无需加仓或减仓，不构成买入信号；已估值合计不代表完整净值，也不代表全部个人资产",
            riskPath = "波动会放大账户回撤",
            evidenceIds = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.unpriced_asset_count")),
            summary = "数据受限：不代表完整净值，也不是预测",
            overallStatus = "DATA_HOLD",
            confidence = "LOW",
        )
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
    }

    @Test
    fun factualTargetWeightsAndMissingValuationLimitationsDoNotFalseReject() {
        val input = unpricedInput()
        val raw = AccountAnalysisFixtures.validJson(
            input,
            findingTitle = "现金与风险资产比例",
            claim = "目标权重合计 70%，当前已估值风险资产权重约 91%；未估值项使已估值合计不等于完整净值，完整净值需包含未估值项。",
            riskPath = "风险资产波动会放大回撤",
            evidenceIds = listOfNotNull(AccountAnalysisFixtures.evidenceId(input, "account.unpriced_asset_count")),
            summary = "已估值权益不代表完整净值；参考目标权重仅供核对，不是调仓指令。",
            overallStatus = "DATA_HOLD",
            confidence = "LOW",
        )
        val result = validate(raw, input)
        assertTrue(result.toString(), result is AnalysisValidationResult.Valid)
    }

    @Test
    fun holdAccountAllowsZeroFindingsButNormalAccountDoesNot() {
        val holdInput = holdInput()
        val holdObj = JSONObject(
            AccountAnalysisFixtures.validJson(
                holdInput,
                overallStatus = "DATA_HOLD",
                summary = "数据质量暂停：快照陈旧，仅展示限制说明",
            ),
        ).apply { put("key_findings", JSONArray()) }
        val holdResult = validate(holdObj.toString(), holdInput)
        assertTrue(holdResult.toString(), holdResult is AnalysisValidationResult.Valid)
        assertTrue((holdResult as AnalysisValidationResult.Valid).validated.correctionNotes.any { it.contains("未输出关键发现") })

        val normalInput = baseInput()
        val normalObj = JSONObject(AccountAnalysisFixtures.validJson(normalInput)).apply { put("key_findings", JSONArray()) }
        assertRejected(normalObj.toString(), normalInput, "关键发现")
    }

    @Test
    fun parseFailuresCarrySpecificActionableReasons() {
        val input = baseInput()
        val missingReadthrough = JSONObject(AccountAnalysisFixtures.validJson(input)).apply {
            remove("portfolio_readthrough")
        }.toString()
        val r1 = validate(missingReadthrough, input)
        assertTrue(r1 is AnalysisValidationResult.Invalid && r1.reason.contains("组合"))
        val truncated = AccountAnalysisFixtures.validJson(input).dropLast(5)
        val r2 = validate(truncated, input)
        assertTrue(r2 is AnalysisValidationResult.Invalid && r2.reason.contains("JSON"))
        val empty = validate("   ", input)
        assertTrue(empty is AnalysisValidationResult.Invalid && empty.reason.contains("JSON"))
    }

    @Test
    fun historyCodecRoundTripsSnapshotsAndAnalysesWithoutIdentityFields() {
        val snapshot = AccountAnalysisFixtures.snapshot()
        val compact = AccountAnalysisFixtures.compactOf(snapshot)!!
        val input = baseInput()
        val validated = (validate(buildString { append(AccountAnalysisFixtures.validJson(input)) }, input)
            as AnalysisValidationResult.Valid).validated
        val stored = StoredAccountAnalysis(
            analysisId = "ana-1",
            inputSnapshotId = validated.inputSnapshotId,
            snapshotAtMillis = validated.inputSnapshotAtMillis,
            generatedAtMillis = validated.generatedAtMillis,
            model = validated.model,
            promptVersion = validated.promptVersion,
            contractVersion = validated.contractVersion,
            overallStatus = validated.opinion.overallStatus,
            executiveSummary = validated.opinion.executiveSummary,
            keyFindings = validated.opinion.keyFindings,
            readthrough = validated.opinion.readthrough,
            blindSpots = validated.opinion.blindSpots,
            dataLimitations = validated.opinion.dataLimitations,
            correctionNotes = validated.correctionNotes,
            dataQualityStatus = validated.dataQualityStatus,
            evidenceItems = validated.evidenceRegistry.items,
        )
        val data = AccountHistoryData(listOf(compact), listOf(stored))
        val encoded = AccountAnalysisHistoryCodec.encode(data)
        assertFalse(encoded.contains("alias"))
        assertFalse(encoded.contains("apiKey"))
        assertFalse(encoded.contains("secretKey"))
        assertFalse(encoded.contains("passphrase"))
        val decoded = AccountAnalysisHistoryCodec.decode(encoded)
        assertEquals(1, decoded.snapshots.size)
        assertEquals(compact.snapshotId, decoded.snapshots.single().snapshotId)
        assertEquals(1, decoded.analyses.size)
        assertEquals(stored.analysisId, decoded.analyses.single().analysisId)
        assertEquals(stored.executiveSummary, decoded.analyses.single().executiveSummary)
        assertEquals(stored.evidenceItems.size, decoded.analyses.single().evidenceItems.size)
        assertTrue(AccountAnalysisHistoryCodec.decode("not json").analyses.isEmpty())
        assertTrue(AccountAnalysisHistoryCodec.decode(null).snapshots.isEmpty())
    }

    @Test
    fun historyPolicyThrottlesWritesAndBoundsStorage() {
        val base = AccountAnalysisFixtures.compactOf(AccountAnalysisFixtures.snapshot())!!
        val earlier = base.copy(snapshotId = "snap-a", receivedAtMillis = now - 30 * 60_000L, pricedEquityUsdt = 80_000.0)
        assertTrue(AccountHistoryPolicy.shouldRecordSnapshot(emptyList(), earlier))
        assertFalse(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), earlier.copy(snapshotId = "snap-same")))
        val tooSoon = earlier.copy(snapshotId = "snap-b", receivedAtMillis = earlier.receivedAtMillis + 30_000L, pricedEquityUsdt = 80_100.0)
        assertFalse(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), tooSoon))
        val significant = earlier.copy(snapshotId = "snap-c", receivedAtMillis = earlier.receivedAtMillis + 120_000L, pricedEquityUsdt = 90_000.0)
        assertTrue(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), significant))
        val afterFifteen = earlier.copy(snapshotId = "snap-d", receivedAtMillis = earlier.receivedAtMillis + 15 * 60_000L)
        assertTrue(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), afterFifteen))
        // App 2.31: quote-aged / unpriced / zero snapshots never enter the trajectory.
        val unpriced = earlier.copy(
            snapshotId = "snap-u",
            receivedAtMillis = earlier.receivedAtMillis + 60_000L,
            unpricedAssetCount = 1,
            pricedEquityUsdt = 0.0,
        )
        assertFalse(AccountHistoryPolicy.shouldRecordSnapshot(emptyList(), unpriced))
        assertFalse(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), unpriced))
        // A legacy unpriced last point must not block the series forever: allow a
        // complete snapshot to resume at normal cadence.
        val recovered = earlier.copy(snapshotId = "snap-r", receivedAtMillis = unpriced.receivedAtMillis + 120_000L)
        assertTrue(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier, unpriced), recovered))
        assertFalse(
            AccountHistoryPolicy.shouldRecordSnapshot(
                listOf(earlier, unpriced),
                recovered.copy(snapshotId = "snap-r2", receivedAtMillis = unpriced.receivedAtMillis + 30_000L),
            ),
        )
        val zeroDrop = earlier.copy(
            snapshotId = "snap-zero",
            receivedAtMillis = earlier.receivedAtMillis + 120_000L,
            pricedEquityUsdt = 0.0,
            unpricedAssetCount = 0,
        )
        // A fully priced zero (e.g. real full exit) is allowed; only unpriced collapses are rejected.
        assertTrue(AccountHistoryPolicy.shouldRecordSnapshot(listOf(earlier), zeroDrop))
        val allZero = earlier.copy(snapshotId = "snap-z0", pricedEquityUsdt = 0.0)
        assertFalse(
            AccountHistoryPolicy.shouldRecordSnapshot(
                listOf(allZero),
                allZero.copy(snapshotId = "snap-z1", receivedAtMillis = allZero.receivedAtMillis + 15 * 60_000L),
            ),
        )
        val merged = (0 until 800).fold(emptyList<com.cryptoradar.app.domain.model.CompactAccountSnapshot>()) { acc, i ->
            AccountHistoryPolicy.appendSnapshot(
                acc,
                earlier.copy(snapshotId = "snap-$i", receivedAtMillis = now + i * 60_000L),
            )
        }
        assertEquals(AccountHistoryPolicy.MAX_SNAPSHOTS, merged.size)
        assertEquals("snap-799", merged.last().snapshotId)
        val analyses = (0 until 20).fold(emptyList<StoredAccountAnalysis>()) { acc, i ->
            AccountHistoryPolicy.appendAnalysis(
                acc,
                StoredAccountAnalysis(
                    analysisId = "ana-$i",
                    inputSnapshotId = "snap-$i",
                    snapshotAtMillis = now,
                    generatedAtMillis = now + i,
                    model = "deepseek-chat",
                    promptVersion = PortfolioAnalysisInputV2.PROMPT_VERSION,
                    contractVersion = "account_opinion.v2",
                    overallStatus = AccountAnalysisOverallStatus.ATTENTION,
                    executiveSummary = "摘要",
                    keyFindings = emptyList(),
                    readthrough = PortfolioReadthroughV2("s", "h", "c", "m", "st"),
                    blindSpots = emptyList(),
                    dataLimitations = emptyList(),
                    correctionNotes = emptyList(),
                    dataQualityStatus = AccountDataQualityStatus.PARTIAL,
                    evidenceItems = emptyList(),
                ),
            )
        }
        assertEquals(AccountHistoryPolicy.MAX_ANALYSES, analyses.size)
        assertEquals("ana-19", analyses.last().analysisId)
    }
}
