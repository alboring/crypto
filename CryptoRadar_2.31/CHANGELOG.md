# CryptoRadar App 2.31 变更记录（账户轨迹 + 数据可信度加固）

- 版本：`versionName = 2.31` / `versionCode = 21`；签名沿用 `cryptoradar-release.jks`（v2+v3，证书 SHA-256 `902dc47d…eaebc4dd`，可覆盖 2.3/2.2/2.1）。
- 方向：把 2.3 已在本机采集却未呈现的账户快照历史做成总览「账户轨迹」，并修复会制造虚假账户结论/虚假减仓信号/启动误报的数据可信度缺陷。四维权重/阈值、S1+ 公式、目标权重、风险预算、刹车阈值、独立告警冷却、通知逻辑与只读红线保持不变。

## 新增：总览账户轨迹

- 新增 `AccountEquityHistoryAnalyzer` + `AccountHistoryModels`：本机 `CompactAccountSnapshot` → 只读 `AccountHistoryView`；区间 `24小时/7天/30天/全部`（默认 24 小时）；去重、按时间升序、忽略非法/超 60s 未来记录并披露；不跨区间借用旧点。
- 只展示本机记录的「已估值合计」，不称完整净值或投资收益；变化含充值、提现与交易必须披露。仅首尾端点均 `unpricedAssetCount == 0` 才给金额/百分比变化，否则 `INCOMPLETE_UNPRICED` 且 delta=null；区间内含未估值点以琥珀标记并说明；起点权益 0 时只给绝对变化；仅 1 点/无点显示空态，不编造趋势。
- 新增 `AccountHistoryCard`：原生 Compose `Canvas` 折线 + 渐变填充 + 网格 + 未估值点/末点标记 + 无障碍描述；区间切换；区间末已估值/区间变化/区间高低的绿涨红跌摘要；采样 15 分钟或 ≥0.5%、最多 720 点说明；空态、未连接时的「历史记录/不代表当前账户」提示。
- 显式「清除本机轨迹」二次确认：清除本机快照 + 账户 AI 分析历史；不动 OKX 连接/凭据/设置/评分/持仓；提示更换 OKX 账户后建议清除；清除后已连接则立即记录新起点。
- 记录资格收紧：仅已连接、新鲜度 LIVE/DELAYED、`balancesComplete`、`unpricedAssetCount == 0`、数据质量非 HOLD 才写入；`AccountHistoryPolicy` 拒绝 unpriced/非有限或负权益/零到零重复；旧版遗留 unpriced 末点不会永久阻塞恢复（60s 后可恢复）。`clear()` 加在 `AccountAnalysisHistoryStore`；`RadarUiState.accountHistory` 暴露本机快照。

## 数据可信度与可靠性修复

