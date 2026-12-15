package com.cryptoradar.app.data.local

import com.cryptoradar.app.domain.model.ResearchAdmissionState
import com.cryptoradar.app.domain.model.ResearchFreshness
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/**
 * App 2.2 research bundle integrity & provenance report.
 *
 * Strictly separates:
 *  - task-level raw gate results (`taskRawPassCount`, e.g. ETH_7_top_risk),
 *  - strategy-gate model admission (`modelAdmittedCount`),
 *  - product signal permission (`signalsEnabled` / `autoTradingEnabled`).
 *
 * A task-level PASS never implies model admission or trading permission. Invalid
 * bundles disable research reference only and never affect local S1+ sizing.
 */
data class ResearchBundleIntegrityReport(
    val isValid: Boolean,
    val sha256: String?,
    val byteSize: Int,
    val bundleVersion: String,
    val violations: List<String>,
    val warnings: List<String>,
    val freshness: ResearchFreshness,
    val ageDays: Long?,
    val generatedAtUtc: String,
    val status: ResearchAdmissionState,
    val statusLabel: String,
    val freshnessLabel: String,
    val taskRawPassCount: Int,
    val taskFailCount: Int,
    val taskInsufficientEvidenceCount: Int,
    val taskRawPassNames: List<String>,
    val modelAdmittedCount: Int,
    val strategyDecision: String,
    val signalsEnabled: Boolean,
    val autoTradingEnabled: Boolean,
    val canEmitSignalReference: Boolean,
    val provenanceComplete: Boolean,
    val pipelineRebuildAvailable: Boolean = false,
    val provenanceText: String,
)

object ResearchBundleIntegrityChecker {

    const val WARNING_AFTER_DAYS = 7L
    const val EXPIRE_AFTER_DAYS = 30L
    private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L
    private const val FUTURE_TOLERANCE_MILLIS = 5L * 60L * 1_000L

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { String.format(Locale.US, "%02x", it) }

    fun assess(
        loadResult: ResearchBundleLoadResult?,
        nowMillis: Long = System.currentTimeMillis(),
    ): ResearchBundleIntegrityReport {
        if (loadResult !is ResearchBundleLoadResult.Loaded) {
            val reason = when (loadResult) {
                is ResearchBundleLoadResult.AssetMissing -> "资产缺失：${loadResult.assetName}"
                is ResearchBundleLoadResult.ParseFailed -> "JSON 解析失败：${loadResult.detail}"
                is ResearchBundleLoadResult.ReadFailed -> "资产读取失败：${loadResult.detail}"
                null -> "尚未加载研究快照"
                is ResearchBundleLoadResult.Loaded -> ""
            }
            return invalidReport(
                violations = listOf("BUNDLE_INVALID：$reason"),
                sha256 = null,
                byteSize = 0,
                bundle = null,
                nowMillis = nowMillis,
            )
        }
        return assessBundle(
            bundle = loadResult.bundle,
            sha256 = loadResult.sha256.takeIf { it.isNotBlank() },
            byteSize = loadResult.byteSize,
            nowMillis = nowMillis,
        )
    }

