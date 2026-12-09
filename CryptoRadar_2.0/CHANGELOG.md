# CryptoRadar 2.0 变更记录 (CHANGELOG)

## v2.7 — 2026-12-09 App 1.8：删除冗余副标题 · AI 审计按所选币种与周期 · 中文化与图标修正

| 项 | 内容 |
|---|---|
| 删除冗余副标题 | 去掉「CryptoRadar」下的「底部机会 · 顶部风险实时监测」与「参数设置」下的说明行；页面标题本身已经说清楚，副标题只是重复 |
| AI 审计按对象 | 币种与统计区间从赔率卡提升为**页面级选择**，赔率卡与 AI 审计共用：AI 审计卡新增「审计对象」行与币种/区间切换，并把这些对象写进送给模型的快照与提示词；漂移复盘同样按所选币种过滤，不再无脑点评比特币 |
| 中文化 | Alternative.me 的恐慌贪婪分级（Extreme Fear 等）统一译为中文；研究代号（bear_high、score<50 等）在界面上一律显示为「熊市高波动」「底部评分 < 50 分」 |
| 图标与按钮 | 设置图标由四辐齿轮改为调节滑块字形（小尺寸下不再像坏掉的叉）；「手动刷新全量 K 线」由实心大按钮改为描边按钮 |
| 边界 | 未改动任何研究结论、评分公式与阈值、后台巡检与冷却逻辑；AI 审计仍是只读、底部方向仍 0 准入、不下单、不建议杠杆 / 合约 / 借贷 |
| 版本 | versionCode 14 → 15，versionName 1.7 → 1.8 |

release APK：2,333,432 字节，SHA-256 @846d7ea83f2dda62ac5765771bcb8bf26abf2a912f9fd30168a913f9ae49b0ed@，apksigner v2+v3 通过。

## v2.6 — 2026-12-09 App 1.7：看板展开区与计算器卡片接入设计系统

| 项 | 内容 |
|---|---|
| 计算器卡片 | 分批计算器卡片改用共用卡片规格（18dp 圆角 + 统一描边 + 统一内边距与间距），标题配图标；唯一的字符图标「⚙」换成同一套自绘齿轮图标 |
| 展开区 | 币卡展开区的「四维因子」「价格结构」两个分区标题统一为带图标的分区标题，与研究快照页同一套视觉语言 |
| 边界 | 未改动任何研究结论、评分公式与阈值、后台巡检与冷却逻辑；无后端 / 无私钥 / 无下单接口；仍使用 org.json 与原生 Compose Canvas |
| 版本 | versionCode 13 → 14，versionName 1.6 → 1.7 |

release APK：2,333,432 字节，SHA-256 @846d7ea83f2dda62ac5765771bcb8bf26abf2a912f9fd30168a913f9ae49b0ed@，apksigner v2+v3 通过。

## v2.5 — 2026-12-09 App 1.6：设计系统 · 颜色语义统一 · 研究页结论速览

| 项 | 内容 |
|---|---|
| 设计系统 | 新增 ui/theme/Tokens.kt（文字四梯度 / 表面四梯度 / 边框三梯度 / 间距 4-28dp / 圆角 8-24dp / 动效 120-380ms）与 ui/theme/Type.kt（五级排版阶梯，全部 tnum 数字）；新增 ui/components/RadarKit.kt（RadarSurface / RadarCardTitle / RadarSectionLabel / RadarPill / RadarMetric / RadarHairline / RadarEmptyState / RadarPressable 与 15 个自绘矢量图标） |
| 颜色语义 | 统一为加密货币习惯：**绿涨绿买（抄底）/ 红跌红卖（逃顶）**。此前涨跌用了 A 股红涨绿跌、而按钮又用绿买红卖，同屏出现会互相误读；新增暖色品牌强调色 #D08C60 专门标记 AI 时刻 |
| 研究快照页 | 准入横幅之后新增「当前结论速览」卡：一行一个币，写明市场状态（中文）、历史上涨概率与独立事件数、漂移状态徽章；赔率卡补「这个数字怎么来的」口径说明；不可用时改用统一空态组件 |
| 雷达看板 | 币卡头部重排：价格升为 display 级、底部/顶部分与所处区间标签移到价格下方横向排列，评分环右侧只留评分环；评分环轨道对比度提高，徽章圆角统一 |
| 参数设置 | 改用共用图标集，删除页内重复绘制的图标代码 |
| 边界 | 未改动任何研究结论、准入状态、四维评分公式与阈值、后台巡检与冷却逻辑；无后端 / 无私钥 / 无下单接口；仍使用 org.json 与原生 Compose Canvas |
| 版本 | versionCode 12 → 13，versionName 1.5 → 1.6 |

release APK：2,333,432 字节，SHA-256 @846d7ea83f2dda62ac5765771bcb8bf26abf2a912f9fd30168a913f9ae49b0ed@，apksigner v2+v3 通过。

## v2.4 — 2026-12-09 App 1.5：参数设置改成二级界面 · 研究代号全面中文化 · AI 输出去代号

