# CryptoRadar App 2.1 变更记录

- 版本：`versionName = 2.1` / `versionCode = 18`；签名证书 SHA-256 `902dc47d…eaebc4dd`（v2+v3，可覆盖安装 2.0）。
- 领域层：新增 S1+ 统一参考引擎 `UnifiedTrendVolEngine`（混合波动率上限、±0.5% 迟滞持久化、200D 滤网、杠杆前 3σ 滞后尾部刹车 48h 且只禁加仓不清仓）、`PortfolioRiskPlanner`（总暴露 100% + ρ=1 波动率上界缩放 + 摩擦感知再平衡死区）、`CostAwareExecutionOverlay`（BigDecimal 刻度对齐、远端碎股向近端滚存、残余/执行比例暴露、净均价/净得、TWAP 提示）、`PitMarketNormalizer`（1Dutc/1Wutc、funding 周期年化、精度元数据）、`AdmissionGateEngine`（删除不可达统计倾斜层，仅研究健康与 Fail-Hold，不清仓）。
- UI：币卡新增 S1+ 参考上限与观察遥测声明；看板新增 `PortfolioRiskCard`；分批计算器卡追加成本感知估算；设置→持仓与纪律新增波动率上限/Maker-Taker/区域费率档；研究页新增快照健康与统计倾斜关闭声明。
- 持久化：DataStore 新增 `s1_states_json`、`s1_target_vol_ceiling`、`okx_account_region`、`execution_fill_mode`；无 Room 迁移。
- 边界：四维评分权重/阈值、独立 12 小时告警冷却、通知逻辑、只读 AI 与无下单/无私钥红线不变。
- 验证：`testDebugUnitTest` 171 项全绿；`lintRelease` 0 error；`assembleRelease` 成功（R8 + 资源压缩）；APK 2,396,016 字节，SHA-256 `dfb41fe02fc4e60785a1616f5a35e20341abd731fd74385b30e32020112bbba8`。
