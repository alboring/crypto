# CryptoRadar 工作区

| 项目 | 位置 | 入口 |
|---|---|---|
| CryptoRadar Android 应用 | app/ + docs/SPEC.md | AGENTS.md（应用侧约束）、docs/SPEC.md（SSOT） |
| 2.31 交付归档 | CryptoRadar_2.31/ | RELEASE/apk/app-release.apk、RELEASE/app_research_bundle.json、CHANGELOG.md、docs/2.31-账户轨迹.md |
| 2.3 历史归档 | CryptoRadar_2.3/ | 2.3 Release APK 与 CHANGELOG；AI v2 设计见 docs/2.3-AI-v2-重构.md |
| 2.2 历史归档 | CryptoRadar_2.2/ | 2.2 Release APK 与文档 |
| 2.1 历史归档 | CryptoRadar_2.1/ | 研究快照基准（与 App 内置资产字节一致的校验路径） |

应用内置的只读研究快照 `app/src/main/assets/research_bundle.json` 与
`CryptoRadar_2.1/RELEASE/app_research_bundle.json` 与 2.2 归档副本保持字节一致。
应用**不得反向修改研究参数**；研究结论未通过准入前，应用不得输出任何买入信号。

构建工具链：工作区内 JDK 位于 .toolchain/jdk17/（未做系统级安装）。

---

# CryptoRadar

Android 原生「底部共振」监测应用。核心行情功能本地执行、默认免 Key；无后端、无交易所私钥、无钱包连接、无下单接口。DeepSeek 风控审计为可选直连功能，只有用户填写自己的 API Key 后才启用。

- 包名：`com.cryptoradar.app`
- 技术栈：Kotlin + Jetpack Compose (Material 3, 固定暗色金融主题) + OkHttp/Retrofit + DataStore + Room + WorkManager
- `minSdk = 26` / `targetSdk = 36` / `compileSdk = 37`
- 图表全部由 Compose `Canvas` 原生绘制，不依赖第三方图表库

规范与验收基准见 [`docs/SPEC.md`](docs/SPEC.md)（Single Source of Truth）。

## 功能

| 模块 | 说明 |
|---|---|
| 雷达看板 | WebSocket 实时价格 / 24h 涨跌 / 资金费率、底部与顶部双评分、全市场评分雷达、90 日收盘价 + MA200 与当前挂单线原生图表 |
| 账户轨迹（2.31） | 总览展示本机记录的已估值合计曲线（24小时/7天/30天/全部），明确非完整净值、非收益；仅记录新鲜完整快照，未估值端点不计算变化；可显式清除本机账户历史 |
| 四维底部与顶部评分 | 底部机会与顶部过热各由 Mayer Multiple(30) + 日/周 Wilder RSI(14)(25) + 永续资金费率(25) + 恐慌贪婪指数(20) 构成 |
| 1m 急跌插针 | 单根 1m K 线开盘价至最低价跌幅超阈值时标记徽章并震动（阈值 1.0%–5.0%） |
| 分批抄底 / 止盈计算器 | 抄底 4 档金字塔方案；止盈按持仓生成 30/40/30% 三档（P0、P0×1.08、P0×1.15），均含汇总与一键复制 |
| 参数设置 | 底部与顶部独立报警阈值、插针阈值、REST/WSS 地址热切换、双评分测试报警 |
| 后台巡检 | WorkManager 每 15 分钟联网巡检，底部与顶部通知分别按币种独立冷却 12 小时 |
| 可选 DeepSeek 风控审计 | 用户主动审计实时指标与评分；后台仅在真实高优先级报警通过冷却后请求 `deepseek-chat` 并附加首句风险提示；无 Key 时绝不请求 |
| 信号复盘 | Room 保存阈值快照，通过 OKX 历史 K 线回填 7/30 日价格并计算胜率与平均盈亏比；保留 DataStore 预警记录并幂等导入 |

## 目录结构

```
app/src/main/java/com/cryptoradar/app/
├── CryptoRadarApplication.kt   # 手工依赖容器 AppContainer
├── MainActivity.kt
├── data/
│   ├── local/                  # DataStore 设置与 Room 信号快照 / 预警历史存储
│   ├── remote/                 # OkHttp/Retrofit、动态 Base URL 拦截器、重试、WS 客户端、流解析
│   └── repository/             # CryptoRadarRepository + DeepSeekRepository（org.json，无 Key 默认不调用）
├── domain/
│   ├── engine/                 # 纯函数算法（可完全单测）
│   └── model/
├── ui/                         # Compose 界面 + RadarViewModel
└── worker/                     # BottomMonitorWorker / BottomMonitorScheduler（含 7/30 日回填）
```

## 构建与验证

需要 JDK 17。

```bash
# 单元测试（当前 328 项；1 项真实 DeepSeek 冒烟无外部 Key 时跳过）
./gradlew testDebugUnitTest

# 静态检查（0 error）
./gradlew lintRelease

# 调试包
./gradlew assembleDebug

# 发布包（需先配置签名，见下）
./gradlew assembleRelease

# 仪器测试（需连接设备或模拟器）
./gradlew connectedDebugAndroidTest
```

产物：`app/build/outputs/apk/release/app-release.apk`

## 发布签名与密钥管理

> **密钥丢失 = 应用永久无法升级**（包名 + 签名双重绑定）。请务必离线备份至少两份。

签名凭据按以下顺序解析，**优先使用环境变量**：

```bash
export CRYPTORADAR_STORE_FILE=/secure/path/cryptoradar-release.jks
export CRYPTORADAR_STORE_PASSWORD='...'
export CRYPTORADAR_KEY_ALIAS=cryptoradar
export CRYPTORADAR_KEY_PASSWORD='...'
./gradlew assembleRelease
```

未设置环境变量时，回退读取项目根目录的 `keystore.properties`（模板见 `keystore.properties.example`）。

安全要求：

1. **JKS 与口令不得进入版本控制**，也不得放进聊天工具的传输目录。
2. `storePassword` 与 `keyPassword` 必须不同。
3. 上架 Google Play 时优先启用 **Play App Signing**，把上传密钥与发布密钥分离。
4. 签名方案：v2 + v3（`minSdk = 26`，v1 非必需）。

## 当前版本

- App **2.31**（`versionCode 21`）：账户轨迹 + 数据可信度加固，详见 [`docs/2.31-账户轨迹.md`](docs/2.31-账户轨迹.md)、[`CryptoRadar_2.31/CHANGELOG.md`](CryptoRadar_2.31/CHANGELOG.md) 与 `docs/SPEC.md §6.11`。
- 历史：2.3（`versionCode 20`，AI v2）、2.2（19）、2.1（18）。

## 已知待办

- 单币评分 Tab、计算器模式与 AI 审计模式尚未统一；审计可能不带当前计算器档位（计划下一版处理）。
- 账户轨迹目前按固定 720 点上限保存；高频波动下可覆盖的天数有限，计划升级为 24h/7d/30d 自适应桶。
- 5 个旧版 UI 文件（`RadarHomeScreen`、`SettingsScreen`、`MarketRadarRow`、`BottomBatchCalculatorSheet`、`PortfolioRiskCard`）已不再被入口引用，待清理。
- `targetSdk = 36` 落后 `compileSdk = 37`，Lint `OldTargetApi` 告警。升级前需在真机复测通知与前台服务行为。
- `android:screenOrientation="portrait"` 在 Android 16+ 会被系统忽略（大屏设备），界面已可正常旋转。
- 尚未在真机验证：网络切换重连、震动、通知权限弹窗、WorkManager 周期调度、ModalBottomSheet 交互。
