# CryptoRadar App 2.2 变更记录（可靠性版本）

- 版本：`versionName = 2.2` / `versionCode = 19`；签名沿用 `cryptoradar-release.jks`（v2+v3，证书 SHA-256 `902dc47d…eab4dd`，可覆盖 2.1）。
- P0-A 研究快照：拆分任务级原始 PASS / 策略门禁准入模型数 / 产品信号开关；`BUNDLE_INVALID`；0–7/8–30/>30 天时效分级；哈希/范围/未来时间/权限一致性校验；provenance 标注快照消费端与不可独立重建。
- P0-B 数据质量：`DataQualityStatus/Reason` 与 `MarketDataHealthEngine`；价格 45s、UTC 闭合 K 线、funding fallbackZero ≠ 真实 0、F&G 时间与 BTC-only、精度元数据缺失披露；`isUsableForSizing=false` 保留上次有效 S1+ 不更新不清零；看板新增 `DataQualityCard`。
- P0-C S1+ 内核：引擎 `S1_PLUS_V2_2`；拒绝非法/乱序/重复输入；`SigmaEffBasis` 四分支披露；状态带版本（2.1 兼容、未知版本忽略）；随机不变量、确定性、时区测试。
- P0-D 组合风险：`buildAssetRebalancePlan` 逐资产 delta 与 `HOLD/ADD_REFERENCE/ADD_BLOCKED/REDUCE_ONLY/DATA_HOLD`；单资产刹车不可被组合净变化绕过；无逐资产持仓标记 `ASSET_ALLOCATION_UNKNOWN`；`PortfolioRiskCard` 展示逐资产动作。
- P0-E 输入校验：`PositionInputValidator` 严格解析；成本价 >0；超预算默认拒绝并可显式允许；逐资产持仓合计一致校验；设置页本地来源/最后修改时间与逐币持仓输入。
- P1 Room：`risk_audit_events` 新表 + `MIGRATION_4_5` + schema 5；2000 条界限；状态切换/研究无效/持仓编辑/成本参数事件；JSON/CSV 本地导出（不含 Key/纪律/账户）；`RoomMigrationTest` 使用真实 v4 schema（设备未运行，NOT_VERIFIED）。
- P1 历史统计：告警快照待到期/完成/放弃/回填失败计数；Wilson 95% 区间与方向命中率口径声明（非策略收益率、未扣成本、非成交回放）。
- P1 AI：研究上下文注入权限分离/哈希/时效/违规；快照加入数据时间与质量；提示词禁止把任务级 PASS 写成整体准入。
- CI：`scripts/verify_release.py`、PR CI、Release Verify（可选 Secrets 签名）、独立 nightly/manual Android Device Checks。
- 验证：`testDebugUnitTest` 209 全绿；`lintRelease` 0 error；`assembleRelease`/`assembleDebugAndroidTest` 成功；APK 2,444,900 字节，SHA-256 `90e6e61916724c7be4fa968963e67f8e3305e3c4888399ac315496aded452f8e`；内置研究包与归档一致（`8cbaab0f…18b00d`）。
- 未验证（NOT_VERIFIED）：真机/模拟器 `connectedDebugAndroidTest`、2.1→2.2 真机覆盖安装、GitHub Actions 实际运行；本地无设备，CI 未触发远端。
- 红线保持：无后端/私钥/钱包/下单/账户 API；四维评分权重与阈值、12h 独立告警冷却与通知逻辑未改。
