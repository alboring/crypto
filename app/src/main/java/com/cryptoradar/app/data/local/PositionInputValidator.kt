package com.cryptoradar.app.data.local

import java.util.Locale
import kotlin.math.abs

data class FieldInputResult(
    val value: Double?,
    val error: String? = null,
) {
    val ok: Boolean get() = error == null
}

data class PositionInputValidation(
    val ok: Boolean,
    val totalBudgetUsdt: Double? = null,
    val positionUsdt: Double? = null,
    val assetPositionsUsdt: Map<String, Double> = emptyMap(),
    val errors: List<String> = emptyList(),
) {
    val message: String get() = errors.joinToString("；")
}

/**
 * App 2.2 strict local input validation.
 *
 * Rejects malformed text ("." / "-" / "1e999" / NaN / Infinity), negative values,
 * non-positive cost, position above budget without explicit opt-in, and treats an
 * explicitly cleared optional field as null (never as an implicit 0 that overwrites).
 */
object PositionInputValidator {

    fun parsePositiveBudget(raw: String): FieldInputResult {
        val text = raw.trim()
        if (text.isEmpty()) return FieldInputResult(null)
        val value = text.toDoubleOrNull()
        return when {
            value == null || !value.isFinite() -> FieldInputResult(null, "总预算格式非法")
            value <= 0.0 -> FieldInputResult(null, "总预算必须大于 0")
            value > MAX_SAFE_USDT -> FieldInputResult(null, "总预算数值过大")
            else -> FieldInputResult(value)
        }
    }

    fun parseNonNegativeAmount(raw: String, label: String): FieldInputResult {
        val text = raw.trim()
        if (text.isEmpty()) return FieldInputResult(null)
        val value = text.toDoubleOrNull()
        return when {
            value == null || !value.isFinite() -> FieldInputResult(null, "$label 格式非法")
            value < 0.0 -> FieldInputResult(null, "$label 不能为负")
            value > MAX_SAFE_USDT -> FieldInputResult(null, "$label 数值过大")
            else -> FieldInputResult(value)
        }
    }

    fun parsePositiveCost(raw: String): FieldInputResult {
        val text = raw.trim()
        if (text.isEmpty()) return FieldInputResult(null)
        val value = text.toDoubleOrNull()
        return when {
            value == null || !value.isFinite() -> FieldInputResult(null, "持仓均价格式非法")
            value <= 0.0 -> FieldInputResult(null, "持仓均价必须大于 0")
            value > MAX_SAFE_USDT -> FieldInputResult(null, "持仓均价数值过大")
            else -> FieldInputResult(value)
        }
    }

    fun parseAssetPositions(
        rawBySymbol: Map<String, String>,
        strict: Boolean = true,
    ): Pair<Map<String, Double>, List<String>> {
        val out = mutableMapOf<String, Double>()
        val errors = mutableListOf<String>()
        rawBySymbol.forEach { (rawSymbol, rawText) ->
            val symbol = SettingsSanitizer.normalizeSymbol(rawSymbol)
            if (symbol.isEmpty()) return@forEach
            val parsed = parseNonNegativeAmount(rawText, "$symbol 持仓金额")
            if (!parsed.ok) {
                if (strict) errors += parsed.error ?: "$symbol 持仓金额非法"
            } else if (parsed.value != null) {
                out[symbol] = parsed.value
            }
        }
        return out to errors
    }

    fun validate(
        budgetRaw: String,
        positionRaw: String,
        assetRawBySymbol: Map<String, String>,
        allowOverBudget: Boolean,
    ): PositionInputValidation {
        val errors = mutableListOf<String>()
        val budget = parsePositiveBudget(budgetRaw)
        if (!budget.ok) errors += budget.error!!
        val totalPosition = parseNonNegativeAmount(positionRaw, "当前持仓金额")
        if (!totalPosition.ok) errors += totalPosition.error!!
        val (assets, assetErrors) = parseAssetPositions(assetRawBySymbol)
        errors += assetErrors
        if (assets.isNotEmpty()) {
            if (assets.values.any { it > 0.0 } && budget.value == null) {
                errors += "已填写逐资产持仓时必须填写总预算"
            }
            val sumAssets = assets.values.sum()
            if (totalPosition.value != null && abs(sumAssets - totalPosition.value!!) > 0.01 &&
                sumAssets > 0.0 && totalPosition.value!! > 0.0
            ) {
                errors += "逐资产持仓合计 ${format(sumAssets)} 与当前持仓金额 ${format(totalPosition.value!!)} 不一致"
            }
        }
        val effectivePosition = totalPosition.value ?: assets.values.sum().takeIf { it > 0.0 }
        if (!allowOverBudget && budget.value != null && effectivePosition != null &&
            effectivePosition > budget.value!! + 1e-9
        ) {
            errors += "当前持仓 ${format(effectivePosition)} 大于总预算 ${format(budget.value!!)}；" +
                "如确实超预算请先开启「允许超预算持仓」"
        }
        return PositionInputValidation(
            ok = errors.isEmpty(),
            totalBudgetUsdt = budget.value,
            positionUsdt = effectivePosition,
            assetPositionsUsdt = assets,
            errors = errors,
        )
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.2f", value)

    const val MAX_SAFE_USDT = 1.0e15
}