    fun assessBundle(
        bundle: ResearchBundle?,
        sha256: String?,
        byteSize: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
    ): ResearchBundleIntegrityReport {
        if (bundle == null) {
            return invalidReport(
                violations = listOf("BUNDLE_INVALID：研究快照为空"),
                sha256 = sha256,
                byteSize = byteSize,
                bundle = null,
                nowMillis = nowMillis,
            )
        }
        val violations = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (bundle.researchStatus.isBlank()) violations += "缺少 research_status"
        if (bundle.ruleVersion.isBlank()) violations += "缺少 rule_version"
        if (bundle.dataSnapshotId.isBlank()) violations += "缺少 data_snapshot_id"
        if (bundle.strategyDecision.isNullOrBlank()) violations += "缺少 strategy_decision"
        if (bundle.tasks.isEmpty()) violations += "任务列表为空"
        if (bundle.symbols.isEmpty()) violations += "币种样本列表为空"
        if (sha256.isNullOrBlank() || !SHA256_REGEX.matches(sha256)) {
            violations += "快照 SHA-256 缺失或格式非法"
        }
        val versionHashes = listOf(bundle.versionDataSha, bundle.versionConfigSha, bundle.versionPreregSha)
        if (versionHashes.any { it.isNullOrBlank() || !SHA256_REGEX.matches(it) }) {
            violations += "版本溯源哈希缺失（data/config/prereg）"
        }
        val generatedMillis = parseUtcMillis(bundle.generatedAtUtc)
        if (generatedMillis == null) {
            violations += "generated_at_utc 无法解析或时区不合法"
        } else if (generatedMillis > nowMillis + FUTURE_TOLERANCE_MILLIS) {
            violations += "generated_at_utc 位于未来，时间异常"
        }

        // Range checks: probability 0..1, score 0..100, sample counts non-negative.
        bundle.tasks.forEach { task ->
            task.oosBrier?.let { if (!it.isFinite() || it !in 0.0..1.0) violations += "任务 ${task.task} 的 Brier 超出 0..1" }
            task.oosEce?.let { if (!it.isFinite() || it !in 0.0..1.0) violations += "任务 ${task.task} 的 ECE 超出 0..1" }
            task.neffOos?.let { if (!it.isFinite() || it < 0.0) violations += "任务 ${task.task} 的 N_eff 为负" }
        }
        bundle.conditional.forEach { cell ->
            if (cell.n < 0) violations += "条件格 ${cell.symbol}/${cell.regime} 样本量为负"
            if (!cell.nEff.isFinite() || cell.nEff < 0.0) violations += "条件格 ${cell.symbol}/${cell.regime} N_eff 非法"
            val rate = cell.rate
            if (rate != null && (!rate.isFinite() || rate !in 0.0..1.0)) {
                violations += "条件格 ${cell.symbol}/${cell.regime} 概率超出 0..1"
            }
            listOf(cell.ciLo, cell.ciHi).forEach { ci ->
                if (ci != null && (!ci.isFinite() || ci !in 0.0..1.0)) {
                    violations += "条件格 ${cell.symbol}/${cell.regime} 置信区间超出 0..1"
                }
            }
            val lo = cell.ciLo
            val hi = cell.ciHi
            if (lo != null && hi != null && lo > hi) {
                violations += "条件格 ${cell.symbol}/${cell.regime} 置信区间下界大于上界"
            }
        }
        bundle.symbols.forEach { entry ->
            if (entry.baselineBottomScore !in 0..100) violations += "${entry.symbol} 底部基线分超出 0..100"
            if (entry.baselineTopScore !in 0..100) violations += "${entry.symbol} 顶部基线分超出 0..100"
            entry.horizons.forEach { h ->
                listOf(h.pPositive, h.pNegative, h.oosBrier, h.oosBrierBaseline).forEach { p ->
                    if (p != null && (!p.isFinite() || p !in 0.0..1.0)) {
                        violations += "${entry.symbol}/${h.horizonDays}d 概率或 Brier 超出 0..1"
                    }
                }
                if (h.neffOos != null && (!h.neffOos.isFinite() || h.neffOos < 0.0)) {
                    violations += "${entry.symbol}/${h.horizonDays}d N_eff 非法"
                }
            }
        }

        // Permission consistency: signals cannot be enabled without a true model admission.
        val modelAdmittedCount = bundle.modelAdmittedCount
        val strategyPass = bundle.strategyDecision.equals("PASS", ignoreCase = true)
        if (bundle.signalsEnabled && (modelAdmittedCount <= 0 || !strategyPass)) {
            violations += "信号开关为 true 但无整体准入模型（权限不一致）"
        }
        if (bundle.autoTradingEnabled) {
            violations += "auto_trading_enabled 必须为 false（只读边界）"
        }

        val ageDays = generatedMillis?.let { kotlin.math.max(0L, (nowMillis - it) / DAY_MILLIS) }
        val freshness = when {
            generatedMillis == null -> ResearchFreshness.UNKNOWN
            ageDays != null && ageDays > EXPIRE_AFTER_DAYS -> ResearchFreshness.EXPIRED
            ageDays != null && ageDays > WARNING_AFTER_DAYS -> ResearchFreshness.WARNING
            else -> ResearchFreshness.FRESH
        }
        if (freshness == ResearchFreshness.WARNING) {
            warnings += "研究快照已生成 ${ageDays ?: 0} 天，非最新市场状态，仅作历史观察"
        }
        if (freshness == ResearchFreshness.EXPIRED) {
            warnings += "研究快照已生成 ${ageDays ?: 0} 天（>30天），研究参考停用，仅保留本地 S1+"
        }

        val isValid = violations.isEmpty()
        val taskRawPassNames = bundle.tasks
            .filter { it.decision.equals("PASS", ignoreCase = true) }
            .map { it.task }
        val canEmit = isValid && strategyPass && modelAdmittedCount > 0 &&
            bundle.signalsEnabled && bundle.admitted > 0
        val status = when {
            !isValid -> ResearchAdmissionState.BUNDLE_INVALID
            canEmit -> ResearchAdmissionState.MODEL_ADMITTED
            !strategyPass -> ResearchAdmissionState.STRATEGY_REJECTED
            modelAdmittedCount <= 0 -> ResearchAdmissionState.SIGNALS_DISABLED
            else -> ResearchAdmissionState.RESEARCH_OBSERVATION
        }
        val statusLabel = buildString {
            append(status.label)
            if (taskRawPassNames.isNotEmpty()) {
                append(" · 单任务原始通过 ")
                append(taskRawPassNames.size)
                append(" 项（${taskRawPassNames.joinToString("、")}），不代表整体准入")
            }
            if (!bundle.signalsEnabled) append(" · 产品信号权限关闭")
        }
        val versionHashesOk = versionHashes.all { !it.isNullOrBlank() && SHA256_REGEX.matches(it) }
        val provenanceText = buildString {
            append("快照消费端")
            if (versionHashesOk) append(" · data/config/prereg 哈希齐全") else append(" · 溯源哈希不完整")
            append(" · 研究源代码与原始数据未随应用仓库提供（不可独立重建，pipeline_rebuild_available=false）")
        }
        return ResearchBundleIntegrityReport(
            isValid = isValid,
            sha256 = sha256,
            byteSize = byteSize,
            bundleVersion = bundle.bundleVersion,
            violations = violations,
            warnings = warnings,
            freshness = freshness,
            ageDays = ageDays,
            generatedAtUtc = bundle.generatedAtUtc,
            status = status,
            statusLabel = statusLabel,
            freshnessLabel = freshness.label,
            taskRawPassCount = taskRawPassNames.size,
            taskFailCount = bundle.tasks.count { it.decision.equals("FAIL", ignoreCase = true) },
            taskInsufficientEvidenceCount = bundle.tasks.count {
                it.decision.equals("INSUFFICIENT_EVIDENCE", ignoreCase = true)
            },
            taskRawPassNames = taskRawPassNames,
            modelAdmittedCount = modelAdmittedCount,
            strategyDecision = bundle.strategyDecision ?: "",
            signalsEnabled = bundle.signalsEnabled,
            autoTradingEnabled = bundle.autoTradingEnabled,
            canEmitSignalReference = canEmit,
            provenanceComplete = versionHashesOk,
            pipelineRebuildAvailable = false,
            provenanceText = provenanceText,
        )
    }