| 项 | 内容 |
|---|---|
| 参数设置二级界面 | 一级页面改为**入口列表**（自带矢量图标、标题、一行说明与右箭头），点任意一行进入**二级界面**再调参数：一级分「报警与巡检 / 持仓与纪律 / 数据与诊断」三组，二级分别是「报警阈值」「后台巡检」「持仓与纪律」「历史表现」「高级与网络」；一级页面不再出现任何滑块 |
| 代号中文化 | 新增 domain/engine/TermLabels.kt：市场状态（bear_high=熊市高波动…）与分数段（score<50=底部评分低于 50 分…）统一中文；赔率卡、完整台账、漂移卡不再出现研究代号 |
| AI 输出去代号 | 三套提示词附**中文术语对照表**并禁止下划线标识符 / JSON 字段名 / 英文代码与 0.629 这类裸小数；同时新增 AiTextSanitizer 作为兜底：研究审计卡、币种审计卡、漂移复盘三处渲染前统一清洗，残留代号一律换成中文 |
| 漂移期望说明 | 漂移卡补一行说明：研究期望 = 同状态、同分数段下的历史命中率基准，本机实测 = 已回填实盘样本的实际命中率 |
| 边界 | 硬边界不变：底部方向仍 0 准入、不得输出主动买入建议、不下单、不建议杠杆 / 合约 / 借贷、不改评分与阈值与权重、不改用户持仓；suggested_tiers 在底部方向仍为空 |
| 测试 | App 单测 94 项 0 失败（新增术语与清洗 5 项）；lintRelease 0 error |
| 版本 | versionCode 11 → 12，versionName 1.4 → 1.5 |
| 研究侧 | 早期 ETH 第三独立源 Kraken 逐笔成交聚合补齐（633 天），随附快照清单 / 条件表 / 数据包刷新 |

release APK：2,332,264 字节，SHA-256 @6f024e190ad5195d1157fb5493b4cd0d56e7204767ea41c5216a022133472ecf@，apksigner v2+v3 通过。

## v2.3 — 2026-12-09 App 1.4：赔率卡统计区间 · 设置分模块 · 币种页移除持仓 · AI 审计先给结论

| 项 | 内容 |
|---|---|
| 赔率卡统计区间 | 新增 7 / 30 / 90 天切换（HistoricalOddsLookup.lookup 新增 horizonDays 参数，默认 30 天，与研究结论口径一致）；只展示该币种 + 该 regime 实际有格的区间；某区间没有格时显示「该状态下暂无足够历史样本」，绝不跨区间借用其他周期的数字；样本量文案改用 n_eff（独立事件数），与条件格质量表口径一致 |
| 设置分模块 | 参数设置页由单页长滚动改为模块切换：**报警与巡检**（抄底阈值 / 逃顶阈值 / 1 分钟插针阈值 / 后台扫描频率）、**持仓与纪律**（总预算与持仓金额 / 持仓上下文 / 交易纪律）、**历史表现**（策略历史胜率）；OKX 与 DeepSeek 端点、后台说明与告警自测仍收在「高级与网络诊断」抽屉 |
| 币种页移除持仓 | 币种详情页不再展示「我的持仓 vs 参考上限」与「一键带入计算器」；持仓信息移到设置页「持仓与纪律」；持仓仍通过 hold_risk_context 进入 AI 审计，位置感知的结论不变 |
| AI 审计先给结论 | 三套提示词改为「给结论，不要免责套话」：第一句给可执行结论；参考上限 / 当前仓位 / 条件概率 / n_eff 直接写进结论；限定条件最多一句且只在确实构成限制时出现；界面已常驻的研究观察横幅不再在回答里重复；没有反证时直写「当前没有发现反证」；「谨慎」不再是默认档位 |
| 边界 | 硬边界不变：底部方向仍 0 准入、不得输出主动买入建议、不下单、不建议杠杆 / 合约 / 借贷、不改评分与阈值与权重、不改用户持仓；suggested_tiers 在底部方向仍为空 |
| 测试 | App 单测 89 项 0 失败（新增赔率卡区间 1 项 + 提示词风格 1 项）；lintRelease 0 error |
| 版本 | versionCode 10 → 11，versionName 1.3 → 1.4 |

release APK：2,329,776 字节，SHA-256 @e875bbb0a20dea5eeb9398345c432f1115852650453a6727c7c2d44d1e1e1121@，apksigner v2+v3 通过。

## v2.2 — 2026-12-09 早期历史补源 · 跨源一致性 · 条件格质量表 · App 1.3

| 项 | 内容 |
|---|---|
| 早期补源 | 新增 SRC/data/fetch_early_history.py（采集通道：Bitfinex 日线 / CoinMarketCap 日聚合 / Kraken 逐笔成交聚合），本次落地的源：BTC 早期独立第二源 Bitfinex 1318 天（2014-01-01 .. 2017-08-17）；ETH 早期主源 CoinMarketCap 732 天（2015-08-07 .. 2017-08-17，覆盖上线首日）；ETH 独立交易所源 Bitfinex 520 天（2016-03-09 .. 2017-08-17）；ETH 交易所原生源 Kraken（逐笔成交聚合）633 天。此前 ETH 在该区间为 0 行 |
| 早期验证扩展 | SRC/audit/check_early_cycle_trend_vol.py 扩展为 BTC+ETH、多早期源，新增「早期段跨源一致性」与「同窗口换源敏感性」两节；BTC/Gate.io 口径逐位复现原结论（全周期年化收益：S1_EMA 37.98% vs C1 37.50%（差 +0.48%）。 全周期最大回撤：S1_EMA 37.49% vs C1 83.19%（削减 54.93%）。） |
| ETH 上线年 | 2015 年：S1_EMA -8.52%（回撤 8.52%，暴露 3.25%） vs C1 23.92%（回撤 75.53%）。 —— 首次检验 ETH 归零段 |
| 跨源一致性 | BTC Gate.io vs Bitfinex 1318 天：平均 0.028%、最大 9.026%、超 1% 10 天；ETH CMC vs Bitfinex 512 天：平均 1.277%、中位 0.524%、最大 13.554%、超 1% 153 天（早期 ETH 各交易所价差本身很大，如实公布，不做静默剔除） |
| 源敏感性 | 同窗口换源结论不敏感：BTC 年化 60.99% vs 61.31%；ETH 年化 158.87% vs 141.22% |
| 覆盖校验 | 新增连续性门禁：任何早期源若未连续覆盖到 2017-08-17，**只作交叉校验**、不参与拼接模拟；内部缺日（Bitfinex 2016-08 停摆 7 天、CoinMarketCap 缺 10 天、Kraken 缺 5 天）在模拟中按**平推前一收盘价**补齐并在报告中逐条声明，跨源一致性仍使用未填充的原始数据。Kraken 第三个 ETH 源为**部分覆盖**（2015-08-07 .. 2017-05-05），因此只进交叉校验表 |
| 质量动作 A | Gate.io SOL/USDT 2020 段正式标记为「不可用于交叉校验」（dataset.py CROSS_SOURCE_EXCLUSIONS，带日期与理由）。SOL 超差 31 处，其中 30 处落在排除窗口内，有效窗口超差 1 处 / 2166 天；容差未放宽，窗口内数量与有效数量同时公布 |
| 质量动作 B | 新增 SRC/audit/check_conditional_cell_quality.py：524 个可执行格全部标注 n / n_eff 与证据等级（充足 326 / 可用 166 / 偏薄 32 / 过薄 0），输出 DATA/quality_reports/conditional_cell_quality.csv 与 REPORTS/audit/conditional_cell_quality.md |
| 多源一致性现状 | BTC 超差 0 处 / 2288 天；ETH 超差 1 处 / 2319 天 |
| App | versionCode 9 → 10，versionName 1.2 → 1.3：研究数据包随快照清单更新重新打包（严格 RFC 8259，与 RELEASE/app_research_bundle.json 字节一致），功能与 1.2 相同，未改四维评分公式、后台巡检与冷却逻辑 |
| 边界 | 未改动任何 run1–run4 模型卡、实验登记表或策略准入结论；未改 S1_EMA 参考公式；早期行情仍隔离在 DATA/raw/early_spot/，不进四维模型与已发布数据包 |

