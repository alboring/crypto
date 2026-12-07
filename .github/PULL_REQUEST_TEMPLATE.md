## 这是一次 CryptoRadar 2.0 的变更

**先确认（缺一不可）**：
- [ ] 若涉及新实验：已在 SPEC/experiment_preregistration.md 追加 amendment（先登记，后运行）
- [ ] 未降低任何 PASS 门槛（SPEC/experiment_preregistration.md §17）
- [ ] 未把已使用的评估窗口重新包装为独立测试集
- [ ] 未删除或覆盖任何历史 FAIL / VOID 记录
- [ ] 数据快照清单与磁盘字节一致（python SRC/audit/audit_probe.py 通过）
- [ ] 未改动四维模型的定义 / 阈值 / 权重

**变更类型**：数据层 / 特征标签 / 模型校准 / 决策层 / 评价框架 / Android 只读展示 / 文档审计

**必须附上**：
1. 影响的实验 ID 与 run_id
2. 改动前后关键数字对比（含文件路径与行号）
3. 复现命令与输出（种子 20261207）
4. 对准入判定的影响（无 / 需重跑 / 已重跑）

> 门禁：research-verify 工作流会检查快照一致性、探针通过、准入状态仍为研究观察。
> 若本次变更故意产生了已准入模型，请同步更新 RELEASE/approval_records/ 与 RELEASE/model_cards/。
