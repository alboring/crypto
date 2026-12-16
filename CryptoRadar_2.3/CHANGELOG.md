# CryptoRadar App 2.3 变更记录（只读账户资产终端 + 组合风险分析）

- 版本：`versionName = 2.3` / `versionCode = 20`；签名沿用 `cryptoradar-release.jks`（v2+v3，证书 SHA-256 `902dc47d…eaebc4dd`，可覆盖 2.1/2.2）。
- 2.3-A 导航与页面重做：底部固定「总览 / 市场 / 设置」；总览=账户资产头部+组合风险摘要+资产配置列表+AI 组合意见+仅异常时异常区；市场仅观察列表，详情含四维/图表/S1+/计算器/单币 AI；设置一级仅 6 个入口（交易所账户、AI 分析、风险偏好、通知与巡检、数据与诊断、关于），历史与研究降为二级；文案短、准、低重复。
- 2.3-B 只读安全：`ExchangeAdapter` 仅 6 个读方法；`OkxReadOnlyGuard` 静态 host+GET 路径白名单；`OkxRequestSigner`（UTC 毫秒、HMAC-SHA256、query 入签名、WS login）；`OkxPrivateRestClient` 无 POST/PUT/DELETE/RequestBody、无 BODY 日志/重试；Keystore AES-256-GCM + 独立 `cryptoradar_credentials` DataStore 仅存密文（版本+IV+密文），断开并删除凭据；严格只读 `perm` 校验（trade/withdraw/transfer/缺失即拒绝）。
- 2.3-C 账户同步：`public/time` 时钟校准；交易+资金余额 REST 全量；私有 WS 登录/订阅 `account`，事件 1.5s 去抖触发 REST 全量校准；断线先 REST 再重连（5s 起退避至 60s）；前台轮询 30s、后台暂停；30s 延迟/2min 陈旧；AUTH/RATE_LIMITED/网络失败与资金账户部分失败语义保留旧快照且不置零；断开清空实时状态。
- 2.3-D 估值与风险：`AccountValuationEngine` 同币去重、稳定币按市场价（无报价 UNPRICED 不假设 $1）、价格 45s 陈旧/未来/非法保留数量标 UNPRICED、未估值项数不冒充完整净值；`AccountRiskBridge` 真实/本地逐资产 `actualWeight/value/delta/deltaValue`（不截断）、现金储备、刹车不可加仓、未估值/余额不完整/账户陈旧强制 `DATA_HOLD`、缺失持仓不伪造零；修复 2.2 组合旧建议冲突与超预算截断。
- 2.3-E AI 组合意见：独立 `account_ai_consent` 默认关闭 + 首次告知；仅用户点击「分析组合」并确认摘要后调用；摘要不含凭据/UID/订单号；严格 JSON 契约解析失败整包拒绝；显示模型/生成时间/输入快照时间，旧结论标注；陈旧时禁用；AI 不修改评分/权重/预算/刹车或下单。
- 测试与门禁：单测 251 项全绿（新增签名/白名单/解析/MockWebServer REST/WS/凭据信封/估值/风险桥/AI/Repository 重连/只读静态扫描）；`lintRelease` 0 error；`assembleRelease`/`assembleDebugAndroidTest` 成功；`gradlew` 权限修复为 100755、CI 使用 `bash ./gradlew`；`scripts/verify_release.py` 新增只读边界与密文存储检查。
- 产物（补丁后同 versionCode 20，APK 重建）：2,481,124 字节，SHA-256 `aa2c46228a6e4d3bf2ae12fd7e333058d6512413175dc4f56571c3bbf80a16e0`；内置研究包与 `CryptoRadar_2.3/RELEASE/app_research_bundle.json` 一致（`8cbaab0f…18b00d`）。
- NOT_VERIFIED：真机/模拟器 Keystore 重建与 `connectedDebugAndroidTest`、真实只读 Key 联网 OKX 连接、2.2→2.3 覆盖安装与前后台切换、GitHub Actions 实际运行（本地无设备、未触发远端 Actions）。
- 未改动：四维评分权重/阈值、S1+ 公式、12 小时独立告警冷却、通知逻辑、只读 AI 约束；不提供下单/撤单/转账/提现/借贷/改杠杆/账户设置写操作。

## 补丁（不升版本：仍为 versionName 2.3 / versionCode 20）