release APK：2,312,024 字节，SHA-256 @f831d59d46167383ff4c25df1da18a0b8a99940d078a94bbadec4fc601450663@，apksigner v2+v3 通过。


## v2.1 — 2026-12-09 App 1.2：随数据补齐重发 App 只读数据包

| 项 | 内容 |
|---|---|
| 触发 | 研究侧补齐周线 / 第二源历史并刷新条件概率表（见 v2.0），App 只读数据包随之变化，故重发 App。 |
| 版本 | versionCode 8 → 9，versionName 1.1 → 1.2 |
| App 变化 | 研究数据包（严格 RFC 8259，含 159 个跨币池化兜底格）同步进包；赔率卡新增跨币池化兜底层级；研究包体积 260,423 字节 |
| 验证 | testDebugUnitTest / lintRelease / assembleRelease 全通过；apksigner v2+v3 通过 |
| 边界 | 未改四维评分公式、后台巡检与冷却逻辑、S1_EMA 参考公式；未改研究模型、登记表与准入结论 |

release APK：2,312,024 字节，SHA-256 @07f4cf3797c8c576d89d677dfd7c5baa78e2de9c52f1a4073e433444bc35af6f@，apksigner v2+v3 通过。


## v2.0 — 2026-12-09 数据补齐与刷新（周线回补 / 第二源历史 / 早期周期验证）

| 项 | 内容 |
|---|---|
| 周线回补 | BTC/ETH 周线由 326 根补至 **486 根**（2017-08-14 → 2026-11-30，新增 160 根），SOL 由 326 → 330 根（2020-08-10 起）。只保留**完全收盘**的周线（close-open = 7d-1ms），并逐根与日线核对：BTC/ETH 各 485 根、SOL 329 根，**0 处不一致** |
| 哨兵审计 | 三币种资金费率各含 **107** 行 1970-01-21 占位行，采集层按 FUNDING_VALID_START_MS 下界剔除（BTC/ETH 8051→7944，SOL 6990→6883）；数量、处理规则与下游过滤校验已写入质量报告的哨兵审计章节 |
| 第二源历史 | Gate.io ETH/SOL 现货日线由 401 天补至 **2320 天**（2020-08-01 → 2026-12-07），BTC 保持 2288 天。多源一致性（容差 1.0%）：BTC 0 处超差；ETH 1 处（2021-08-31）；SOL 31 处，其中 **30 处集中在 2020 年**（Gate 上线初期 SOL/USDT 流动性不足），2021 年起两源全在 1% 内 |
| 早期周期验证 | 新增隔离只读脚本 SRC/audit/check_early_cycle_trend_vol.py；早期现货日线（2014-01-01 → 2017-08-17，1325 天）单独存放于 DATA/raw/early_spot/，**不进四维模型与登记表**。2014-01→2026-12 共 12.86 年：S1_EMA 年化 37.98% / 最大回撤 37.49% / Calmar 1.01，vs 买入持有 37.50% / 83.19% / 0.45 |
| 条件表刷新 | 条件概率表重建后**可执行格 365 → 524**（新增 159 个跨币池化格 symbol=ALL），RELEASE/app_research_bundle.json 与 App 资产同步刷新（260,423 字节，严格 RFC 8259） |
| 基线复现 | 四维基线逐位复现校验在周线回补后仍 **PASS**（三币种） |
| 边界 | 未改动任何 run1–run4 模型卡、实验登记表或策略准入结论；新增数据均带 UTC 时间戳与来源登记，并已重建快照清单 |


## v1.9 — 2026-12-08 App 1.1：SOL 赔率卡三级兜底 + AI 审计「说人话 · 分点排版」

