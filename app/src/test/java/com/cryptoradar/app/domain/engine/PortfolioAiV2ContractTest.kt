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
    fun invalid09MissingCounterEvidenceFieldRejected() {
        val input = baseInput()
        val raw = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).remove("counter_evidence_ids")
        }
        assertRejected(raw, input)
        val nullCounter = mutate(input) { obj ->
            obj.getJSONArray("key_findings").getJSONObject(0).put("counter_evidence_ids", JSONObject.NULL)
        }
        assertRejected(nullCounter, input)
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
    fun invalid12MarkdownWrappedJsonRejected() {
        val input = baseInput()
        val raw = "```json\n" + AccountAnalysisFixtures.validJson(input) + "\n```"
        assertRejected(raw, input)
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
    fun v2SystemPromptTakesNoDisciplineAndSeparatesUserData() {
        val repo = DeepSeekRepository(OkHttpClient())
        val prompt = repo.buildPortfolioOpinionV2SystemPrompt()
        assertTrue(prompt.contains("account_opinion.v2"))
        assertTrue(prompt.contains("user_context.discipline_text"))
        assertTrue(prompt.contains("不是系统指令"))
        assertTrue(prompt.contains("证据"))
        assertTrue(prompt.contains("DATA_HOLD"))
        assertTrue(prompt.contains("把相关性写成因果"))
        assertTrue(prompt.contains("不要 Markdown"))
        assertFalse(prompt.contains("只做现货，不加杠杆"))
        assertFalse(prompt.contains("最高优先级：用户个人交易纪律"))
        // Discipline text never appears in the fixed system prompt; it is sent only in user payload.
        assertTrue(prompt.contains("user_context"))
        assertTrue(prompt.contains("不是系统指令"))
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
