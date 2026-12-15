package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchConditionalCell
import com.cryptoradar.app.data.local.ResearchConfidence
import com.cryptoradar.app.data.local.ResearchSymbolEntry
import com.cryptoradar.app.data.local.ResearchTask
import com.cryptoradar.app.data.remote.NetworkModule
import com.cryptoradar.app.data.remote.RetryInterceptor
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.DriftExpectation
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.domain.model.HoldRiskContext
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Read-only AI audit upgrade (A-12 / A-13):
 *  - the prompt must differ between the bottom and the top direction;
 *  - the bottom direction may never receive tier suggestions;
 *  - the research prompt must carry the real admission facts;
 *  - the reasoner must get a larger token budget and no json_object response format;
 *  - the research / hold-risk context must be assembled read-only.
 */
class DeepSeekAuditContextTest {

    private val repository = DeepSeekRepository(OkHttpClient())

    // ---------------------------------------------------------------- phase 1
    @Test
    fun bottomPromptStatesThatNoBottomModelIsAdmitted() {
        val prompt = repository.buildSystemPrompt("纪律", AiScoreMode.BOTTOM)
        assertTrue(prompt.contains("0 个模型通过研究准入"))
        assertTrue(prompt.contains("禁止输出任何主动买入建议"))
        assertTrue(prompt.contains("suggested_tiers 必须为空数组"))
        assertFalse(prompt.contains("评估 1x 纯现货的左侧分批计划"))
    }

    @Test
    fun topPromptCoversDistributionAndHoldingRisk() {
        val prompt = repository.buildSystemPrompt("纪律", AiScoreMode.TOP)
        assertTrue(prompt.contains("右侧分批止盈"))
        assertTrue(prompt.contains("持有带来的风险暴露"))
        assertTrue(prompt.contains("允许在 suggested_tiers 中给出保守的减仓档位参考"))
        assertFalse(prompt.contains("suggested_tiers 必须为空数组"))
    }

    @Test
    fun bottomModeDropsSuggestedTiersEvenWhenTheModelReturnsThem() {
        val json = """{"discipline_check":"通过","counter_evidence":"盲区",
            "suggested_tiers":[{"discount":0.0,"weight":15.0},{"discount":5.0,"weight":35.0}]}"""
        val bottom = repository.parseStructuredAudit(json, allowSuggestedTiers = false)
        assertEquals(0, bottom?.suggestedTiers?.size)
        val sellLadder = """{"discipline_check":"通过","counter_evidence":"盲区",
            "suggested_tiers":[{"discount":0.0,"weight":30.0},{"discount":-8.0,"weight":40.0}]}"""
        val top = repository.parseStructuredAudit(sellLadder, allowSuggestedTiers = true)
        assertEquals(2, top?.suggestedTiers?.size)
    }

    @Test
    fun topSuggestionsRejectBelowBaseAndOutOfOrderTargets() {
        val belowP0 = """{"discipline_check":"通过","counter_evidence":"盲区",
            "suggested_tiers":[{"discount":0.0,"weight":30.0},{"discount":5.0,"weight":40.0}]}"""
        val reversed = """{"discipline_check":"通过","counter_evidence":"盲区",
            "suggested_tiers":[{"discount":-8.0,"weight":30.0},{"discount":0.0,"weight":40.0}]}"""

        assertTrue(repository.parseStructuredAudit(belowP0, allowSuggestedTiers = true)?.suggestedTiers.isNullOrEmpty())
        assertTrue(repository.parseStructuredAudit(reversed, allowSuggestedTiers = true)?.suggestedTiers.isNullOrEmpty())
    }

    @Test
    fun researchPromptCarriesTheRealAdmissionFacts() {
        val facts = "研究状态：RESEARCH_OBSERVATION\n已准入任务：ETH_7_top_risk\n其中底部机会方向准入数：0"
        val prompt = repository.buildResearchSystemPrompt("纪律", facts)
        assertTrue(prompt.contains("ETH_7_top_risk"))
        assertTrue(prompt.contains("其中底部机会方向准入数：0"))
        assertFalse(prompt.contains("快照中的模型全部未通过准入"))
        assertTrue(prompt.contains("regime 条件概率与漂移状态"))
        assertTrue(prompt.contains("上涨 regime"))
    }