| 项 | 内容 |
|---|---|
| 赔率卡兜底 | 新增纯函数 `HistoricalOddsLookup`：按当前币种底部分（实时分，缺失时用快照分）三级匹配 —— 精细分数段（>=75 → `score>=75`、50..74 → `score 50-74`、<50 → `score<50`）→ 分数 >=50 且精细段无数据时回退 `score>=50` → 仍无数据时回退同 `regime_v2` 的 `ALL` 全样本桶。SOL 在 `range_high` 下命中 `score<50`（67 天样本）并正常显示 **56.72%**，不再空白 |
| 口径可见 | 卡片同时标出命中口径（分数段 + 样本天数，或「该状态全样本基准」），`n_eff` 与 Wilson 95% 区间降为副文本 |
| AI 说人话 | 重写 `buildSystemPrompt` / `buildResearchSystemPrompt` / `buildDriftReviewSystemPrompt`：禁止念经式复述屏幕已有数字（价格、RSI、Mayer、评分、样本量），只讲冲突、盲区与结论；`discipline_check` 第一行必须是「通过：/谨慎：/否决：」+ 不超过 25 字的核心原因，换行后最多 2 条 `- ` 短句（<=35 字）；`counter_evidence` 严格 2~3 条 `- ` 短要点（<=40 字），只写最致命的反面证据 |
| 分点渲染 | `discipline_check` 与 `counter_evidence` 按换行拆成带间距与圆点的条目列表（不再糊成一整段）；新增「谨慎」档位徽章；字段截断上限 1000 → 2000 |
| R1 思考链 | `extractReasoningSummary` 不再把所有换行压平：保留自然段落换行，只压缩连续空行并做 Key 脱敏，折叠展开后可读；截断改为按行边界切，不会腰斩半句话 |
| 测试 | 新增 `HistoricalOddsLookupTest` 5 项（SOL score<50 / score>=50 / ALL 三级兜底 + 分数段映射）；`CockpitInsightsTest` 增 2 项（多行短要点解析、谨慎档）；`DeepSeekAuditContextTest` 增 2 项（思考链换行保留、按行截断）。App 单测 **84 项 0 失败**；`lintRelease` 0 error |
| 版本 | versionCode 7 -> 8，versionName 1.0 -> 1.1 |
| 文档 | `docs/SPEC.md` §2.5 / §6.2 同步 1.1 规范；`app/proguard-rules.pro` 增补查表与裁决模型 keep 边界 |
| 边界 | 四维评分公式、后台巡检与冷却逻辑、S1_EMA 参考公式、research_bundle.json 与研究端任何文件均未改动；核心功能免 Key 本地运行；无后端 / 无私钥 / 无下单接口；仍使用 org.json 与原生 Compose Canvas；底部仍为研究观察状态，非买卖信号 |

release APK：2,307,080 字节，SHA-256 @59875f9c8224b4d1a696e85056ea7bce72e9baca72cce1bcc8a4844f7dfcc8f0@，apksigner v2+v3 通过；APK 内研究数据包为严格 RFC 8259 JSON 且与 `RELEASE/app_research_bundle.json` 字节一致。


## v1.8 — 2026-12-08 App 1.0：产品级体验重构（今日行动驾驶舱 / 人话结论 / 仓位联动 / 研究页去学术化）

| 项 | 内容 |
|---|---|
| 驾驶舱状态条 | 首页顶部常驻数据源状态条：断连 / 重连 / 超时都给出可点击的「重试」与「切换节点」入口，避免空等 |
| 一句话状态 | 新增纯函数 `CockpitStatusComposer`：由 S1_EMA 趋势状态 + 四维分 + 1m 插针状态确定性合成人话结论（不调用 AI、不改得分），副标题「基于历史趋势控波与四维观察，非买卖指令」 |
| 降噪折叠 | 四维因子明细网格默认折叠；研究页 18 任务表 / oosBrier / 成本敏感性 / 分歧历史 / 决策记录 / SHA-256 版本哈希全部收入默认收起的「展开完整研究台账（仅供审计）」，顶部研究观察状态横幅始终可见 |
| 仓位联动 | 新增本地持仓条（总预算 / 当前持仓，与 Hold_Risk 同存 DataStore）；`PositionCapLinker` 对比「当前仓位 vs S1_EMA 参考上限」并给出差额（可分批空间 USDT 或超限百分比）；「一键带入计算器」把可用金额带入分批计算器 |
| AI 人话化 | 审计结果渲染为 ① 纪律裁决（通过 / 否决）② 最大风险盲区 ③ 思考过程（R1 模式默认折叠），界面无英文字段名与 JSON 痕迹；未配置 API Key 时 AI 区收起为一行低调提示 |
| 研究页人话卡 | ① 历史类似状态赔率（30 天上涨概率大字 + 进度条 + 样本量提示，n_eff 与 Wilson 95% 区间降为副文本）② 实盘漂移红绿灯（正常 / 观察 / 降级 / 暂停 + 已回填笔数 + 实测 vs 期望 + 导出）③ AI 实盘复盘入口 |
| 测试 | 新增 `CockpitInsightsTest` 11 项（状态合成 / 仓位差额联动 / 裁决解析）；App 单测 **77 项 0 失败**；`lintRelease` 0 error |
| 版本 | versionCode 6 -> 7，versionName 0.6 -> 1.0 |
| 文档 | `docs/SPEC.md` §4 / §5 / §6 同步 1.0 交互规范；`app/proguard-rules.pro` 增补驾驶舱纯函数 keep 边界 |
| 边界 | 四维评分公式、后台巡检与冷却逻辑、S1_EMA 参考公式、research_bundle.json 与研究端任何文件均未改动；核心功能免 Key 本地运行；无后端 / 无私钥 / 无下单接口；仍使用 org.json 与原生 Compose Canvas；底部仍为研究观察状态，非买卖信号 |

release APK：2,305,740 字节，SHA-256 @77cd37c2bfe32fc95fc2b424c4e375e819489d5bff2f9266f7e61fb67afd918a@，apksigner v2+v3 通过；APK 内研究数据包为严格 RFC 8259 JSON 且与 `RELEASE/app_research_bundle.json` 字节一致。


## v1.7 — 2026-12-08 App 0.6：S1_EMA 参考仓位上限 + AI 风控审计上下文升级

