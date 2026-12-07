# APK MVP 报告 (Stage 9)

结论：**PASS**（只读研究快照页 + AI 只读审计已实现并成功构建）
边界：App **不改变任何模型规则**，**不产生任何买入信号**，**不具备自动交易权限**。

---

## 1. 实现内容

| 项 | 内容 |
|---|---|
| 新增页面 | 底部导航「研究快照」（`RadarDestination.RESEARCH`） |
| 数据载荷 | `app/src/main/assets/research_bundle.json`（46,096 字节，已确认打包进 APK） |
| 生成方式 | `SRC/pipeline/run_app_bundle.py`（读取冻结的研究产物，只读） |
| 解析 | `data/local/ResearchBundle.kt`，**仅 org.json**，未引入反射式 DTO、未新增网络依赖 |
| UI | `ui/ResearchScreen.kt`，沿用既有视觉令牌（背景 `#0B0E14`、卡片 `#131722`、模态 `#1C2230`、1dp 6% 白描边、零卡片高度、`tnum` 表格数字） |
| AI | `DeepSeekRepository.researchAudit` + `RadarViewModel.requestResearchAudit` |

## 2. 页面内容（全部只读）

1. **准入横幅**：固定显示「研究观察状态：未准入 - 不产生买入信号」，并列出
   准入 0 / 拒绝 10 / 证据不足 8 与策略判定 FAIL。横幅是布局的一部分，
   因此未准入模型**不可能**被读成买入建议。
2. **版本追踪**：生成时间、规则版本（prereg_v1.0 + A-01/A-02/A-03）、数据快照 ID 与 SHA、
   研究配置 SHA、预注册 SHA、信号输出与自动交易开关（均为关闭）。
3. **币种卡片**（BTC / ETH / SOL）：市场状态、四维底部分与顶部分、数据质量、周期方向一致度、
   **Confidence 四分量拆解**（数据完整度 / 概率校准置信度 / 模型不确定性 / 市场状态支持度 + 综合值）。
4. **7/30/90 天独立预测**：每个周期一行独立展示 P_positive、P_negative、预期净收益、预期回撤、
   尾部风险、**概率口径**（校准概率 / 原始模型分数）、模型 ID、准入判定、
   OOS Brier 与无条件基准对比、OOS 有效独立事件数。
5. **冻结决策层**：分批方案（B4）、仓位权重（g11）、风险预算（单币 25% / 总仓位 60% / 现金 10% /
   单次追加 10% / 组合回撤 25%），明确标注为研究用、非交易指令。
6. **准入结果总览**：18 个独立任务的模型、OOS Brier vs 基准、ECE 与判定。
7. **样本外结果**：策略与三个基准的收益 / 回撤 / Sharpe / 成交 / 违规数，以及三档成本敏感性。
8. **信号与决策历史**：最近预测记录、决策记录、冲突处理记录。
9. **AI 只读审计**：可选按钮，仅在用户已配置 DeepSeek Key 时可用。

## 3. AI 权限边界（与既有 SPEC §2.5 一致）

系统提示固定声明：

- **允许**：读取快照、解释指标含义、检查数据异常与逻辑冲突、总结历史表现、提出待研究假设；
- **禁止**：给出下单建议、修改预测结果、修改用户仓位与持仓成本、修改模型权重 / 阈值 / 策略配置、
  把未准入模型描述为可用买入信号；
- 用户个人交易纪律仍以**最高优先级**注入系统提示；
- 请求使用 `response_format: json_object`，解析 `discipline_check` 与 `counter_evidence`，
  格式异常显示为可见错误；
- AI 输出**只以文本展示**，不写回任何预测、仓位或配置；研究快照是只读资产。

## 4. 对既有功能的影响（零回归）

- 底部四维评分、顶部四维评分、12 小时独立冷却、告警阈值、批量计算器、闪崩检测、
  WebSocket 生命周期、通知权限流程**全部未改动**；
- 新增代码均为**追加式**：新的数据类、新的页面、新的导航项、ViewModel 新增三个状态字段
  与一个新函数、Repository 新增一个方法；
- 未新增任何下单、撮合、钱包或密钥接口；未新增网络域名。

## 5. 构建与验证

| 项 | 结果 |
|---|---|
| JDK | OpenJDK 17.0.21.1（项目内 `.toolchain/`，**未做系统级安装**，未改 PATH/注册表） |
| 构建 | `gradlew :app:assembleDebug` → **BUILD SUCCESSFUL**（2m18s，39 tasks） |
| 产物 | `app/build/outputs/apk/debug/app-debug.apk`（14,420,464 字节） |
| APK SHA-256 | `9D4CDC7B1697BA7E36652712E7DD03A16F5678C3969D687B87AB223CDA28C90E` |
| 资产校验 | APK 内含 `assets/research_bundle.json`（46,096 字节）✓ |
| 编译告警 | 1 条（已修复：审计回调中的未使用表达式） |
| Release 变体 | `gradlew :app:assembleRelease` → **BUILD SUCCESSFUL**（4m12s，53 tasks）；`app/build/outputs/apk/release/app-release.apk`（2,222,844 字节，R8 开启 + 资源压缩开启 + 已签名，SHA-256 `0719826BB9E3D2614477494FEC10DC92F4ED1B40F534CF4E0F5086326B0D2154`）；已确认 APK 内含 `assets/research_bundle.json`（46,096 字节） |

构建环境说明：本机原先没有任何 JDK，且 Android Studio 的 JBR 不存在。
为完成 Stage 9 的构建验证，已从可达镜像下载 Temurin OpenJDK 17 并解压到**项目工作区内的**
`.toolchain/jdk17/`（约 191 MB），仅通过 `JAVA_HOME` 指向该目录使用，**未安装到系统、
未修改注册表、未修改全局 PATH**。

## 6. Stage 9 准出判定

| 准出条件 | 判定 |
|---|---|
| 可追溯展示（预测 / 决策 / 冲突 / 版本） | **PASS** |
| AI 只读审计 | **PASS** |
| 不改变模型规则 | **PASS**（四维基线与研究参数零改动） |
| 不具备自动交易权限 | **PASS**（无下单接口，信号输出开关为 false） |
| 未准入状态显式可见 | **PASS**（横幅 + 每任务判定 + 概率口径标注） |

**Stage 9 = PASS**