- **参考权重缺失/覆盖不全不再算 0% 目标**：`AccountRiskBridge` 在参考列表为空或任一已估值非现金持仓无参考权重时，组合 `DATA_HOLD`、`targetInvestedWeight=null`、`portfolioDelta=null`，所有资产不输出 ADD/REDUCE；新增 `RiskReason.REFERENCE_WEIGHT_UNAVAILABLE`；`buildFromLocal` 同步处理；修复冷启动/S1+ 失败时误报「仅减仓参考」。`AccountRiskReport.targetInvestedWeight` 改为可空。
- **OKX 畸形成功响应 fail-closed**：`OkxPrivateRestClient` 要求 `code == "0"` 且 `data` 存在，空 code/缺 data → `PROTOCOL`；`OkxAccountApi.fetchAccountBalances` 要求 `data[0].details`，否则协议失败不更新余额。`data: []` 对资金账户仍合法。
- **私有 REST 加固**：新 `OkHttpClient.Builder()` 仅复用共享连接池/dispatcher（不继承 BODY 日志或重试拦截器）；关闭 HTTP/HTTPS 重定向，凭据只能到静态白名单 host。
- **瞬时认证失败不锁死**：`CredentialValidation.Rejected` 携带 `AccountErrorKind`；仅 AUTH/PERMISSION 进入永久 `AUTH_ERROR` 并清理失败的新凭据；NETWORK/RATE_LIMITED/PROTOCOL 保留已存凭据/上次快照，置 `DISCONNECTED`/`RATE_LIMITED`/`STALE`；`refreshOrRevalidate` 在手动刷新、前台恢复、轮询、重连时重新验证，离线启动后可恢复。
- **断连防复活**：`AccountRepository` 增加 `sessionGeneration` 与代际内单一在途刷新；`disconnectAndDelete()` 递增代际并清刷新槽；REST/报价返回后与提交前校验代际和凭据实例；失败/异常/finally 不污染新会话。
- **历史变化口径**：`AccountHistoryAnalyzer` 仅当首尾完整（unpriced=0 且质量非 HOLD）时输出金额/百分比变化；否则 null + PARTIAL，证据注册表 `equity_delta_pct` 为 `INSUFFICIENT_SAMPLE`；完整快照下新建仓/清仓按 0 处理并纳入 `topChanges` 数量效应，不再被 `take(6)` 丢弃。
- **uTime 语义**：`AccountDataQualityAnalyzer` 不再因 OKX `uTime` 超 300s 判 HOLD；仅未来 uTime 为 HOLD，缺失为 PARTIAL，旧值仅作参考并说明新鲜度以接收/价格时间为准。
- **报价时间不伪造**：`buildAccountSpotQuotes` 跳过无合法 exchange `ts` 的 ticker（保持 UNPRICED）；`RadarViewModel` 账户估值行情无 WS 接收时间/有效 ticker ts/质量源时间则不生成报价。
- **旧 AI 结论与授权错误**：恢复结果在当前无快照或 ID 不匹配时标「旧结论/历史结论」，未连接或旧态禁用重新分析；AUTH_ERROR 副标题优先显示认证错误、同步按钮禁用并提示先断开再重连只读 Key；账户头不再重复「OKX 账户 · OKX 账户」。
- **启动误报**：研究快照仅在加载完成后做完整性校验，冷启动不再闪现校验失败或写入虚假 INVALID 审计事件。
- **UI 修复**：总览/市场补 `statusBarsPadding()`；市场详情支持系统返回/「收起」返回列表、长按移出确认；列表评分配色复用详情分区并跟随底部/顶部阈值（底部≥阈值绿、顶部≥阈值红、≥50 琥珀）；研究页支持系统返回且返回按钮不再覆盖首张准入横幅；移除总览不可达的「刷新行情」死按钮。
- **ProGuard**：补齐 `CompactAccountSnapshot`、`CompactAssetSnapshot`、`AssetChangeAttribution`、`PairCorrelation`、`MarketAssetRegime`、`StressScenarioResult`、`StructureAssetRow`、`UserDisciplineContext`、`ValidatedAccountOpinionV2`、轨迹模型/引擎 keep。

## 测试与门禁

- JVM 单测：328 项，0 失败，1 skipped（真实 DeepSeek 冒烟需外部 Key）。新增 `AccountEquityHistoryAnalyzerTest` 12 项；更新 `AccountRiskBridgeTest`（缺失/覆盖不全参考 → DATA_HOLD、不产生 ADD/REDUCE）、`AccountAnalysisAnalyzersTest`（未估值端点不报权益变化、清仓/新建仓归因、uTime 旧值不 HOLD）、`AccountRepositoryTest`（离线/限流验证失败可重试、在途刷新断连不复活）、`OkxPrivateRestClientTest`（缺 code/data 协议失败）、`OkxAccountParserTest`（要求 details）、`AccountSpotQuotesTest`（无 ts ticker 不盖 now）、`PortfolioAiV2ContractTest`（unpriced/零到零/恢复序列策略）。
- 设备测试 `AccountAnalysisHistoryStoreInstrumentedTest` 增加 `clear()` 清空断言并编译进 androidTest（本机无设备，NOT_VERIFIED）。
- `lintRelease`：0 error（28 warnings，1 hint）；`assembleRelease`（R8 + 资源压缩）与 `assembleDebugAndroidTest` 成功；`scripts/verify_release.py --version 2.31 --code 21 --apk ...` 全部 PASS（新增轨迹/清除/参考权重 hold 静态门禁）。
- 产物：`CryptoRadar-v2.31-release.apk`，2,579,432 字节，SHA-256 `d0ab62b9c35c02995e9a7e4cff8225aa28e78dba9b26f5be075c2ef8d9c359c1`（versionCode 21，v2+v3 签名，证书 SHA-256 `902dc47d…eaebc4dd`）；归档 `CryptoRadar_2.31/RELEASE/apk/app-release.apk` 与 `SHA256SUMS.txt`。
- NOT_VERIFIED：真机/模拟器 UI 与状态栏/返回/长按/清除弹窗、`connectedDebugAndroidTest`（含 Keystore 重建）、真实 OKX 只读联网与真实 DeepSeek 返回、GitHub Actions 实际运行。

## 未改动

四维评分权重/阈值、S1+ 公式、目标权重、风险预算、尾部刹车、12 小时独立告警冷却、通知逻辑；无新增后端/私钥/钱包/下单/撤单/转账/提现/借贷/杠杆/账户写能力；AI 仍须显式授权 + 确认后调用；研究数据包与 Room schema v5 不变；无第三方图表/网络库。