| 项 | 内容 |
|---|---|
| 参考仓位上限 | 新增 `domain/engine/TrendVolPositionCalculator.kt`：纯函数引擎，仅用**已收盘**日线（EMA20/EMA60 与 `RV_30 = std(近 30 日对数收益) x sqrt(365)`）；`EMA20 <= EMA60 -> 0`，否则 `min(1.0, 0.40 / RV_30)`；不足 60 根已收盘日线或 `RV <= 0` 一律返回 null 安全降级 |
| 展示隔离 | `MarketCard` 币种详情新增只读行「趋势控波参考仓位上限」+ 小字「仅作已持仓控仓参考，不构成买入信号」；**未接入** `BottomScoreCalculator` / `TopScoreCalculator` / 后台通知链路 |
| 审计上下文 | `AiContextBuilder` 新增 `trend_vol_position_cap`（公式 / EMA20 / EMA60 / 趋势标记 / RV_30 / 参考上限 / `is_buy_signal=false`），系统提示要求把「实际持仓 vs 参考上限 vs 个人交易纪律」三方比对 |
| 可测性 | `DeepSeekRepository` 抽出 `buildRequestBody()` / `extractReasoningSummary()` 纯函数出口；R1 路由保持 `max_tokens = 4096`（高于审计下限 3072）、不强塞 `response_format`、`reasoning_content` 截断脱敏后作折叠思考摘要 |
| 测试 | 新增 `TrendVolPositionCalculatorTest`（8 项：趋势开关 / 波动率缩放 / 不足 60 根降级 / 零波动拒绝 / 未收盘K线剔除）；`DeepSeekAuditContextTest` 扩到 13 项。App 单测 **66 项 0 失败**；`lintRelease` 0 error |
| 文档 | `docs/SPEC.md` §2.5 / §4 / §5 / §6 同步；`app/proguard-rules.pro` 增补 `TrendVolPositionCap` / `TrendVolPositionCalculator` keep 边界 |
| 边界 | 核心功能免 Key 本地运行；无后端、无私钥、无下单接口；AI 仅只读审计，不改量化得分、不产生买入信号；**未改任何研究模型、登记表、参数、阈值、门槛与数据包**；本次归档只覆盖 App 交付物与版本记录 |

release APK：2,274,508 字节，SHA-256 `ccfc2759b635817d0d48caf0e2cb9ced557ece43b8eb372692868da1e33e8021`，apksigner v2+v3 通过；APK 内研究数据包为严格 RFC 8259 JSON 且与 `RELEASE/app_research_bundle.json` 字节一致。


## v1.6 — 2026-12-07 App 0.5：AI 只读审计升级 + research_bundle 严格 JSON 修复 + 比特币标识图标

| 项 | 内容 |
|---|---|
| 模式感知提示词 | `DeepSeekRepository.buildSystemPrompt` 按 `BOTTOM`/`TOP` 分支：BOTTOM 明示**底部方向 0 个模型通过研究准入**（当前唯一准入任务为顶部风险 `ETH_7_top_risk`），只评估用户自设计划的纪律合规与风险盲区，**禁止输出主动买入建议**，`suggested_tiers` 必须为空数组；TOP 改为评估右侧分批止盈 / 风险减仓计划与持有风险，允许给出保守减仓档位参考 |
| 解析防护 | `parseStructuredAudit` 在 BOTTOM 模式下**强制丢弃** `suggested_tiers`（即使模型返回）；只有 TOP 才解析档位 |
| 准入事实注入 | `buildResearchSystemPrompt` 改为注入 `research_bundle` 的真实准入状态（研究状态、准入任务列表、底部准入数），删除「快照中的模型全部未通过准入」的过时表述 |
| R1 兼容 | `deepseek-reasoner` 使用 `max_tokens = 4096`（chat 为 900），**不附加** `response_format=json_object`，仍用 `parseStructuredAudit` 的大括号提取稳健解析；可选读取 `message.reasoning_content`（截断 600、压平换行、Key 脱敏）作折叠思考摘要；`content` 为空时给出可见可重试错误 |
| 研究上下文 | 新增只读 `research_context`：研究状态 `RESEARCH_OBSERVATION`、准入任务列表、底部准入数、当前币种 `market_regime_v2`（标注为快照近似归属）、对应条件格 30 日胜率 + Wilson 95% CI + `n_eff`、当前 `DriftMonitor` 四态；系统提示要求 `counter_evidence` 交叉核验 regime 条件概率与漂移状态，上涨 regime 或样本不足时须显式提示四维分历史有效性较弱 |
| 持仓上下文 | 新增**可选、纯本地**持仓输入（仓位% / 均价 USDT，DataStore Preferences，默认空，永不连接交易所账户）；非空时由 `AiContextBuilder` 写入 `hold_risk_context` |
| 漂移复盘 | 研究页新增「AI 复盘近期实盘漂移（只读）」：仅用户显式点击且 API Key 非空时触发，发送最多 20 条已回填 7/30 日结果的 Room `drift` 快照 + 漂移状态，输出 `discipline_check` + `counter_evidence`；不自动执行、不后台轮询、不接受档位建议 |
| **NaN 根因与修复** | 真机「研究快照不可用」的根因是 `research_bundle.json` 含 Python `json.dump` 写出的裸 `NaN`（第 1550–1554 行），Android `org.json` 整份解析失败，而 `ResearchBundleLoader.load()` 的 `getOrNull()` 把异常静默吞掉。修复：① `common/util.py` 新增 `sanitize_nonfinite` / `write_json_strict` / `load_json_strict`，导出端递归把非有限浮点归一为 `null` 并以 `allow_nan=False` 写出；② `run_app_bundle.py` 写完立即严格复核，`refresh_research_bundle.py` 增加严格 JSON 门禁；③ 新增 `SRC/tests/test_app_bundle_json_strict.py`（4 项）作为 CI 门禁；④ Android 侧加载器改为 `ResearchBundleLoadResult`（`Loaded` / `AssetMissing` / `ParseFailed` / `ReadFailed`），页面显示具体异常摘要，不再静默为 null；⑤ 新增 `ResearchBundleJsonStrictTest`（3 项）直接读取仓库资产做严格解析与非有限字面量扫描 |
| **图标** | 0.5 版启动图标换用比特币标识：纯矢量自适应图标（无位图资产），前景为一个粗体 `B`（两个内腔用 `evenOdd` 挖出）+ 四个轴向刻度，比特币橙 `#F7931A`，背景沿用深色渐变 `#16212E → #080D14`；所有元素落在 72dp 安全区内（刻度仅外凸 5dp），任何启动器遮罩都不会切到字形，单色（主题图标）层复用同一轮廓 |
| 测试 | 新增 `app/src/test/.../DeepSeekAuditContextTest.kt`（9 项，覆盖提示词分支 / BOTTOM 档位防护 / 准入事实 / R1 预算 / JSON 抽取 / research_context 与 hold_risk_context 组装）与 `ResearchBundleJsonStrictTest.kt`（3 项，严格 JSON 与资产一致性）；因 Android mockable jar 的 `org.json` 为桩件（`JSONObject.NULL` 为 null、实例方法抛 Stub!），新增 **test-only** 依赖 `org.json:json`（不进入 APK，运行时仍用平台 org.json）。研究端单测 `python -m unittest discover -s SRC/tests` 12 项 0 失败 |
| 文档 | `docs/SPEC.md` §2.5 / §4 / §5 / §6.1 同步（模式感知提示词、R1 兼容、严格 JSON 门禁、启动图标）；`app/proguard-rules.pro` 增补 `ResearchContextPayload` 与 `HoldRiskContext` keep 边界 |
| 发布产物 | `RELEASE/apk/app-release.apk`（2272736 字节）与 `RELEASE/frozen_versions/r8-mapping-release.txt.gz` 随本次重建同步；`RELEASE/app_research_bundle.json` 与 App 资产字节级一致 |
| 边界 | 未改任何研究参数 / 阈值 / 门槛 / 权重 / 模型定义；AI 仍为只读审计，不改量化得分、不产生买入信号；无下单接口、无后端、无私钥、核心功能免 Key |