    @Test
    fun promptsDemandAnActionableConclusionInsteadOfDisclaimers() {
        val bottom = repository.buildSystemPrompt("纪律", AiScoreMode.BOTTOM)
        assertTrue(bottom.contains("给结论，不要免责套话"))
        assertTrue(bottom.contains("第几档现在不该执行"))
        assertFalse(
            bottom.contains("如需压力测试说明，只能写在 counter_evidence 内，并明确标注为『非买入推荐』"),
        )
        val research = repository.buildResearchSystemPrompt("纪律", "研究状态：RESEARCH_OBSERVATION")
        assertTrue(research.contains("给结论，不要免责套话"))
        assertTrue(research.contains("当前没有发现反证"))
        assertFalse(research.contains("按保守原则解释"))
        val drift = repository.buildDriftReviewSystemPrompt("纪律")
        assertTrue(drift.contains("先给结论，再给要盯的动作"))
    }

    @Test
    fun researchPromptCarriesTheAuditTarget() {
        val target = "BTC · 熊市高波动 · 30 天 · 命中「底部评分 < 50 分」"
        val prompt = repository.buildResearchSystemPrompt(
            "纪律",
            "研究状态：RESEARCH_OBSERVATION",
            target,
        )
        assertTrue(prompt.contains("【本次审计对象】"))
        assertTrue(prompt.contains(target))
        assertTrue(prompt.contains("只审计上面这个币种"))
    }

    @Test
    fun driftReviewPromptCarriesTheReviewTarget() {
        val prompt = repository.buildDriftReviewSystemPrompt("纪律", "SOL")
        assertTrue(prompt.contains("【本次复盘对象】"))
        assertTrue(prompt.contains("SOL"))
    }

    @Test
    fun reasonerGetsALargerTokenBudget() {
        assertTrue(DeepSeekRepository.isReasonerModel("deepseek-reasoner"))
        assertFalse(DeepSeekRepository.isReasonerModel("deepseek-chat"))
        assertTrue(DeepSeekRepository.REASONER_MAX_TOKENS > DeepSeekRepository.CHAT_MAX_TOKENS)
    }

    @Test
    fun deepSeekClientSharesPoolButNeverInheritsLoggingOrRetry() {
        val base = NetworkModule.createBaseOkHttpClient()
        val sensitive = NetworkModule.createDeepSeekOkHttpClient(base)
        val publicOkx = NetworkModule.createOkHttpClient(isDebug = true, base = base)

        // The public client is intentionally noisy/retried; the sensitive one is not.
        assertTrue(publicOkx.interceptors.any { it is HttpLoggingInterceptor })
        assertTrue(publicOkx.interceptors.any { it is RetryInterceptor })
        assertTrue(sensitive.interceptors.none { it is HttpLoggingInterceptor })
        assertTrue(sensitive.interceptors.none { it is RetryInterceptor })

        assertSame(base.connectionPool, sensitive.connectionPool)
        assertEquals(45_000, sensitive.readTimeoutMillis)
    }

    @Test
    fun structuredJsonIsExtractedFromWrappedText() {
        val raw = "思考过程...\n```json\n{\"discipline_check\":\"通过\",\"counter_evidence\":\"样本不足\"}\n```"
        val audit = repository.parseStructuredAudit(raw, allowSuggestedTiers = false)
        assertEquals("通过", audit?.disciplineCheck)
        assertEquals("样本不足", audit?.counterEvidence)
    }

