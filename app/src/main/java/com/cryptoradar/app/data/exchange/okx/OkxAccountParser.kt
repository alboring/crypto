package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import org.json.JSONArray
import org.json.JSONObject

data class OkxPermission(val permRaw: String, val isStrictReadOnly: Boolean, val accountType: String)

data class ParsedOkxBalances(
    val entries: List<BalanceEntry>,
    val hasExcludedParts: Boolean,
    val excludedNote: String?,
    val sourceTimeMillis: Long,
)

/** Pure OKX V5 response parsers. Fields missing or malformed fail closed. */
object OkxAccountParser {

    private val WRITE_PERMISSION_TOKENS = setOf(
        "trade", "withdraw", "transfer", "margin", "lever", "borrow", "repay", "convert", "earn",
    )
    private val READ_ONLY_TOKENS = setOf("read", "read_only", "readonly")

    /**
     * Strict read-only permission check. Missing `perm`, unknown tokens or any
     * trade/withdraw/transfer permission must be rejected; never default allow.
     */
    fun parsePermission(permRaw: String?): OkxPermission {
        val raw = permRaw?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        if (raw.isBlank()) return OkxPermission("", false, "")
        val tokens = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return OkxPermission(raw, false, "")
        val hasWrite = tokens.any { it in WRITE_PERMISSION_TOKENS || it.contains("trade") || it.contains("withdraw") || it.contains("transfer") }
        val allReadOnly = tokens.all { it in READ_ONLY_TOKENS }
        return OkxPermission(raw, allReadOnly && !hasWrite, "")
    }

    fun parseConfig(root: JSONObject): OkxPermission? {
        val data = root.optJSONArray("data") ?: return null
        val first = data.optJSONObject(0) ?: return null
        val perm = parsePermission(first.optString("perm"))
        val acctLv = first.optString("acctLv").ifBlank { first.optString("acctType") }
        return perm.copy(accountType = acctLv)
    }

    /**
     * A trading-account balance payload is only usable when `data[0]` exists and
     * carries a `details` array. Missing fields must fail as protocol errors, never
     * degrade to "empty account" / zero equity.
     */
    fun hasAccountBalanceDetails(data: JSONArray?): Boolean {
        val first = data?.optJSONObject(0) ?: return false
        return first.optJSONArray("details") != null
    }

    fun parseAccountBalance(root: JSONObject): ParsedOkxBalances {
        val data = root.optJSONArray("data") ?: return ParsedOkxBalances(emptyList(), false, null, 0L)
        val first = data.optJSONObject(0) ?: return ParsedOkxBalances(emptyList(), false, null, 0L)
        val details = first.optJSONArray("details") ?: JSONArray()
        val entries = mutableListOf<BalanceEntry>()
        var hasLiability = false
        val updated = first.optLong("uTime", 0L).takeIf { it > 0L } ?: 0L
        for (i in 0 until details.length()) {
            val item = details.optJSONObject(i) ?: continue
            val asset = item.optString("ccy").trim().uppercase(java.util.Locale.US)
            if (asset.isBlank()) continue
            val eq = item.optDoubleOrNull("eq")
                ?: item.optDoubleOrNull("cashBal")
                ?: run {
                    val avail = item.optDoubleOrNull("availBal") ?: 0.0
                    val frozen = item.optDoubleOrNull("frozenBal") ?: 0.0
                    avail + frozen
                }
            val available = item.optDoubleOrNull("availBal") ?: item.optDoubleOrNull("cashBal") ?: 0.0
            val frozen = item.optDoubleOrNull("frozenBal") ?: 0.0
            val liability = listOf("liab", "crossLiab", "isoLiab").sumOf { key ->
                item.optDoubleOrNull(key)?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            }
            if (!eq.isFinite() || eq < 0.0) continue
            if (eq <= 1e-12 && liability <= 1e-12) continue
            if (liability > 1e-12) hasLiability = true
            entries += BalanceEntry(
                asset = asset,
                section = AccountSection.TRADING,
                quantity = eq.coerceAtLeast(0.0),
                available = available.coerceIn(0.0, maxOf(eq, available)),
                frozen = frozen.coerceAtLeast(0.0),
                liability = liability,
                updatedAtMillis = updated,
            )
        }
        return ParsedOkxBalances(
            entries = entries,
            hasExcludedParts = hasLiability,
            excludedNote = if (hasLiability) "账户含借贷/杠杆负债，未纳入本版现货组合模型" else null,
            sourceTimeMillis = updated,
        )
    }

    fun parseFundingBalances(root: JSONObject): ParsedOkxBalances {
        val data = root.optJSONArray("data") ?: return ParsedOkxBalances(emptyList(), false, null, 0L)
        val entries = mutableListOf<BalanceEntry>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val asset = item.optString("ccy").trim().uppercase(java.util.Locale.US)
            if (asset.isBlank()) continue
            val bal = item.optDoubleOrNull("bal") ?: item.optDoubleOrNull("cashBal") ?: continue
            if (!bal.isFinite() || bal <= 1e-12) continue
            val avail = item.optDoubleOrNull("avail") ?: item.optDoubleOrNull("availBal") ?: bal
            val frozen = item.optDoubleOrNull("frozenBal") ?: 0.0
            entries += BalanceEntry(
                asset = asset,
                section = AccountSection.FUNDING,
                quantity = bal,
                available = avail.coerceIn(0.0, maxOf(bal, avail)),
                frozen = frozen.coerceAtLeast(0.0),
                updatedAtMillis = item.optLong("uTime", 0L).takeIf { it > 0L } ?: 0L,
            )
        }
        return ParsedOkxBalances(entries, false, null, entries.maxOfOrNull { it.updatedAtMillis } ?: 0L)
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key).trim().toDoubleOrNull() ?: return null
        return value.takeIf { it.isFinite() }
    }
}