- 交易所账户连接页文案澄清：三项输入框属于同一把只读 API Key（API Key 标识 / Secret Key 签名密钥 / Passphrase 创建时自设口令），不是三把 Key；移除“账户别名（可选）”输入框，避免被误认为第四个凭据。
- 增加缺失提示：仅填入 API Key 时提示还需同一把 Key 的 Secret Key / Passphrase；并提示旧 Key 若只剩 API Key 需在 OKX 重新创建仅勾选「读取」的 Key。
- 无逻辑/存储/权限/版本变更；251 单测通过、lintRelease 通过、Release 重建；APK SHA-256 更新为 `aa2c46228a6e4d3bf2ae12fd7e333058d6512413175dc4f56571c3bbf80a16e0`。

## AI v2 专项重构（版本号不变：仍为 versionName 2.3 / versionCode 20）

- 旧 v1 账户 AI 路径已移除：删除旧 `portfolioOpinion` 调用/旧系统提示/旧解析器/旧 `PortfolioOpinionState`；`PortfolioAiContextBuilder` 仅保留动作标签映射。
- 新增本地分析模块：`PortfolioStructureAnalyzer`（最大权重/Top2/Top3/HHI/现金/估值覆盖率/类别）、`AccountDataQualityAnalyzer`（PASS/PARTIAL/HOLD 检查与原因）、`AccountHistoryAnalyzer`（最近/24h±3h/7d±18h，样本不足不趋势，价格/数量/交叉项分解）、`AssetCorrelationAnalyzer`（UTC 对数收益率、30 日、≥20 对齐样本、缺失资产披露、非因果）、`MarketRegimeContextBuilder`（逐资产状态/时间，不用 BTC 替代，陈旧置空）、`PortfolioStressAnalyzer`（-10%/-20%、BTC-10%+其他-5%、高相关≥0.70 组-15%、稳定币脱锚-5%、未估值未知敞口，静态非预测/VaR）、`PortfolioEvidenceRegistry`（`E001...` 白名单与标签/值/单位/时间/来源/口径）。
- 版本化契约：输入 `account_analysis.v2`（模块化 state/time/sample_count，缺失 nullable+状态，禁止归零）；输出 `account_opinion.v2`（`input_snapshot_id`、`overall_status`、≤80 字摘要、1–3 条 `key_findings` 含证据/反证/风险路径/观察与失效条件、`portfolio_readthrough` 五维、`blind_spots`、`data_limitations`、`as_of_ms`）。
- 本地校验：`PortfolioAiContractParserV2` 严格 JSON（拒绝 Markdown/截断/字段缺失/枚举非法/超 3 条/重复 ID）；`PortfolioAiResponseValidator` 校验快照 ID/时间、证据 ID 存在、语义模块匹配、因果/未估值归零/完整净值/全部个人资产/交易动作/仓位比例/压力预测等禁止项、HOLD→DATA_HOLD、样本不足说明、本地置信度下调与 `correctionNotes`；任一失败整包拒绝展示。
- 流程与隔离：用户点击「分析账户」→ 本地构建预览摘要确认 → `confirmAccountAnalysis(previewId)` 校验预览与当前快照一致 → 调用 AI → 本地校验 → 持久化；系统提示无纪律参数，纪律仅在 `user_context` 且声明非系统指令；`reasoningSummary=null`，UI 不展示模型 ID/JSON 字段/内部类名/推理文本。
- 历史与 UI：`cryptoradar_account_history` DataStore（排除备份、720 快照/10 分析上限、15 分钟节流与 0.5% 显著变化提前记录、无凭据/UID/别名/订单号）；总览卡片展示核心判断/状态/最多 3 发现/按需依据/反证/限制/校正/旧快照标注；完整分析按序展示并含与上次分析的新增/缓解/等级变化对比。
- 验证：292 单测全绿；lintRelease 0 error；assembleRelease/assembleDebugAndroidTest 成功；`verify_release.py` 新增 AI v2 边界检查全部 PASS；APK 2,546,660 字节 SHA-256 `13be32ee298abf68b1506b99d6fd99a0013dba20b62457a2f1aca035362108fd`（versionCode 20，v2+v3 签名）。
- NOT_VERIFIED：真实 DeepSeek 返回与人工评估集、真机/模拟器 `connectedDebugAndroidTest`（含新增 `AccountAnalysisHistoryStoreInstrumentedTest`）、真机 UI/ViewModel 交互、GitHub Actions 实际运行。