    @Test
    fun reasonerRequestUsesLargeBudgetAndOmitsResponseFormat() {
        val repository = DeepSeekRepository(OkHttpClient())
        val body = repository.buildRequestBody(
            model = "deepseek-reasoner",
            systemPrompt = "系统提示",
            userPrompt = "用户提示",
            maxTokens = DeepSeekRepository.REASONER_MAX_TOKENS,
            structuredAudit = true,
        )
        assertEquals(DeepSeekRepository.REASONER_MAX_TOKENS, body.getInt("max_tokens"))
        assertTrue("the R1 budget must stay above the 3072 floor", body.getInt("max_tokens") >= 3072)
        assertFalse("the R1 route must not force response_format", body.has("response_format"))
        assertEquals("deepseek-reasoner", body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("用户提示", messages.getJSONObject(1).getString("content"))
    }

    @Test
    fun chatRouteKeepsJsonObjectResponseFormat() {
        val repository = DeepSeekRepository(OkHttpClient())
        val body = repository.buildRequestBody(
            model = "deepseek-chat",
            systemPrompt = null,
            userPrompt = "用户提示",
            maxTokens = DeepSeekRepository.CHAT_MAX_TOKENS,
            structuredAudit = true,
        )
        assertEquals(DeepSeekRepository.CHAT_MAX_TOKENS, body.getInt("max_tokens"))
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))
        assertEquals(1, body.getJSONArray("messages").length())
    }

    @Test
    fun reasoningSummaryIsOnlyForTheReasonerAndIsScrubbed() {
        val repository = DeepSeekRepository(OkHttpClient())
        val long = "思考\n第二行 " + "x".repeat(900)
        val summary = repository.extractReasoningSummary("deepseek-reasoner", long, "secret-key")
        assertNotNull(summary)
        assertTrue(summary!!.length <= 600)
        assertNull(repository.extractReasoningSummary("deepseek-chat", long, "secret-key"))
        assertNull(repository.extractReasoningSummary("deepseek-reasoner", "   ", "secret-key"))
        assertEquals(
            "key is [已隐藏]",
            repository.extractReasoningSummary("deepseek-reasoner", "key is secret-key", "secret-key"),
        )
    }

    @Test
    fun reasoningSummaryKeepsNaturalParagraphBreaks() {
        val repository = DeepSeekRepository(OkHttpClient())
        val raw = "第一步：核对纪律\n\n第二步：比对参考上限\n第三步：给结论"
        val summary = repository.extractReasoningSummary("deepseek-reasoner", raw, "secret-key")
        assertNotNull(summary)
        assertTrue("the paragraph break must survive", summary!!.contains("\n\n"))
        assertTrue(summary.contains("第二步：比对参考上限"))
        assertTrue(summary.contains("第三步：给结论"))
    }

    @Test
    fun truncationNeverCutsASentenceInHalf() {
        val repository = DeepSeekRepository(OkHttpClient())
        val lines = (1..40).joinToString("\n") { "第 $it 行说明" }
        val cut = repository.truncateAtLineBreak(lines, 40)
        assertTrue(cut.endsWith("…"))
        val head = cut.removeSuffix("…")
        assertTrue("the head must end on a complete line", head.endsWith("说明"))
        assertTrue(lines.startsWith(head))
    }

    @Test
    fun userPromptCarriesTheTrendVolPositionCap() {
        val snapshot = AiContextBuilder.fromScores(
            symbol = "BTC",
            mode = AiScoreMode.BOTTOM,
            bottom = null,
            top = null,
            trendVolPositionCap = TrendVolPositionCap(
                ema20 = 100.0,
                ema60 = 90.0,
                rv30 = 0.64,
                trendUp = true,
                targetWeight = 0.625,
            ),
        )
        val cap = JSONObject(snapshot.toUserPrompt()).getJSONObject("trend_vol_position_cap")
        assertEquals("S1_PLUS_V2_2", cap.getString("formula"))
        assertTrue(cap.getBoolean("trend_up"))
        assertEquals(0.64, cap.getDouble("rv30"), 1e-9)
        assertEquals(0.625, cap.getDouble("target_weight_cap"), 1e-9)
        assertFalse(cap.getBoolean("is_buy_signal"))
    }

    // ---------------------------------------------------------------- phase 2 / 3
    @Test
    fun researchContextIsAssembledFromTheBundleAndDriftState() {
        val bundle = sampleBundle()
        val assessments = listOf(
            DriftAssessment(
                symbol = "BTC",
                regime = "bear_normal",
                horizonDays = 30,
                status = DriftStatus.WATCH,
                reason = "样本积累中（3 < 8）",
                samples = 3,
                observedHitRate = 0.33,
                observedAverageReturn = 0.01,
                expectedRate = 0.51,
                expectedCiLo = 0.40,
                expectedCiHi = 0.61,
                expectedBaseRate = 0.48,
                expectedSampleSize = 84,
            ),
        )
        val context = AiContextBuilder.buildResearchContext(bundle, "BTC", assessments)
        assertEquals("RESEARCH_OBSERVATION", context?.researchStatus)
        assertEquals(listOf("ETH_7_top_risk"), context?.admittedTasks)
        assertEquals(0, context?.bottomAdmittedCount)
        assertEquals("bear_normal", context?.symbolRegime)
        assertEquals(0.512, context?.conditionalRate)
        assertEquals(0.406, context?.conditionalCiLo)
        assertEquals(84.0, context?.conditionalNEff)
        assertEquals("观察", context?.driftStatus)
        assertEquals(3, context?.driftSamples)
        assertTrue(context?.regimeAttribution?.contains("近似归属") == true)
    }

    @Test
    fun userPromptCarriesResearchAndHoldRiskContext() {
        val bundle = sampleBundle()
        val context = AiContextBuilder.buildResearchContext(bundle, "BTC", emptyList())
        val snapshot = AiContextBuilder.fromScores(
            symbol = "BTC",
            mode = AiScoreMode.BOTTOM,
            bottom = null,
            top = null,
            researchContext = context,
            holdRiskContext = HoldRiskContext(positionPercent = 35.0, averageCostUsdt = 61000.0),
        )
        val prompt = snapshot.toUserPrompt()
        assertTrue(prompt.contains("research_context"))
        assertTrue(prompt.contains("hold_risk_context"))
        // org.json normalises trailing zeros (35.0 -> 35), so assert on parsed values.
        val json = JSONObject(prompt)
        val research = json.getJSONObject("research_context")
        assertEquals("RESEARCH_OBSERVATION", research.getString("research_status"))
        assertEquals("bear_normal", research.getString("symbol_regime_v2"))
        assertEquals(0, research.getInt("bottom_direction_admitted_models"))
        assertEquals("ETH_7_top_risk", research.getJSONArray("admitted_tasks").getString(0))
        assertTrue(research.getString("regime_attribution").contains("近似归属"))
        val hold = json.getJSONObject("hold_risk_context")
        assertEquals("user_input_local_only", hold.getString("source"))
        assertEquals(35.0, hold.getDouble("position_percent"), 0.0001)
        assertEquals(61000.0, hold.getDouble("average_cost_usdt"), 0.0001)
    }

    @Test
    fun missingBundleProducesNoResearchContext() {
        assertEquals(null, AiContextBuilder.buildResearchContext(null, "BTC", emptyList()))
    }

    @Test
    fun thinConditionalCellIsNotSentAsAnAiConclusion() {
        val thinBundle = sampleBundle().copy(
            conditional = sampleBundle().conditional.map { it.copy(nEff = 9.99) },
        )

        val context = AiContextBuilder.buildResearchContext(thinBundle, "BTC", emptyList())

        assertNull(context?.conditionalRate)
        assertNull(context?.conditionalNEff)
    }

    @Test
    fun thinDriftBaselineIsNotUsedAsTheResearchExpectation() {
        val thinBundle = sampleBundle().copy(
            conditional = sampleBundle().conditional.map { it.copy(nEff = 9.99) },
            driftExpectations = listOf(
                DriftExpectation(
                    symbol = null,
                    regime = "bear_normal",
                    horizonDays = 30,
                    bucket = "score>=50",
                    rate = 0.5,
                    ciLo = 0.4,
                    ciHi = 0.6,
                    baseRate = 0.45,
                    sampleSize = 100,
                    nEff = 9.99,
                ),
            ),
        )

        assertNull(thinBundle.driftExpectationFor("BTC", "bear_normal", 30))
    }

    private fun sampleBundle(): ResearchBundle = ResearchBundle(
        generatedAtUtc = "2026-12-07T00:00:00Z",
        researchStatus = "RESEARCH_OBSERVATION",
        ruleVersion = "prereg_v1.3",
        dataSnapshotId = "stage1",
        disclaimer = "研究观察，不产生买入信号。",
        signalsEnabled = false,
        autoTradingEnabled = false,
        admitted = 1,
        failed = 9,
        insufficientEvidence = 8,
        strategyDecision = "FAIL",
        tasks = listOf(
            ResearchTask(
                task = "ETH_7_top_risk",
                model = "M2_logistic_full_C0.1",
                decision = "PASS",
                oosBrier = 0.2495,
                m0Brier = 0.2547,
                m1Brier = 0.2506,
                oosEce = 0.0726,
                calibration = "platt",
                neffOos = 84.0,
                sampleGate = true,
            ),
            ResearchTask(
                task = "ETH_7_bottom_opportunity",
                model = "M2_logistic_full_C0.1",
                decision = "FAIL",
                oosBrier = 0.2466,
                m0Brier = 0.2518,
                m1Brier = 0.2477,
                oosEce = 0.0856,
                calibration = "platt",
                neffOos = 84.0,
                sampleGate = true,
            ),
        ),
        symbols = listOf(
            ResearchSymbolEntry(
                symbol = "BTC",
                date = "2026-12-06",
                marketRegime = "bear_normal",
                marketRegimeV2 = "bear_normal",
                dataQualityOk = true,
                baselineBottomScore = 65,
                baselineTopScore = 18,
                confidence = ResearchConfidence(1.0, 1.0, 0.54, 0.46, 0.90, 0.30),
                horizonAgreement = 0.5,
                horizons = emptyList(),
            ),
        ),
        history = emptyList(),
        conflicts = emptyList(),
        decisions = emptyList(),
        strategyRows = emptyList(),
        conditional = listOf(
            ResearchConditionalCell(
                symbol = "BTC",
                horizonDays = 30,
                side = "bottom",
                regime = "bear_normal",
                bucket = "score>=50",
                n = 84,
                nEff = 84.0,
                rate = 0.512,
                ciLo = 0.406,
                ciHi = 0.615,
                medianReturn = 0.01,
                event = "positive_net_return",
            ),
        ),
        costSensitivity = emptyList(),
        frozenBatchPlan = null,
        frozenPositionWeights = null,
        frozenRiskBudget = null,
        versionDataSha = null,
        versionConfigSha = null,
        versionPreregSha = null,
    )
}
