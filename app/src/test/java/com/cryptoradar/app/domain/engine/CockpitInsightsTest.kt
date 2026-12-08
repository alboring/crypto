package com.cryptoradar.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App 1.0 cockpit helpers: plain language status composition and the link
 * between the local position and the read-only S1_EMA reference cap.
 */
class CockpitInsightsTest {

    // ------------------------------------------------------------- status

    @Test
    fun strongTrendReadsAsConstructive() {
        val brief = CockpitStatusComposer.compose(
            trendUp = true,
            capWeight = 0.62,
            bottomScore = 40,
            topScore = 30,
        )
        assertTrue(brief.trendText.contains("趋势走强"))
        assertTrue(brief.trendText.contains("62%"))
        assertFalse(brief.isDefensive)
    }

    @Test
    fun weakTrendIsDefensiveAndAsksForPatience() {
        val brief = CockpitStatusComposer.compose(
            trendUp = false,
            capWeight = 0.0,
            bottomScore = 65,
            topScore = null,
        )
        assertTrue(brief.trendText.contains("趋势走弱"))
        assertTrue(brief.scoreText.contains("底部分 65"))
        assertTrue(brief.actionText.contains("观望"))
        assertTrue(brief.isDefensive)
    }

    @Test
    fun flashCrashOverridesTheAction() {
        val brief = CockpitStatusComposer.compose(
            trendUp = true,
            capWeight = 0.8,
            bottomScore = 20,
            topScore = 20,
            flashCrashDropPercent = 3.1,
        )
        assertTrue(brief.actionText.contains("插针"))
        assertTrue(brief.isDefensive)
    }

    @Test
    fun overboughtTopScoreIsDefensive() {
        val brief = CockpitStatusComposer.compose(
            trendUp = true,
            capWeight = 0.9,
            bottomScore = null,
            topScore = 82,
        )
        assertTrue(brief.scoreText.contains("顶部分 82"))
        assertTrue(brief.isDefensive)
    }

    @Test
    fun missingInputsStillProduceAReadableLine() {
        val brief = CockpitStatusComposer.compose(
            trendUp = null,
            capWeight = null,
            bottomScore = null,
            topScore = null,
        )
        assertTrue(brief.trendText.contains("暂不可用"))
        assertTrue(brief.headline.isNotBlank())
    }

    // ------------------------------------------------------- position link

    @Test
    fun positionLinkReportsTheRoomLeftInUsdt() {
        val link = PositionCapLinker.link(
            totalBudgetUsdt = 10_000.0,
            positionUsdt = 3_000.0,
            positionPercent = null,
            capWeight = 0.5,
        )
        assertEquals(0.3, link.positionWeight!!, 1e-9)
        assertEquals(0.5, link.capWeight!!, 1e-9)
        assertEquals(0.2, link.gapWeight!!, 1e-9)
        assertEquals(2_000.0, link.gapUsdt!!, 1e-6)
        assertFalse(link.isOverCap)
    }

    @Test
    fun positionLinkFlagsAnOverCapPosition() {
        val link = PositionCapLinker.link(
            totalBudgetUsdt = 10_000.0,
            positionUsdt = 7_000.0,
            positionPercent = null,
            capWeight = 0.5,
        )
        assertTrue(link.isOverCap)
        assertEquals(-0.2, link.gapWeight!!, 1e-9)
    }

    @Test
    fun positionLinkFallsBackToTheStoredPercentage() {
        val link = PositionCapLinker.link(
            totalBudgetUsdt = null,
            positionUsdt = null,
            positionPercent = 35.0,
            capWeight = 0.4,
        )
        assertEquals(0.35, link.positionWeight!!, 1e-9)
        assertFalse(link.hasBudget)
        assertNull(link.gapUsdt)
    }

    @Test
    fun positionLinkStaysEmptyWithoutAnyInput() {
        val link = PositionCapLinker.link(null, null, null, 0.4)
        assertNull(link.positionWeight)
        assertNull(link.gapWeight)
    }

    // ------------------------------------------------------------- verdict

    @Test
    fun verdictParserReadsThePrefixedVerdict() {
        val approved = AiVerdictParser.parse("通过：与纪律一致，无偏离")
        assertTrue(approved.isApproved)
        assertEquals("通过", approved.label)
        assertEquals("与纪律一致，无偏离", approved.detail)
        val rejected = AiVerdictParser.parse("否决：仓位超过个人上限")
        assertFalse(rejected.isApproved)
        assertEquals("否决", rejected.label)
        assertEquals("仓位超过个人上限", rejected.detail)
    }

    @Test
    fun verdictParserFallsBackToKeywords() {
        assertFalse(AiVerdictParser.parse("该计划与纪律冲突").isApproved)
        assertTrue(AiVerdictParser.parse("整体与纪律一致").isApproved)
        assertEquals("待确认", AiVerdictParser.parse("").label)
    }

    @Test
    fun verdictParserKeepsTheShortBulletLines() {
        val verdict = AiVerdictParser.parse(
            "否决：当前仓位已超参考上限 18%，别再加仓\n- 趋势走弱，参考上限 0%\n- Regime 历史胜率偏低",
        )
        assertEquals("否决", verdict.label)
        assertEquals(AiVerdictTone.REJECTED, verdict.tone)
        assertFalse(verdict.isApproved)
        assertEquals("当前仓位已超参考上限 18%，别再加仓", verdict.detail)
        assertEquals(
            listOf("趋势走弱，参考上限 0%", "Regime 历史胜率偏低"),
            verdict.bullets,
        )
    }

    @Test
    fun verdictParserReadsACautionVerdict() {
        val verdict = AiVerdictParser.parse("谨慎：加仓节奏可以更慢一点")
        assertEquals("谨慎", verdict.label)
        assertEquals(AiVerdictTone.CAUTION, verdict.tone)
        assertFalse(verdict.isApproved)
    }
}

