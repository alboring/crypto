package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.StructuredRiskAudit
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

sealed interface DeepSeekCallResult {
    data class Success(
        val text: String,
        val audit: StructuredRiskAudit? = null,
    ) : DeepSeekCallResult

    data class Failure(val message: String) : DeepSeekCallResult
}

/** Direct OpenAI-compatible DeepSeek client. All request and response JSON uses org.json. */
class DeepSeekRepository(
    private val okHttpClient: OkHttpClient,
) {
    suspend fun audit(
        baseUrl: String,
        apiKey: String,
        model: String,
        discipline: String,
        snapshot: DeepSeekAuditSnapshot,
    ): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = buildSystemPrompt(discipline),
        userPrompt = snapshot.toUserPrompt(),
        maxTokens = 900,
        requireContent = true,
        structuredAudit = true,
    )

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = null,
        userPrompt = "请仅回复：连接成功",
        maxTokens = 128,
        requireContent = false,
        structuredAudit = false,
    )

    /**
     * Read-only research audit. The snapshot is a frozen research artifact; the
     * model may only interpret it, detect conflicts and propose hypotheses.
     */
    suspend fun researchAudit(
        baseUrl: String,
        apiKey: String,
        model: String,
        discipline: String,
        snapshotJson: String,
    ): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = buildResearchSystemPrompt(discipline),
        userPrompt = snapshotJson,
        maxTokens = 900,
        requireContent = true,
        structuredAudit = true,
    )

    private suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String?,
        userPrompt: String,
        maxTokens: Int,
        requireContent: Boolean,
        structuredAudit: Boolean,
    ): DeepSeekCallResult = withContext(Dispatchers.IO) {
        val normalizedKey = SettingsSanitizer.normalizeDeepSeekApiKey(apiKey)
        if (normalizedKey.isBlank()) return@withContext DeepSeekCallResult.Failure("请先填写 API Key")
        if (!SettingsSanitizer.isValidDeepSeekBaseUrl(baseUrl)) {
            return@withContext DeepSeekCallResult.Failure("DeepSeek Base URL 无效，请使用 HTTPS 地址")
        }
        val safeModel = SettingsSanitizer.normalizeDeepSeekModel(model)
        val base = SettingsSanitizer.normalizeDeepSeekBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: return@withContext DeepSeekCallResult.Failure("DeepSeek Base URL 无效，请使用 HTTPS 地址")
        val endpoint = base.newBuilder()
            .addPathSegments("chat/completions")
            .build()

        val messages = JSONArray()
        if (systemPrompt != null) {
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))
        val requestJson = JSONObject()
            .put("model", safeModel)
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            .put("stream", false)
        if (structuredAudit) {
            requestJson.put("response_format", JSONObject().put("type", "json_object"))
        }
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $normalizedKey")
            .header("Accept", "application/json")
            .post(requestJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                val responseText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = runCatching {
                        JSONObject(responseText).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                        .replace(normalizedKey, "[已隐藏]")
                        .replace(Regex("[\\r\\n]+"), " ")
                        .take(MAX_ERROR_LENGTH)
                    val message = if (detail.isBlank()) "HTTP ${response.code}" else "HTTP ${response.code}：$detail"
                    return@withContext DeepSeekCallResult.Failure(message)
                }
                val content = runCatching {
                    JSONObject(responseText)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        ?.trim()
                        .orEmpty()
                }.getOrElse { "" }
                if (requireContent && content.isBlank()) {
                    return@withContext DeepSeekCallResult.Failure("AI 返回内容为空，请重试")
                }
                if (!structuredAudit) return@withContext DeepSeekCallResult.Success(content)

                val audit = parseStructuredAudit(content)
                    ?: return@withContext DeepSeekCallResult.Failure("AI 返回的 JSON 格式异常，请重新诊断")
                DeepSeekCallResult.Success(
                    text = audit.disciplineCheck,
                    audit = audit,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            DeepSeekCallResult.Failure("网络请求失败：${e.message.orEmpty().take(MAX_ERROR_LENGTH)}")
        } catch (e: Exception) {
            DeepSeekCallResult.Failure("请求处理失败：${e.message.orEmpty().take(MAX_ERROR_LENGTH)}")
        }
    }

    private fun parseStructuredAudit(raw: String): StructuredRiskAudit? = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = JSONObject(raw.substring(start, end + 1))
        val discipline = json.safeString("discipline_check")
        val counterEvidence = json.safeString("counter_evidence")
        if (discipline.isBlank() || counterEvidence.isBlank()) return null

        val suggestions = parseSuggestedTiers(json.optJSONArray("suggested_tiers"))
        StructuredRiskAudit(
            disciplineCheck = discipline.take(MAX_FIELD_LENGTH),
            counterEvidence = counterEvidence.take(MAX_FIELD_LENGTH),
            suggestedTiers = suggestions,
        )
    }.getOrNull()

    private fun parseSuggestedTiers(array: JSONArray?): List<AiSuggestedTier> {
        if (array == null || array.length() !in 2..6) return emptyList()
        val tiers = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: return emptyList()
                val discount = item.optDouble("discount", Double.NaN)
                val weight = item.optDouble("weight", Double.NaN)
                if (!discount.isFinite() || discount !in -80.0..95.0 ||
                    !weight.isFinite() || weight <= 0.0 || weight > 1_000.0
                ) return emptyList()
                add(AiSuggestedTier(discount = discount, weight = weight))
            }
        }
        return tiers.takeIf { it.size == array.length() && it.sumOf(AiSuggestedTier::weight).isFinite() }
            .orEmpty()
    }

    private fun JSONObject.safeString(key: String): String = optString(key, "")
        .takeUnless { it == "null" }
        .orEmpty()
        .trim()

    private fun buildResearchSystemPrompt(discipline: String): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        if (discipline.isNotBlank()) {
            appendLine(discipline.trim())
        } else {
            appendLine("（用户未填写交易纪律，按保守原则解释。）")
        }
        appendLine()
        appendLine("【角色：只读研究审计】")
        appendLine("你正在审计一份 CryptoRadar 2.0 研究快照。")
        appendLine("允许：读取快照、解释指标含义、检查数据异常与逻辑冲突、总结历史表现、提出待研究假设。")
        appendLine("禁止：给出下单建议、修改预测结果、修改用户仓位与持仓成本、")
        appendLine("修改模型权重与阈值与策略配置、把未准入模型描述为可用买入信号。")
        appendLine("快照中的模型全部未通过准入，你的任务是指出证据缺口，而不是给出交易指令。")
        appendLine()
        appendLine("请严格输出 JSON：")
        appendLine("""{"discipline_check":"...","counter_evidence":"..."}""")
    }

    private fun buildSystemPrompt(discipline: String): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        appendLine(discipline.trim().ifBlank { "用户尚未设置个性交易纪律；仍须遵守以下风控规则。" })
        appendLine("用户个人纪律是所有交易建议的最高优先级约束。任何与其冲突的安排都必须明确裁决为‘否决’，不得弱化、改写或绕过纪律。")
        appendLine("应用硬边界不可覆盖：只允许 1x 纯现货，不得建议杠杆、合约、借贷或自动下单。")
        appendLine("你是 CryptoRadar 的冷酷量化风控官。只能依据用户消息中的实时 JSON 快照审计，不得编造数据或修改系统量化得分。")
        appendLine("仅评估 1x 纯现货的左侧分批计划，也不要输出免责声明套话。")
        appendLine("必须只输出一个有效 JSON 对象，不要 Markdown 或代码围栏，字段固定为：")
        appendLine("{\"discipline_check\":\"明确写出通过或否决及原因\",\"counter_evidence\":\"指出最可能失灵的因子、结构背离或风险盲区\",\"suggested_tiers\":[{\"discount\":0.0,\"weight\":15.0}]}")
        appendLine("suggested_tiers 可以为空数组；若给出建议，discount 是相对 P0 的百分比（正数低于 P0，负数高于 P0），weight 是相对仓位权重，需给出 2 至 6 档。所有判断应简洁、明确。")
    }

    companion object {
        private const val MAX_ERROR_LENGTH = 180
        private const val MAX_FIELD_LENGTH = 1_000
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