release APK：2272736 字节，SHA-256 `8303e8a1c0aaff08465c3dc43093fbfeb604a22eb3e8a76b57b81d87b0e66943`，apksigner v2+v3 通过，APK 内资产与 RELEASE 副本三方一致；App 单测 54 项 0 失败；`lintRelease` 0 error；研究端单测 12 项 0 失败。


## v1.5 — 2026-12-07 App 0.4：实盘信号快照回填 + 漂移监控（A-06.2）

| 项 | 内容 |
|---|---|
| 口径对齐 | 漂移期望值以 **score≥50** 桶为条件，原快照只记 score≥用户告警阈值 → 新增独立的 **漂移快照**（type=drift，每币每日 1 条），与告警快照分开计冷却 |
| Room 升级 | schema v2 → **v3**（新增 marketRegime / snapshotType），保留全部旧行；MIGRATION_2_3 已注册 |
| 漂移评估器 | 新增 `domain/engine/DriftMonitor.kt`：严格实现 A-06.2 四态（正常/观察/降级/暂停），阈值 8/20/0.1 为预注册值；8 个单测覆盖四态与边界 |
| 界面 | 研究页新增「实盘漂移监控（A-06.2 · 只读观察）」卡：状态、样本数（不足显示「样本积累中」）、实测命中率/收益、期望与 95% CI、无基准时显式标注 |
| 导出 | 研究页可导出本机快照 CSV/JSON（app 私有外部目录 + FileProvider 分享，不申请存储权限），供离线对照 |
| 研究端 | 新增**只读维护入口** `SRC/pipeline/refresh_research_bundle.py`：刷新条件表 + 漂移期望值 + App 数据包，并**哈希校验**受保护文件（配置/登记/快照/预注册）未变 |
| 真机验证 | 新增 `REPORTS/audit/app_live_drift_verification.md`（7 项最小清单；release 包不可调试，一律用导出文件核对） |
| 边界 | 未改任何研究参数/阈值/门槛；无下单接口、无后端、无自动调参；漂移卡为只读 |

release APK：2,253,024 字节，SHA-256 `c58bbd711703379f0d9c4f7a1ba4aaad0f0908f3702041c49f92409dd1f3756c`，apksigner v2+v3 通过，APK 内资产与 RELEASE 副本三方一致；App 单测 42 项 0 失败。

## v1.4 — 2026-12-07 Amendment A-13：正交因子探针（阶段 2）与 run4 终局判定（阶段 3）

| 项 | 内容 |
|---|---|
| 预注册 | A-13 已于 2026-12-07 获批生效（§22），批准口径「按现有口径执行探针，未批准任何代理」 |
| 阶段 2 | 新增只读探针 `SRC/data/probe_orthogonal_factors.py` + 报告生成器 `SRC/pipeline/write_probe_report.py`（数字全部由 verdict.json 生成）；结论：**4 类候选因子全部 DROP、0 个通过**（详见 `REPORTS/audit/orthogonal_factor_probe.md`） |
| 阶段 3 | run4 隔离重跑（`EXPERIMENTS/results/run4/`）：主评估切换为滚动多窗口 Walk-Forward、准入改用悲观成本、**0 个新因子**；路径 A 10/10 窗口零暴露、0 可比窗口；**0 个底部机会任务通过准入** |
| 硬退出 | A-13 §22.5 两个条件**均成立** → 系统正式定性为**「Regime 条件概率观察与仓位纪律工具」**，停止主动买入信号研发，后续转向 App 0.4 实盘信号快照回填与 A-06 漂移监控 |
| 观察性对照 | 路径 B（非准入）9/10 窗口有暴露、79 笔成交、0 违规；按 A-13 明文规定不参与准入判定，也不能推翻硬退出 |
| 登记表 | append-only：run4 追加，旧轮 SELECTED 标 SUPERSEDED，VOID 保留 |
| App | 研究数据包随 run4 重出；release APK 随之重建 |

