package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.domain.model.AccountSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class OkxAccountParserTest {

    @Test
    fun strictReadOnlyPermissionRejectsTradeWithdrawTransferAndMissingPerm() {
        assertTrue(OkxAccountParser.parsePermission("read_only").isStrictReadOnly)
        assertTrue(OkxAccountParser.parsePermission("read").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("read,trade").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("read,withdraw").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("transfer").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("trade").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("").isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission(null).isStrictReadOnly)
        assertFalse(OkxAccountParser.parsePermission("read,unknown").isStrictReadOnly)
    }

    @Test
    fun configParserReturnsAccountTypeAndStrictPerm() {
        val root = JSONObject(
            """{"code":"0","data":[{"acctLv":"1","perm":"read_only"}]}""",
        )
        val permission = OkxAccountParser.parseConfig(root)
        assertNotNull(permission)
        assertTrue(permission!!.isStrictReadOnly)
        assertEquals("1", permission.accountType)
        val missing = JSONObject("""{"code":"0","data":[{"acctLv":"1"}]}""")
        assertFalse(OkxAccountParser.parseConfig(missing)!!.isStrictReadOnly)
    }

    @Test
    fun balancePayloadRequiresFirstObjectAndDetailsArray() {
        val ok = org.json.JSONArray("""[{"totalEq":"0","details":[]}]""")
        assertTrue(OkxAccountParser.hasAccountBalanceDetails(ok))
        assertFalse(OkxAccountParser.hasAccountBalanceDetails(org.json.JSONArray("[]")))
        assertFalse(OkxAccountParser.hasAccountBalanceDetails(org.json.JSONArray("""[{"totalEq":"100"}]""")))
        assertFalse(OkxAccountParser.hasAccountBalanceDetails(null))
    }

    @Test
    fun balanceParserKeepsZeroQuantityOutAndMarksLiabilityExcluded() {
        val root = JSONObject(
            """{"code":"0","data":[{"uTime":"1700000000000","totalEq":"100","details":[
                {"ccy":"BTC","eq":"0.5","availBal":"0.4","frozenBal":"0.1","liab":""},
                {"ccy":"USDT","eq":"1000","availBal":"1000","frozenBal":"0"},
                {"ccy":"DOGE","eq":"0","availBal":"0"},
                {"ccy":"ETH","eq":"2","availBal":"1","frozenBal":"1","liab":"0.5"}
            ]}]}""",
        )
        val parsed = OkxAccountParser.parseAccountBalance(root)
        assertEquals(3, parsed.entries.size)
        val btc = parsed.entries.first { it.asset == "BTC" }
        assertEquals(AccountSection.TRADING, btc.section)
        assertEquals(0.5, btc.quantity, 1e-12)
        assertEquals(0.4, btc.available, 1e-12)
        assertEquals(0.1, btc.frozen, 1e-12)
        assertEquals(1700000000000L, parsed.sourceTimeMillis)
        assertTrue(parsed.hasExcludedParts)
        assertNotNull(parsed.excludedNote)
        assertTrue(parsed.entries.first { it.asset == "ETH" }.liability > 0.49)
    }

    @Test
    fun fundingParserReadsBalancesAndMarksFundingSection() {
        val root = JSONObject(
            """{"code":"0","data":[{"ccy":"BTC","bal":"0.2","avail":"0.1","frozenBal":"0.1"},{"ccy":"USDT","bal":"0"}]}""",
        )
        val parsed = OkxAccountParser.parseFundingBalances(root)
        assertEquals(1, parsed.entries.size)
        assertEquals(AccountSection.FUNDING, parsed.entries.first().section)
        assertEquals(0.2, parsed.entries.first().quantity, 1e-12)
        assertFalse(parsed.hasExcludedParts)
    }
}