## AI 账户分析稳定性修复（版本号不变：仍为 versionName 2.3 / versionCode 20）

- 根因 1（账户输入失真）：`fetchSpotQuotesForAssets` 只接受 `{SYMBOL}-USDT` 公共 ticker，而 OKX 没有 `USDT-USDT`，导致账户里的 USDT 现金永远 `UNPRICED`，估值覆盖率下降并让风险桥强制 `DATA_HOLD`，AI 只能输出受限/无结论内容。新增 `buildAccountSpotQuotes`：USDT 作为计价单位始终给 `1 USDT = 1 USDT` 报价（网络失败时也保留），其他稳定币/资产仍只按真实 ticker，不假设 $1。
- 根因 2（提示未给证据映射 + 占位 ID）：系统提示未说明各类判断应引用哪个模块证据，示例还写死 `"E001"`；本地校验却按关键词要求 structure/history/correlation/market/stress/risk_engine 证据，导致正常分析被“结构判断缺少结构指标证据”整份拒绝。提示现已给出证据 ID→模块完整映射、要求替换占位 ID、HOLD 也输出 1–3 条限制发现；`V2_MAX_TOKENS` 1400→3000 防截断。
- 根因 3（校验误杀）：语义检查改为分句+限制语境判断（“数据不足/无法判断/样本不足”等限制句不要求对应维度证据；权重/占比可由 structure/account/risk_engine 证据支持）；`不代表完整净值`、`不代表全部个人资产`、`不是预测`、`无需加仓/减仓`、`不构成买入信号` 等否定句不再误判为违规；客观占比陈述不再误判为仓位指令，建议性比例仍拒绝。
- 根因 4（格式过严且错误不透明）：解析器兼容单层代码围栏/前后说明文字、枚举大小写、超长摘要截断 80 字、可选空数组缺失；新增逐字段中文失败原因并透传到 UI；HTTP 401/403/402/429/5xx、超时、仅返回思考内容给出可操作提示；UI 卡片与完整分析新增“说明/结果说明”（只读、不改评分/权重/预算/风控、未知不按 0、压力非预测、冲突以本地为准）。
- 二次加固（确保“能返回有效结果”）：提示中的证据示例改为真实存在的 `E001` 占位并注明仅在确实引用该证据时保留；维度证据缺口从整份拒绝改为置信度降为 LOW + 校正说明披露；HOLD 允许 0 条关键发现（正常账户仍必须 1–3 条）；客观目标/参考权重与当前占比不再误判为调仓指令，只有建议/调整措辞的仓位比例拒绝；`完整净值需包含未估值项` 等限制解释不算“宣称完整”；扩展“无需频繁加减仓/不建议追高加仓”等否定句豁免；`V2_MAX_TOKENS` 3000→4096 防长中文输出截断；`as_of_ms` 明确复制 `snapshot_at_ms` 而非 `generated_at_ms`。
- 二轮验证：`testDebugUnitTest` 305 项全绿（新增 HOLD 空发现、事实目标权重/未估值限制说明、典型模型措辞回归）；`lintRelease`/`assembleRelease`/`verify_release.py` 见下方最终产物记录。
- 测试：新增/更新 `AccountSpotQuotesTest`（USDT 单位报价/断网保底/其他稳定币不假设 $1/估值不再误报未估值）与 `PortfolioAiV2ContractTest`（围栏/前后说明、大小写枚举、超长摘要、限制句、客观占比、否定句、具体错误原因、提示映射）；`testDebugUnitTest` 302 项全绿。
- 验证与产物：`lintRelease` 通过（27 warnings 0 error）；`assembleRelease` 成功（R8+资源压缩）；`scripts/verify_release.py --version 2.3 --code 20` 全部 PASS；二轮重建 APK `CryptoRadar-v2.3-release.apk` 2,546,660 字节，SHA-256 `9d0f2f47c88032716f85abd459311a8e8cdc4d06c2085c3864641e866ad11dfc`（versionCode 20，v2+v3 签名），已更新 `CryptoRadar_2.3/RELEASE/apk/app-release.apk` 与 `SHA256SUMS.txt`。
- NOT_VERIFIED：真实 DeepSeek 线上返回与人工评估集、真机/模拟器 UI 点击与 `connectedDebugAndroidTest`、真实 OKX 只读账户联网验证（本机无设备、未调用真实 Key/AI）。