详见 `REPORTS/audit/run4_validation_report.md`。

## v1.3 — 2026-12-07 run3：校准链修复 + 隔离重跑（Amendment A-12）

| 项 | 内容 |
|---|---|
| 预注册 | `SPEC/experiment_preregistration.md` §21 新增 Amendment A-12（登记于任何 run3 结果产生之前） |
| CONF-01 | 决策层 confidence 的 regime 项恒为 0.5（`Series.items()` 解包顺序）→ 改为遍历取值；新增只读门禁并接入 CI |
| CONF-02 | SOL 零特征模型导致 confidence 整列 NaN → 特征为空时 data availability = 1.0 |
| CAL-01 | 校准器改为 **TRAIN 内 5 折交叉拟合**，族别在 TRAIN 内选；VAL ECE 成为样本外 ECE（不再恒为 0） |
| 隔离 | 新增 `SRC/pipeline/run_context.py`：run3 产物全部在 `EXPERIMENTS/results/run3/`；`run1_pre_p0/`、`post_p0_retrain/` 未被覆写 |
| 登记表 | 改为 append-only（每行 run_id；旧轮 SELECTED 标 SUPERSEDED）→ 372 行 |
| 门禁修复 | `check_split_isolation.py` / `check_gate_point_in_time.py` / `run_oos.py` 的跨币种掩码崩溃修复 |
| 单测 | `SRC/tests/test_decision_layer_fixes.py`（8 项） |
| 结果 | **18 任务 1 PASS / 9 FAIL / 8 证据不足**（ETH_7_top_risk 通过）；正式路径 A 0 暴露 / 0 可比窗口；非准入观察性路径 B 9 窗口有暴露、79 笔成交、0 违规；**止损线不触发** |
| App | 版本 0.3 → **0.4**；告警文案与设置页补「研究观察状态 · 仅作观察，不构成投资建议」提示（未改任何研究参数、未引入下单接口） |

详见 `REPORTS/audit/run3_validation_report.md`。

## v1.2 — 2026-12-07 决策层 confidence 修复（CONF-01）

| 项 | 内容 |
|---|---|
| 缺陷 | `run_strategies._apply_regime_support` 把 `Series.items()` 的 (index, value) 解包成 (regime, row)，时间戳被当作 regime 查支撑表，恒 miss → `confidence_regime_support` 恒为 0.5，`confidence_overall` 上限被钉死在 0.5 |
| 后果 | 冻结激活条件（p≥0.55 且 conf≥0.50）在**机制上不可达**；修复前 10/10 评估窗口零暴露**不是**「信号弱」的证据 |
| 修复 | 改为遍历取值；**未改动任何阈值、权重、模型、门控参数**，未重训、未重选 |
| 前后对比 | OOS 激活日 33 → 36；十窗口激活日 294 → 371；门控∧激活 0 → 18；成交 0 → 25 笔（4/10 窗口有暴露）；约束违规 0 → 0；隔离/前瞻违规 0 → 0 |
| 门禁 | 新增只读门禁 `SRC/audit/check_confidence_regime_support.py` 并接入 `.github/workflows/research-verify.yml` |
| 顺带修复 | `check_split_isolation.py` / `check_gate_point_in_time.py` / `run_oos.py` 用 BTC 索引掩码 SOL（历史长度不同 → 崩溃），改为按币种建掩码；快照棘轮基线收紧 5 → 0 |
| CONF-02 | 同轮修复：SOL 入选模型零特征导致 `confidence_data` 整列 NaN → 特征为空时 data availability 取 1.0；实测激活判定逐日不变 |
| 框架 v2 | 同轮重跑并首次取得基准对照：修复前 0 个可比窗口 → 修复后 1 个（W2），其 alpha 的 95% CI 下界 −0.000010 **未过预注册门槛** |
| App | 研究数据包重出（199036 字节，SHA-256 `c151e6ae2503906d5f0ac1753c57821151642a6c3d4ba49aa8357071006adee5`）；release APK 重出（2251612 字节，SHA-256 `17ca3cf779f6418a6ba87c82862921dce6e0b45967eac6b978a8870673261ede`，apksigner 校验 v2+v3 通过，APK 内资产与 RELEASE 副本三方一致） |
| 结论口径 | **不构成任何准入或有效性结论**：底层 18 个任务仍 0/18 准入，暴露的出现只是判定式恢复可判定的机械结果 |

详见 `REPORTS/audit/conf_regime_support_fix.md` 与 `REPORTS/audit/activation_intersection_discrepancy.md`。


## v1.1 — 2026-12-07 事后清理与审计缺陷修复

本节记录验收（Stage 8）之后、交付之前所做的**非研究结论性**变更。
研究结论、准入判定与 OOS 结果**未受影响**（见下方验证）。

### 1. 工作区清理（空间与可读性）

| 动作 | 释放 | 说明 |
|---|---|---|
| 删除 `.toolchain/jdk17.zip` | 182.3 MB | 下载压缩包，已解压后冗余；JDK 保留供重建使用 |
| 删除 `app/build/` | 196.8 MB | Gradle 中间产物与输出；`gradlew assembleDebug/assembleRelease` 可完整重建 |
| 删除 `CryptoRadar_2.0/DATA/processed/` | 13.5 MB | 因子/标签缓存；`run_models.py` 自动重建 |
| 删除 `D:\app` | 0.05 MB | 路径拼写错误遗留的工作区外目录 |
| 删除 28 个一次性脚手架脚本 | ~0.05 MB | `_patch*.py` / `_smoke.py` / `_collect*.py` 等，污染交付源码树 |
| **合计** | **约 389 MB** | 工作区 728 MB → **339 MB** |