    private fun invalidReport(
        violations: List<String>,
        sha256: String?,
        byteSize: Int,
        bundle: ResearchBundle?,
        nowMillis: Long,
    ): ResearchBundleIntegrityReport {
        val generated = bundle?.generatedAtUtc.orEmpty()
        val millis = parseUtcMillis(generated)
        val ageDays = millis?.let { kotlin.math.max(0L, (nowMillis - it) / DAY_MILLIS) }
        val freshness = when {
            millis == null -> ResearchFreshness.UNKNOWN
            ageDays != null && ageDays > EXPIRE_AFTER_DAYS -> ResearchFreshness.EXPIRED
            ageDays != null && ageDays > WARNING_AFTER_DAYS -> ResearchFreshness.WARNING
            else -> ResearchFreshness.FRESH
        }
        return ResearchBundleIntegrityReport(
            isValid = false,
            sha256 = sha256,
            byteSize = byteSize,
            bundleVersion = bundle?.bundleVersion.orEmpty(),
            violations = violations,
            warnings = emptyList(),
            freshness = freshness,
            ageDays = ageDays,
            generatedAtUtc = generated,
            status = ResearchAdmissionState.BUNDLE_INVALID,
            statusLabel = ResearchAdmissionState.BUNDLE_INVALID.label,
            freshnessLabel = freshness.label,
            taskRawPassCount = bundle?.taskRawPassCount ?: 0,
            taskFailCount = bundle?.taskFailCount ?: 0,
            taskInsufficientEvidenceCount = bundle?.taskInsufficientEvidenceCount ?: 0,
            taskRawPassNames = bundle?.tasks
                ?.filter { it.decision.equals("PASS", ignoreCase = true) }
                ?.map { it.task }
                .orEmpty(),
            modelAdmittedCount = bundle?.modelAdmittedCount ?: 0,
            strategyDecision = bundle?.strategyDecision.orEmpty(),
            signalsEnabled = bundle?.signalsEnabled ?: false,
            autoTradingEnabled = bundle?.autoTradingEnabled ?: false,
            canEmitSignalReference = false,
            provenanceComplete = false,
            pipelineRebuildAvailable = false,
            provenanceText = "BUNDLE_INVALID：快照缺失、损坏或校验失败，仅停用研究参考，不影响本地 S1+",
        )
    }

    fun parseUtcMillis(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // Require an explicit timezone designator: naive local timestamps are rejected.
        if (!TZ_SUFFIX_REGEX.containsMatchIn(text)) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
    }

    fun ageDays(nowMillis: Long, generatedAtMillis: Long): Long =
        kotlin.math.max(0L, (nowMillis - generatedAtMillis) / DAY_MILLIS)

    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")
    private val TZ_SUFFIX_REGEX = Regex("(Z|[+-]\\d{2}:?\\d{2})$")
}
