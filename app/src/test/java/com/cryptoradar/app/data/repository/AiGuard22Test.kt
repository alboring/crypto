package com.cryptoradar.app.data.repository

import com.cryptoradar.app.domain.model.AiScoreMode
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** App 2.2 AI boundary tests: permission wording, no-trading rules, data-time disclosure. */
class AiGuard22Test {

    private val repository = DeepSeekRepository(OkHttpClient())

    @Test
    fun promptsSeparateTaskRawPassFromModelAdmissionAndSignals() {
        val prompt = repository.buildSystemPrompt("用户纪律", AiScoreMode.BOTTOM)
        assertTrue(prompt.contains("task_raw_pass_count"))
        assertTrue(prompt.contains("model_admitted_count=0") || prompt.contains("model_admitted_count"))
        assertTrue(prompt.contains("signals_enabled=false"))
        assertTrue(prompt.contains("不代表整体策略准入") || prompt.contains("不代表整体准入"))
        assertTrue(prompt.contains("不得建议合约、杠杆、借贷、做空或自动交易"))
        assertTrue(prompt.contains("data_timestamp_ms") || prompt.contains("generated_at_utc"))
        assertFalse(prompt.contains("如果模型已准入可以买入"))
    }

    @Test
    fun researchPromptDoesNotClaimEveryModelAdmittedOrGrantBuyAdvice() {
        val prompt = repository.buildResearchSystemPrompt(
            discipline = "仅现货",
            admissionFacts = "任务级原始门禁通过 1 项：ETH_7_top_risk（单任务原始通过，不代表整体策略准入）\n" +
                "策略门禁准入模型数：0；signals_enabled=false",
            auditTarget = "ETH·30天",
        )
        assertTrue(prompt.contains("只读研究审计"))
        assertTrue(prompt.contains("不得输出任何主动买入建议"))
        assertTrue(prompt.contains("ETH_7_top_risk"))
        assertTrue(prompt.contains("signals_enabled=false"))
    }

    @Test
    fun malformedAiTierSuggestionsNeverBypassValidator() {
        val bad = """{"discipline_check":"通过","counter_evidence":"无","suggested_tiers":[{"discount":0,"weight":100}]}"""
        val parsed = repository.parseStructuredAudit(bad, allowSuggestedTiers = true)
        assertTrue(parsed?.suggestedTiers.isNullOrEmpty())
    }
}