所有删除均通过可恢复的回收站通道（`mavis-trash`）执行，**非永久删除**。

### 2. 归档（在清理前抢下）

- `app/build/outputs/mapping/release/mapping.txt`（43,145,259 字节）
  → `RELEASE/frozen_versions/r8-mapping-release.txt.gz`（3,114,026 字节，gzip）
  SHA-256 前缀 `60c462d35d929725`。
  理由：它是**已交付 release APK 的唯一反混淆依据**，随 `build/` 一起清掉将无法复现线上崩溃栈。

### 3. 审计缺陷修复

- **实验登记改为 append-only**：`SRC/pipeline/run_models.py` 原先每次重跑都整体覆写
  `experiment_registry.csv`，会连带抹掉其他阶段写入的行（本次即曾抹掉作废的 `OOS-v1` 行，
  需人工补回）。现改为按 `experiment_id` 合并覆盖、其余行保留。
  验证：重跑后登记表仍为 199 行（180 EVALUATED / 18 SELECTED / 1 VOID），VOID 行完好。

### 4. `.gitignore` 补强

新增 `/.toolchain/`、`/app/build/`、`/CryptoRadar_2.0/DATA/processed/`。
注意：仓库尚未 `git init`，现有忽略规则此前**并未生效**；`*.jks` 与 `keystore.properties`
必须在下一次 `git init` 前确认被忽略。

### 5. 清理后的可复现性验证

| 检查 | 结果 |
|---|---|
| 因子/标签缓存删除后自动重建 | PASS（6 个文件重建成功） |
| 18 个任务的选中模型、准入判定、OOS Brier 与清理前完全一致 | PASS（逐项相等，误差 < 1e-12） |
| 交付 APK 哈希未变 | PASS（release `0719826B…`、debug `9D4CDC7B…`） |
| 数据快照哈希未变 | PASS（原始 CSV 未触碰） |
| 登记表行数与内容 | PASS（199 行，VOID 行保留） |

### 6. 未决事项（仍需处理）

1. `.toolchain/`（303 MB 的 JDK）仍位于工作区内，建议迁到 `D:\toolchains\` 之类的项目外位置；
2. 工作区**仍未初始化 git**，研究产物缺少版本历史；
3. APK **未在设备/模拟器上运行验证**，只完成了编译、R8 打包与签名校验；
4. `REPORTS/post_study_diagnostics.md` 提出的 P0 评价框架改造尚未开始。

## v1.2 — 2026-12-07 评价框架 v2 与条件概率产品化

### 新增
- `SRC/analysis/conditional_stats.py`：regime 条件化历史概率引擎（702 行统计、259 个可用格，
  含 Wilson 95% CI 与有效独立事件数 n_eff）。
- `SRC/backtest/benchmarks.py`、`SRC/audit/attribution.py`、`SRC/pipeline/run_framework.py`：
  评价框架 v2（等暴露 / vol-target 基准、Newey-West alpha 归因、暴露地板、regime 分层）。
- `SPEC/evaluation_framework_v2_plan.md`、`REPORTS/framework_feasibility_spike.md`、
  `REPORTS/framework_v2_report.md`。
- App 研究快照页新增「历史条件概率（按当前 regime）」区块与 **regime v2**。

### 变更
- `SPEC/experiment_preregistration.md` 新增 **amendment A-04**（先于 v2 结果写入）。
- 因子层新增 `vol_30d_pct_rank_250d` / `vol_regime_v2` / `market_regime_v2`；
  regime v2 采用 250 日窗口，与 App 的 250 根日线一致，**实盘可复现**。
- `DATA/conditional_statistics.csv`、`RELEASE/conditional_statistics.json` 新增。
- `assets/research_bundle.json` 扩展至 148 KB（含 259 个条件概率格）。

### 关键结论（v2 框架）
- 10 个评估窗口中 **9 个退化**（平均暴露 0~2.8%，4 个窗口零成交），仅 1 个可比较；
- 可比较窗口的 alpha 95% CI 下界为负 → **FAIL**；
- 四维共振分**在下跌/震荡窗口有效**（rho +0.38~+0.54），上涨窗口接近无效 → 已产品化为条件概率表。

### 仍未决
决策层暴露地板与重新校准；regime 门控；实盘漂移监控；延长历史 / 改标签。

## v1.3 - 2026-12-07 工作区工程化整理（交接优化）

- 新增 **AGENTS.md**：人类与 AI 的唯一交接入口（边界、必读顺序、模块职责、复现流水线、
  文件位置索引、已踩过的坑）。
- 新增 **STATUS.md**：结论看板（当前状态、阶段判定、三个最关键数字、唯一被证明有价值的
  资产、当前不可做的事、下一步优先级）。
- **README.md** 重写：按角色给出「从哪里开始读」的入口表。
- 清理交付源码树中的 17 个一次性脚本（曾混入 SRC/pipeline、SRC/analysis 等目录）。
- 根 README.md 增加工作区路由头，指向两个协同项目。
- 交付清单重建：逐文件附 SHA-256。

### 背景结论（重跑后更新）

- 评价框架 v2 在启用 **regime 门控 + 暴露地板** 后，10 个评估窗口**全部退化**
  （门控在当前证据强度下几乎不触发，比较本身不成立）-> 门控阈值需在预注册前提下重新设计。
- 延长历史后 BTC/ETH 覆盖 2017-08-17 起 3521 根日线（9.3 年），90 天任务的样本门禁待重跑确认。
