package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.PortfolioAiOpinion
import com.cryptoradar.app.domain.model.StructuredRiskAudit
import com.cryptoradar.app.domain.engine.PortfolioAiContractParser
import com.cryptoradar.app.domain.engine.AiTierSetValidator
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface DeepSeekCallResult {
    data class Success(
        val text: String,
        val audit: StructuredRiskAudit? = null,
        /** Optional R1 reasoning summary (read-only, truncated and sanitized). */
        val reasoningSummary: String? = null,
        /** App 2.3: strictly parsed portfolio risk explanation (read-only, never modifies outputs). */
        val portfolioOpinion: PortfolioAiOpinion? = null,
    ) : DeepSeekCallResult

    data class Failure(val message: String) : DeepSeekCallResult
}

/**
 * Direct OpenAI-compatible DeepSeek client. All request and response JSON uses org.json.
 *
 * The injected client must be built by [com.cryptoradar.app.data.remote.NetworkModule.createDeepSeekOkHttpClient]:
 * it shares the process connection pool but carries neither the debug BODY logger nor the
 * automatic retry interceptor.
 */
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
        systemPrompt = buildSystemPrompt(discipline, snapshot.mode),
        userPrompt = snapshot.toUserPrompt(),
        maxTokens = if (isReasonerModel(model)) REASONER_MAX_TOKENS else CHAT_MAX_TOKENS,
        requireContent = true,
        structuredAudit = true,
        allowSuggestedTiers = snapshot.mode == AiScoreMode.TOP,
    )

    /**
     * Read-only research audit. The snapshot is a frozen research artifact; the
     * model may only interpret it, detect conflicts and propose hypotheses.
     *
     * [admissionFacts] carries the actual admission state of the research bundle
     * so the prompt never claims that models are unadmitted when they are not.
     */
    suspend fun researchAudit(
        baseUrl: String,
        apiKey: String,
        model: String,
        discipline: String,
        snapshotJson: String,
        admissionFacts: String = "",
        /** App 1.8: the coin and the period this audit is about. */
        auditTarget: String = "",
    ): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = buildResearchSystemPrompt(discipline, admissionFacts, auditTarget),
        userPrompt = snapshotJson,
        maxTokens = if (isReasonerModel(model)) REASONER_MAX_TOKENS else CHAT_MAX_TOKENS,
        requireContent = true,
        structuredAudit = true,
        allowSuggestedTiers = false,
    )

    /**
     * Read-only review of the app's own live drift snapshots. It never suggests
     * orders and never changes any state; no tier suggestions are accepted.
     */
    suspend fun driftReview(
        baseUrl: String,
        apiKey: String,
        model: String,
        discipline: String,
        reviewJson: String,
        /** App 1.8: the coin this review is about (empty = all coins). */
        reviewTarget: String = "",
    ): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = buildDriftReviewSystemPrompt(discipline, reviewTarget),
        userPrompt = reviewJson,
        maxTokens = if (isReasonerModel(model)) REASONER_MAX_TOKENS else CHAT_MAX_TOKENS,
        requireContent = true,
        structuredAudit = true,
        allowSuggestedTiers = false,
    )

    /**
     * App 2.3 user-triggered portfolio explanation. Only called after explicit
     * consent and a confirmed summary preview; never called by scans or workers.
     */
    suspend fun portfolioOpinion(
        baseUrl: String,
        apiKey: String,
        model: String,
        discipline: String,
        snapshotJson: String,
    ): DeepSeekCallResult = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        systemPrompt = buildPortfolioOpinionSystemPrompt(discipline),
        userPrompt = snapshotJson,
        maxTokens = if (isReasonerModel(model)) REASONER_MAX_TOKENS else CHAT_MAX_TOKENS,
        requireContent = true,
        structuredAudit = true,
        allowSuggestedTiers = false,
        portfolioOpinion = true,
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
        allowSuggestedTiers: Boolean = true,
        portfolioOpinion: Boolean = false,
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

        val requestJson = buildRequestBody(
            model = safeModel,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = maxTokens,
            structuredAudit = structuredAudit,
        )

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $normalizedKey")
            .header("Accept", "application/json")
            .post(requestJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = okHttpClient.newCall(request)
        try {
            // Asynchronous OkHttp call bridged into a cancellable suspension: cancelling the
            // audit (ViewModel cleared, screen left) now really aborts the socket instead of
            // leaving a paid request running for the full 45 s read timeout.
            val response = suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            if (continuation.isActive) {
                                continuation.resume(response)
                            } else {
                                response.close()
                            }
                        }
                    },
                )
            }
            response.use { httpResponse ->
                val responseText = httpResponse.body?.string().orEmpty()
                if (!httpResponse.isSuccessful) {
                    val detail = runCatching {
                        JSONObject(responseText).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                        .replace(normalizedKey, "[已隐藏]")
                        .replace(Regex("[\\r\\n]+"), " ")
                        .take(MAX_ERROR_LENGTH)
                    val message = if (detail.isBlank()) "HTTP ${httpResponse.code}" else "HTTP ${httpResponse.code}：$detail"
                    return@withContext DeepSeekCallResult.Failure(message)
                }
                val message = runCatching {
                    JSONObject(responseText)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                }.getOrNull()
                val content = message?.optString("content")?.trim().orEmpty()
                val reasoning = message?.optString("reasoning_content")?.trim().orEmpty()
                if (requireContent && content.isBlank()) {
                    val hint = if (reasoning.isNotBlank()) {
                        "（模型仅返回了思考内容，未给出结论）"
                    } else {
                        ""
                    }
                    return@withContext DeepSeekCallResult.Failure("AI 返回内容为空，请重试$hint")
                }
                val reasoningSummary = extractReasoningSummary(safeModel, reasoning, normalizedKey)
                if (!structuredAudit) {
                    return@withContext DeepSeekCallResult.Success(content, reasoningSummary = reasoningSummary)
                }

                if (portfolioOpinion) {
                    val opinion = PortfolioAiContractParser.parse(content)
                        ?: return@withContext DeepSeekCallResult.Failure("AI 返回的组合意见格式无效，请重试")
                    return@withContext DeepSeekCallResult.Success(
                        text = opinion.overallAssessment,
                        portfolioOpinion = opinion,
                        reasoningSummary = reasoningSummary,
                    )
                }
                val audit = parseStructuredAudit(content, allowSuggestedTiers)
                    ?: return@withContext DeepSeekCallResult.Failure("AI 返回的 JSON 格式异常，请重新诊断")
                DeepSeekCallResult.Success(
                    text = audit.disciplineCheck,
                    audit = audit,
                    reasoningSummary = reasoningSummary,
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

    /**
     * Builds the chat-completions request body.
     *
     * Extracted as a pure function so the request contract (token budget and
     * the response_format policy) can be asserted without a network call.
     * The reasoner route never receives `response_format = json_object`
     * because that field conflicts with the reasoning chain on some
     * deployments; the reply is parsed with the brace extraction instead.
     */
    internal fun buildRequestBody(
        model: String,
        systemPrompt: String?,
        userPrompt: String,
        maxTokens: Int,
        structuredAudit: Boolean,
    ): JSONObject {
        val messages = JSONArray()
        if (systemPrompt != null) {
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))
        val requestJson = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            .put("stream", false)
        if (structuredAudit && !isReasonerModel(model)) {
            requestJson.put("response_format", JSONObject().put("type", "json_object"))
        }
        return requestJson
    }

    /**
     * Optional R1 reasoning summary: only on the reasoner route, truncated,
     * flattened and scrubbed of the API key.
     */
    internal fun extractReasoningSummary(model: String, reasoning: String, apiKey: String): String? {
        if (!isReasonerModel(model) || reasoning.isBlank()) return null
        // App 1.1: keep the natural paragraph breaks so the folded reasoning stays
        // readable; only runs of blank lines are collapsed and the key is scrubbed.
        val normalized = reasoning
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
        return truncateAtLineBreak(normalized, MAX_REASONING_LENGTH).replace(apiKey, "[已隐藏]")
    }

    /** Truncates on a line boundary so a sentence is never cut in half. */
    internal fun truncateAtLineBreak(text: String, limit: Int): String {
        if (text.length <= limit) return text
        if (limit <= 1) return "…"
        // Reserve one character for the ellipsis so the result never exceeds `limit`.
        val cut = text.take(limit - 1)
        val lastBreak = cut.lastIndexOf('\n')
        val head = if (lastBreak > limit / 2) cut.take(lastBreak) else cut
        return head.trimEnd() + "…"
    }

    /** Robust JSON extraction: the first brace to the last brace, fences tolerated. */
    internal fun parseStructuredAudit(raw: String, allowSuggestedTiers: Boolean): StructuredRiskAudit? = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = JSONObject(raw.substring(start, end + 1))
        val discipline = json.safeString("discipline_check")
        val counterEvidence = json.safeString("counter_evidence")
        if (discipline.isBlank() || counterEvidence.isBlank()) return null

        val suggestions = if (allowSuggestedTiers) parseSuggestedTiers(json.optJSONArray("suggested_tiers")) else emptyList()
        StructuredRiskAudit(
            disciplineCheck = truncateAtLineBreak(discipline, MAX_FIELD_LENGTH),
            counterEvidence = truncateAtLineBreak(counterEvidence, MAX_FIELD_LENGTH),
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
                if (!discount.isFinite() || discount !in -80.0..0.0 ||
                    !weight.isFinite() || weight <= 0.0 || weight > 1_000.0
                ) return emptyList()
                add(AiSuggestedTier(discount = discount, weight = weight))
            }
        }
        return tiers.takeIf {
            it.size == array.length() && AiTierSetValidator.isValidDistribution(it)
        }
            .orEmpty()
    }

    private fun JSONObject.safeString(key: String): String = optString(key, "")
        .takeUnless { it == "null" }
        .orEmpty()
        .trim()

    /**
     * App 1.5: the payload is written in research identifiers (bear_high,
     * score>=50, n_eff, hold_risk_context). The prompt ships the Chinese
     * wording and forbids identifiers in the answer; the app sanitizes the
     * answer as a safety net, but the model should not need it.
     */
    private fun appendVocabulary(builder: StringBuilder) {
        builder.appendLine("【术语对照：输出里只准用中文说法】")
        builder.appendLine("市场状态：bear_high=熊市高波动、bear_normal=熊市常态、bear_low=熊市低波动、")
        builder.appendLine("bull_high=牛市高波动、bull_normal=牛市常态、bull_low=牛市低波动、")
        builder.appendLine("range_high=震荡高位、range_normal=震荡中位、range_low=震荡低位。")
        builder.appendLine("分数段：score<50=底部评分低于 50 分、score 50-74=底部评分 50 到 74 分、")
        builder.appendLine("score>=75=底部评分 75 分及以上、score>=50=底部评分 50 分及以上、ALL=该状态全部样本。")
        builder.appendLine("内部字段一律翻成中文：hold_risk_context=持仓上下文、research_context=研究上下文、")
        builder.appendLine("drift=漂移、n_eff=独立事件数、EMA20/EMA60=20 日均线/60 日均线、")
        builder.appendLine("S1+=趋势控波参考上限（波动率上限只压不扩，3σ尾部刹车只禁加仓不清仓）、P0=首档价格、Room=本机记录、regime=市场状态。")
        builder.appendLine("硬性要求：输出中不得出现任何下划线标识符、JSON 字段名、英文代码或英文缩写；")
        builder.appendLine("权限口径（App 2.2）：task_raw_pass_count>0 仅表示单任务原始门禁通过（如 ETH_7_top_risk），\u4e0d代表整体策略准入；")
        builder.appendLine("model_admitted_count=0 或 signals_enabled=false 时绝对不得表述为“模型已准入/可以买入”，只能表述为研究观察。")
        builder.appendLine("引用数据时必须写明其数据时间 timestamp（data_timestamp_ms 或 generated_at_utc）；数据质量降级/缺失时不得假定为真实中性值。")
        builder.appendLine("不得臆造行情、样本或反证；不得建议合约、杠杆、借贷、做空或自动交易。")
        builder.appendLine("概率一律写成百分比（例如 62.9%），不要写 0.629。")
    }

    /**
     * Read-only research audit prompt. [admissionFacts] carries the real admission
     * state from the research bundle; the prompt never asserts that every model
     * is unadmitted.
     */
    internal fun buildResearchSystemPrompt(
        discipline: String,
        admissionFacts: String,
        auditTarget: String = "",
    ): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        if (discipline.isNotBlank()) {
            appendLine(discipline.trim())
        } else {
            appendLine("（用户未填写交易纪律，按默认的现货分批纪律评估，不要因为缺这段文本就只给空泛提醒。）")
        }
        appendLine()
        appendLine("【角色：只读研究审计】")
        appendLine("你正在审计一份 CryptoRadar 2.0 研究快照。")
        appendLine("允许：读取快照、解释指标含义、检查数据异常与逻辑冲突、总结历史表现、给出可执行的观察结论、提出待研究假设。")
        appendLine("禁止：给出下单建议、修改预测结果、修改用户仓位与持仓成本、")
        appendLine("修改模型权重与阈值与策略配置、把未准入模型描述为可用买入信号。")
        appendLine("用户消息中的 trend_vol_position_cap 是「已持仓资产的趋势控波参考仓位上限」（不是买入信号）；")
        appendLine("若同时存在 hold_risk_context（用户自填的实际持仓），请把「实际持仓 vs 参考上限 vs 个人交易纪律」三者比对并直接指出偏离。")
        if (admissionFacts.isNotBlank()) {
            appendLine()
            appendLine("【当前研究准入事实】")
            appendLine(admissionFacts.trim())
            appendLine("请按此事实陈述，不得笼统声称「全部模型未通过准入」；")
            appendLine("底部方向若仍无准入模型，不得输出任何主动买入建议。")
        }
        appendLine()
        appendVocabulary(this)
        if (auditTarget.isNotBlank()) {
            appendLine()
            appendLine("【本次审计对象】")
            appendLine(auditTarget.trim())
            appendLine("只审计上面这个币种、这个周期下的状态：先给它的判断，再谈别的。")
            appendLine("快照里的其他币种只能作为对照，不许作为主结论；不要平均化、不要轮流点评。")
        }
        appendLine()
        appendLine("【写法：给结论，不要免责套话】")
        appendLine("1. 第一句就给可执行的结论，不要用免责说明开场。界面已常驻「研究观察状态」横幅，")
        appendLine("   输出里不要重复「本系统未准入 / 不能作为投资依据 / 仅供参考」这类免责话。")
        appendLine("2. 能给数字就给数字：参考上限、当前仓位、条件概率与 n_eff 正是让人能照着核对的东西，直接写进结论。")
        appendLine("3. 限定条件最多一句，并且只在确实构成限制时才写；不要每条结论都挂一个「仅供参考」。")
        appendLine("4. 不要复述快照里的原始表格数字，只讲冲突在哪、盲区是什么、结论是什么。")
        appendLine("5. 免责声明最多出现一次，放在最后一条；不要在每个字段里重复同一句。")
        appendLine("discipline_check：第一行是结论，格式为「通过：」「谨慎：」或「否决：」加不超过 25 字的核心原因；")
        appendLine("换行后最多跟 2 条短句说明，每条以 \"- \" 开头且不超过 35 字，")
        appendLine("例如「按你设定的分批纪律，第 2 档先别执行：仓位已超参考上限 18%」。")
        appendLine("counter_evidence：2 到 3 条短要点，用换行加 \"- \" 分隔，每条不超过 40 字，只写真实存在的反面证据；")
        appendLine("确实没有反面证据时，就写一条「当前没有发现反证：条件概率与参考上限都没有明显冲突」。")
        appendLine("counter_evidence 必须结合当前 regime 条件概率与漂移状态交叉核验：只有它们确实构成反证时才写；")
        appendLine("上涨 regime 或样本不足确实构成限制时提一句即可，不要每条都加。")
        appendLine()
        appendLine("请严格输出 JSON：")
        appendLine("{\"discipline_check\":\"...\",\"counter_evidence\":\"...\"}")
        appendLine("discipline_check 必须以「通过：」「谨慎：」或「否决：」开头；counter_evidence 写人话，不要出现字段名或 JSON。")
    }

    /**
     * Mode-aware wind-control prompt.
     *
     * BOTTOM (left-side entry): the bottom direction has **0** admitted models, so
     * the audit may only check the discipline compliance and the risk blind
     * spots of the user's own plan; no active buy advice, no suggested tiers.
     * TOP (right-side distribution): assess the take-profit / de-risk plan and
     * the holding risk; conservative reduction tiers are allowed.
     */
    internal fun buildSystemPrompt(discipline: String, mode: AiScoreMode): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        appendLine(discipline.trim().ifBlank { "用户尚未设置个性交易纪律；仍须遵守以下风控规则。" })
        appendLine("用户个人纪律是所有交易建议的最高优先级约束。任何与其冲突的安排都必须明确裁决为'否决'，不得弱化、改写或绕过纪律。")
        appendLine("应用硬边界不可覆盖：只允许 1x 纯现货，不得建议杠杆、合约、借贷或自动下单。")
        appendLine("你是 CryptoRadar 的冷酷量化风控官。只能依据用户消息中的实时 JSON 快照审计，不得编造数据或修改系统量化得分。")
        appendLine("用户消息中的 trend_vol_position_cap 是「已持仓资产的趋势控波参考仓位上限」，不是买入信号，也不得被当作入场依据。")
        appendLine("若同时存在 hold_risk_context（用户自填的实际持仓比例与均价），请把「实际持仓 vs 参考上限 vs 个人交易纪律」三者比对并明确指出偏离。")
        if (mode == AiScoreMode.BOTTOM) {
            appendLine("【本次审计范围：底部（左侧分批建仓）】")
            appendLine("研究准入事实：当前底部方向 0 个模型通过研究准入（唯一通过准入的是顶部风险任务）。")
            appendLine("因此你只评估用户自行设定的左侧分批计划的纪律合规性、风险盲区与结构背离。")
            appendLine("可以直接指出「第几档现在不该执行」「当前仓位是否已超参考上限」「这一档的条件概率是否够支撑」")
            appendLine("——这是对用户既定计划执行纪律的评估，不是新的买入建议。")
            appendLine("禁止输出任何主动买入建议；禁止把四维分或任何评分描述为可用买入信号。")
            appendLine("suggested_tiers 必须为空数组；压力测试与档位说明写在 counter_evidence 内，直接给结论，不要加标签。")
        } else {
            appendLine("【本次审计范围：顶部（右侧分批止盈 / 风险减仓）】")
            appendLine("评估右侧分批止盈与风险减仓计划，以及继续持有带来的风险暴露。")
            appendLine("允许在 suggested_tiers 中给出保守的减仓档位参考。")
            appendLine("所有减仓折扣必须为 0 到 -80 之间，按从 0 到更负的顺序递减；正数会低于 P0，不得给出。")
            appendLine("仍然禁止：给出加仓或买入建议、建议杠杆、合约、借贷或自动下单。")
        }
        appendVocabulary(this)
        appendLine("【写法：给结论，不要免责套话】")
        appendLine("1. 第一句就给可执行的结论，不要用免责说明开场。界面已常驻「研究观察状态」横幅，")
        appendLine("   输出里不要重复「本系统未准入 / 不能作为投资依据 / 仅供参考」这类免责话。")
        appendLine("2. 能给数字就给数字：趋势控波参考上限、当前仓位、条件概率与独立事件数正是让人能照着核对的东西，直接写进结论。")
        appendLine("3. 限定条件最多一句，并且只在确实构成限制时才写；不要每条结论都挂一个「仅供参考」。")
        appendLine("4. 不要复述屏幕已有的价格、RSI、Mayer、评分；也不要复述纪律原文。")
        appendLine("5. 免责声明最多出现一次，放在最后一条；不要在每个字段里重复同一句。")
        appendLine("6. 「谨慎」不是默认档位：计划与数据都没问题时直接给「通过」，把力气花在指出真实偏差上。")
        appendLine("discipline_check：第一行必须是结论，格式为「通过：」「谨慎：」或「否决：」加不超过 25 字的核心原因；")
        appendLine("换行后最多再跟 2 条短句说明，每条以 \"- \" 开头且不超过 35 字，例如「当前仓位已超 S1+ 参考上限 18%，别再加仓」。")
        appendLine("counter_evidence：严格输出 2 到 3 条短要点，用换行加 \"- \" 分隔，每条不超过 40 字，只写最致命的反面证据")
        appendLine("（例如 Regime 历史胜率偏低、漂移已降级、插针接飞刀风险、纪律与计划冲突）；禁止写长段套话或复述纪律原文；")
        appendLine("确实没有反面证据时，就写一条「当前没有发现反证：条件概率与参考上限都没有明显冲突」。")
        appendLine("必须只输出一个有效 JSON 对象，不要 Markdown 或代码围栏，字段固定为：")
        appendLine("{\"discipline_check\":\"...\",\"counter_evidence\":\"...\",\"suggested_tiers\":[{\"discount\":0.0,\"weight\":15.0}]}")
        appendLine("suggested_tiers 可以为空数组；若给出建议，discount 是相对 P0 的百分比（正数低于 P0，负数高于 P0），weight 是相对仓位权重，需给出 2 至 6 档。")
    }

    /** Read-only review of the app's own live drift snapshots (A-06.2). */
    internal fun buildDriftReviewSystemPrompt(
        discipline: String,
        reviewTarget: String = "",
    ): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        appendLine(discipline.trim().ifBlank { "用户未填写交易纪律，按保守原则解释。" })
        appendLine()
        appendLine("【角色：只读实盘漂移复盘】")
        appendLine("你收到的是 App 自身 Room 信号快照与漂移监控状态（期望值来自研究条件概率表）。")
        appendLine("允许：解释漂移状态、指出哪一档 regime 下四维分的历史有效性更弱、指出样本量与口径问题、提出待观察假设。")
        appendLine("禁止：给出买入或卖出建议、修改预测、修改仓位与持仓成本、修改模型权重与阈值与策略配置。")
        appendLine("当样本不足（少于 8 个已结算样本）或处于上涨 regime 时，提一句四维分在该条件下的历史有效性较弱即可。")
        appendLine()
        if (reviewTarget.isNotBlank()) {
            appendLine()
            appendLine("【本次复盘对象】")
            appendLine(reviewTarget.trim() + "（只复盘这个币种的实盘漂移快照）")
        }
        appendVocabulary(this)
        appendLine("【写法：先给结论，再给要盯的动作】")
        appendLine("1. 第一句给结论（不超过 25 字），例如「7 日实测低于期望，先别信 30 日漂移」。")
        appendLine("2. 再给 2 到 3 条短要点，每条以 \"- \" 开头且不超过 40 字，写「该盯什么、什么时候该收紧」，不要只写风险。")
        appendLine("3. 限定条件只提一次；不要在每条要点后面都挂一句「仅供参考」。")
        appendLine("4. 不要复述快照里的原始数字表格，也不要重复免责话；只讲漂移意味着什么、该盯住什么、哪里有盲区。")
        appendLine()
        appendLine("请严格输出 JSON：")
        appendLine("{\"discipline_check\":\"...\",\"counter_evidence\":\"...\"}")
    }

    /** App 2.3 read-only portfolio explanation contract. */
    internal fun buildPortfolioOpinionSystemPrompt(discipline: String): String = buildString {
        appendLine("【最高优先级：用户个人交易纪律】")
        appendLine(discipline.trim().ifBlank { "用户未填写交易纪律，按保守原则解释。" })
        appendLine()
        appendLine("【角色：只读组合风险解释器】")
        appendLine("你收到的是用户主动授权发送的组合资产摘要：币种、数量、估值金额、权重、参考权重、风险动作、数据时间。")
        appendLine("允许：总结集中度、解释实际仓位与参考仓位的差异、指出风险与反证、说明数据限制、给出观察性意见与置信度。")
        appendLine("禁止：修改评分、S1+ 参数、目标权重、风险预算或刹车状态；禁止编造余额、价格或证据字段；")
        appendLine("禁止把未知/未估值资产当作零；禁止输出自动交易动作、下单指令、杠杆/合约/借贷/做空建议；")
        appendLine("数据陈旧(stale=true)、未估值(unpriced_asset_count>0)或风险状态为 DATA_HOLD 时，不得给出确定性加仓意见，只能说明数据限制与观察项。")
        appendLine("所有意见必须绑定快照时间 snapshot_time_ms，不得把旧数据描述为实时。")
        appendLine("snapshot 中没有任何账户 UID、API Key、Secret、Passphrase 或订单 ID；不要索要这些信息，也不要臆造。")
        appendLine()
        appendLine("请严格输出一个 JSON 对象，不要 Markdown 或代码围栏，字段必须全部存在：")
        appendLine("{\"overall_assessment\":\"不超过120字的总体判断\",")
        appendLine(" \"top_risks\":[{\"claim\":\"风险点\",\"evidence_fields\":[\"snapshot字段名或资产符号\"],\"severity\":\"高/中/低\",\"reasoning\":\"依据\",\"what_would_change_this_view\":\"什么变化会改变判断\"}],")
        appendLine(" \"allocation_observations\":[\"配置观察\"],")
        appendLine(" \"system_constraints\":[\"系统约束，如仅现货、只读、不自动调仓\"],")
        appendLine(" \"counter_evidence\":[\"反证\"],")
        appendLine(" \"data_limitations\":[\"数据限制\"],")
        appendLine(" \"confidence\":\"高/中/低\",")
        appendLine(" \"as_of\":\"快照时间或 ISO 时间\"}")
        appendLine("top_risks 最多 3 条；每条必须同时包含 claim、evidence_fields（非空数组）、severity、reasoning、what_would_change_this_view。")
        appendLine("数组字段不能缺失，不能为 null；没有反证时也要写出一条基于数据的说明。")
    }

    companion object {
        private const val MAX_ERROR_LENGTH = 180
        private const val MAX_FIELD_LENGTH = 2_000
        private const val MAX_REASONING_LENGTH = 600
        internal const val CHAT_MAX_TOKENS = 900

        /**
         * deepseek-reasoner spends tokens on the reasoning chain, so the output
         * budget must be much larger than the chat model budget.
         *
         * The audit spec asks for at least 3072 tokens on the R1 route; 4096 keeps
         * headroom for the reasoning chain plus the JSON verdict, so the budget
         * stays at 4096 instead of being lowered.
         */
        internal const val REASONER_MAX_TOKENS = 4096
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun isReasonerModel(model: String): Boolean =
            model.trim().lowercase(java.util.Locale.US).contains("reasoner")
    }
}
