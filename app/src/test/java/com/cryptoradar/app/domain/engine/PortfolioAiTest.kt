package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.repository.DeepSeekRepository
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioAiTest {

    private val now = 1_800_000_000_000L

    private fun context(): Pair<com.cryptoradar.app.domain.model.AccountSnapshot, com.cryptoradar.app.domain.model.PortfolioAiContext> {
        val raw = RawAccountSnapshot(
            alias = "我的主账户",
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.01),
                BalanceEntry("ETH", AccountSection.FUNDING, 1.0),
                BalanceEntry("USDT", AccountSection.TRADING, 500.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 42.0),
            ),
            receivedAtMillis = now,
        )
        val snapshot = AccountValuationEngine.valuate(
            raw,
            mapOf(
                "BTC" to SpotPriceQuote("BTC", 50_000.0, now, "test"),
                "ETH" to SpotPriceQuote("ETH", 3_000.0, now, "test"),
                "USDT" to SpotPriceQuote("USDT", 1.0, now, "test"),
            ),
            now,
        )!!
        val alloc = listOf(
            PortfolioAllocationItem("BTC", 0.20, 0.20, null, "test", 0.5, false),
            PortfolioAllocationItem("ETH", 0.30, 0.30, null, "test", 0.5, false),
        )
        val summary = PortfolioRiskSummary(
            totalAllocatedWeight = 0.50,
            cashReserveWeight = 0.50,
            totalBudgetUsdt = null,
            allocatedBudgetUsdt = null,
            cashReserveUsdt = null,
            items = alloc,
            targetVolCeiling = 0.40,
            estimatedVolUpperBound = 0.25,
        )
        val report = AccountRiskBridge.buildFromAccount(snapshot, summary, now, 16.0)!!
        return snapshot to PortfolioAiContextBuilder.build(snapshot, report, now)!!
    }

    @Test
    fun payloadContainsOnlyApprovedPortfolioSummaryAndNoCredentialsOrIds() {
        val (_, ctx) = context()
        val json = ctx.payloadJson
        assertTrue(json.contains("BTC"))
        assertTrue(json.contains("snapshot_time_ms"))
        assertTrue(json.contains("data_limitations"))
        assertTrue(json.contains("unpriced_asset_count"))
        // Alias/UID/order/credential-like fields are never part of the payload.
        assertFalse(json.contains("我的主账户"))
        assertFalse(json.contains("uid", ignoreCase = true))
        assertFalse(json.contains("api_key", ignoreCase = true))
        assertFalse(json.contains("secret", ignoreCase = true))
        assertFalse(json.contains("passphrase", ignoreCase = true))
        assertFalse(json.contains("order_id", ignoreCase = true))
        assertTrue(ctx.dataLimitations.any { it.contains("未估值") })
        assertTrue(ctx.previewLines.isNotEmpty())
        assertEquals("OKX 账户", ctx.dataSource)
    }

    @Test
    fun contractParserAcceptsCompleteJsonAndRejectsMalformedOrPartial() {
        val valid = """
            {
              "overall_assessment":"组合集中于 BTC 且存在未估值资产，先补全数据。",
              "top_risks":[
                {"claim":"BTC 权重偏高","evidence_fields":["BTC.actual_weight","BTC.target_weight"],"severity":"高","reasoning":"实际权重显著高于参考","what_would_change_this_view":"BTC 权重回落至参考附近"}
              ],
              "allocation_observations":["ETH 低于参考区间"],
              "system_constraints":["仅现货、只读、不自动调仓"],
              "counter_evidence":["现金储备充足缓冲波动"],
              "data_limitations":["1 项资产未估值"],
              "confidence":"中",
              "as_of":"1800000000000"
            }
        """.trimIndent()
        val parsed = PortfolioAiContractParser.parse(valid)
        assertNotNull(parsed)
        assertEquals("中", parsed!!.confidence)
        assertEquals(1, parsed.topRisks.size)
        assertEquals(listOf("BTC.actual_weight", "BTC.target_weight"), parsed.topRisks.first().evidenceFields)

        assertNull(PortfolioAiContractParser.parse("not json"))
        assertNull(PortfolioAiContractParser.parse("""{"overall_assessment":"x","top_risks":[]}"""))
        val missingEvidence = valid.replace("""["BTC.actual_weight","BTC.target_weight"]""", "[]")
        assertNull(PortfolioAiContractParser.parse(missingEvidence))
        val missingField = valid.replace(""""what_would_change_this_view":"BTC 权重回落至参考附近"""", """"other":"x"""")
        assertNull(PortfolioAiContractParser.parse(missingField))
    }

    @Test
    fun portfolioPromptEnforcesReadOnlyContractAndPrivacy() {
        val repo = DeepSeekRepository(OkHttpClient())
        val prompt = repo.buildPortfolioOpinionSystemPrompt("只做现货")
        listOf(
            "overall_assessment", "top_risks", "allocation_observations", "system_constraints",
            "counter_evidence", "data_limitations", "confidence", "as_of",
            "evidence_fields", "what_would_change_this_view",
        ).forEach { key -> assertTrue(key, prompt.contains(key)) }
        assertTrue(prompt.contains("禁止：修改评分"))
        assertTrue(prompt.contains("禁止输出自动交易动作"))
        assertTrue(prompt.contains("DATA_HOLD"))
        assertTrue(prompt.contains("只做现货"))
        assertFalse(prompt.contains("buildPortfolioOpinion"))
    }
}
