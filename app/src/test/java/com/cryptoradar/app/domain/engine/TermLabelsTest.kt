package com.cryptoradar.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App 1.5: the user must never see research identifiers.
 */
class TermLabelsTest {

    @Test
    fun regimeAndBucketAreSpokenInChinese() {
        assertEquals("熊市高波动", TermLabels.regime("bear_high"))
        assertEquals("震荡高位", TermLabels.regime("range_high"))
        assertEquals("牛市常态", TermLabels.regime("bull_normal"))
        assertEquals("底部评分 < 50 分", TermLabels.bucket("score<50"))
        assertEquals("底部评分 ≥ 50 分", TermLabels.bucket("score>=50"))
        assertEquals("该状态全部样本", TermLabels.bucket("ALL"))
    }

    @Test
    fun sanitizerRemovesInternalIdentifiers() {
        val raw = "hold_risk_context 未填，bear_high 下 n_eff 只有 47.1，命中 score<50 桶"
        val clean = AiTextSanitizer.sanitize(raw)
        assertFalse(clean.contains("hold_risk_context"))
        assertFalse(clean.contains("bear_high"))
        assertFalse(clean.contains("n_eff"))
        assertFalse(clean.contains("score<50"))
        assertTrue(clean.contains("持仓上下文"))
        assertTrue(clean.contains("熊市高波动"))
        assertTrue(clean.contains("独立事件数"))
        assertTrue(clean.contains("底部评分 < 50 分"))
    }

    @Test
    fun sanitizerTurnsRawProbabilitiesIntoPercentages() {
        val clean = AiTextSanitizer.sanitize("历史胜率 0.7288 未经验证")
        assertTrue(clean.contains("72.9%"))
        assertFalse(clean.contains("0.7288"))
    }

    @Test
    fun sanitizerKeepsOrdinaryChineseText() {
        val text = "当前仓位已超参考上限 18%，别再加仓"
        assertEquals(text, AiTextSanitizer.sanitize(text))
    }

    @Test
    fun fearGreedClassificationIsTranslated() {
        assertEquals("极度恐慌", TermLabels.fearGreed("Extreme Fear"))
        assertEquals("极度恐慌", TermLabels.fearGreed("extreme fear"))
        assertEquals("中性", TermLabels.fearGreed("Neutral"))
        assertEquals("贪婪", TermLabels.fearGreed("Greed"))
        assertEquals("等待数据", TermLabels.fearGreed(null))
    }

    @Test
    fun leftoverSnakeCaseTokensNeverReachTheUser() {
        val clean = AiTextSanitizer.sanitize("字段 market_regime_v2 不可用")
        assertFalse(clean.contains("market_regime_v2"))
    }
}
