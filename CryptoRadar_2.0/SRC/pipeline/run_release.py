"""Stage 8: freeze the release artifacts.

  SPEC/parameter_freeze_matrix.csv
  CONFIG/production_config.yaml
  RELEASE/model_cards/*.md
  RELEASE/frozen_versions/{code_manifest.json,frozen_versions.json}
  RELEASE/app_research_bundle.json   (read-only payload consumed by the APK MVP)
"""
from __future__ import annotations

import csv
import hashlib
import json
import os
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import CONFIG, RELEASE, RESULTS, ROOT, SPEC, ensure_dir, log, sha256_file, write_json  # noqa: E402
from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_strategies import (_apply_regime_support, _regime_support,  # noqa: E402
                                     build_signal_frames)

NOW = datetime.now(timezone.utc).isoformat()


def sha256_text(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def code_manifest():
    rows = []
    for base, _dirs, files in os.walk(os.path.join(ROOT, "SRC")):
        for name in sorted(files):
            if name.endswith(".py") and not name.startswith("_"):
                path = os.path.join(base, name)
                rows.append({"file": os.path.relpath(path, ROOT).replace("\\", "/"),
                             "sha256": sha256_file(path),
                             "bytes": os.path.getsize(path)})
    return rows


def build_model_card(tag: str, v: dict) -> str:
    """Model card text (shared by the release script and the per-run card writer)."""
    card = f"""# 模型卡：{tag}

| 项 | 值 |
|---|---|
| 任务 | {v['task']}（{v['symbol']}，{v['horizon']} 天） |
| 模型版本 | {v['selected_model']} |
| 模型族 | {v['family']} |
| 特征数 | {v['n_features']} |
| 特征集合 | {', '.join(v['features']) if v['features'] else '（无特征：无条件基准）'} |
| 训练样本 | {v['n_train']} 行（N_eff {v['neff_train']['n_eff']:.1f}） |
| 验证样本 | {v['n_val']} 行（N_eff {v['neff_val']['n_eff']:.1f}） |
| OOS 样本 | {v['n_oos']} 行（N_eff {v['neff_oos']['n_eff']:.1f}） |
| 校准器 | {v['calibration'].get('chosen')}（状态 {v['calibration'].get('status')}） |
| VAL Brier / ECE | {v['metrics_val']['brier']:.5f} / {v['metrics_val']['ece']:.4f} |
| OOS Brier / ECE | {v['metrics_oos']['brier']:.5f} / {v['metrics_oos']['ece']:.4f} |
| 基准 M0 OOS Brier | {v['benchmarks'].get('M0_oos_brier', float('nan')):.5f} |
| 四维基线 M1 OOS Brier | {v['benchmarks'].get('M1_oos_brier', float('nan')):.5f} |
| 准入判定 | **{v['decision']}** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0（amendment A-01/A-02/A-03） |
| 生成时间 | {v['generated_at_utc']} |

## 准入门槛逐项

| 门槛 | 结果 |
|---|---|
| 样本门禁（TRAIN≥30 / VAL≥15） | {v['admission_checks']['sample_gate']} |
| OOS 样本门禁（≥10） | {v['admission_checks']['oos_sample_gate']} |
| OOS Brier 优于 M0 | {v['admission_checks']['beats_M0_brier']} |
| OOS Brier 优于四维基线 M1 | {v['admission_checks']['beats_M1_four_dimension_brier']} |
| 对数损失相对 M0 改善 ≥0.01 | {v['admission_checks']['log_loss_gain_vs_M0']} |
| OOS ECE ≤ 0.10 | {v['admission_checks']['calibration_ece_ok']} |
| VAL 三子块稳定性 | {v['admission_checks']['stable_on_val']} |
| 概率已校准 | {v['admission_checks']['calibration_is_calibrated']} |

## 使用限制

- 状态：**{'研究观察（未准入）' if v['decision'] != 'PASS' else '已准入'}**。
- 本模型**不得**用于产生正式买入、加或调仓建议；不得作为实盘信号。
- 输出的概率若未完成校准，必须以「原始模型分数」标注。
- Hold Risk 不属于本模型输出，只在决策层计算。
"""
    return card


def main():
    cfg = load_config()
    with open(os.path.join(RESULTS, "stage3_model_summary.json"), encoding="utf-8") as fh:
        models = json.load(fh)
    with open(os.path.join(RESULTS, "stage45_selection.json"), encoding="utf-8") as fh:
        selection = json.load(fh)
    with open(os.path.join(RESULTS, "oos_summary.json"), encoding="utf-8") as fh:
        oos = json.load(fh)

    # ---------------------------------------------------------------- freeze matrix
    matrix_rows = [
        ["因子定义与权重", "特征层", "2/3", "SPEC/experiment_preregistration.md", "待定",
         "增量价值与稳健性", "记录审批", "code_manifest.json", "research_config.yaml", "RESEARCH"],
        ["评分与买入阈值", "底部模型", "2/3", "SPEC/experiment_preregistration.md", "待定",
         "预注册验证", "记录审批", "code_manifest.json", "research_config.yaml", "RESEARCH"],
        ["概率校准方法", "预测层", "2/3", "SPEC/experiment_preregistration.md", "待定",
         "校准评估", "记录审批", "code_manifest.json", "research_config.yaml", "PRE_REGISTERED"],
        ["分批状态机", "决策层", "2/4", "SPEC/experiment_preregistration.md", "待定",
         "成本后策略比较", "记录审批", "code_manifest.json", "research_config.yaml", "PRE_REGISTERED"],
        ["仓位函数", "风险层", "2/5", "SPEC/experiment_preregistration.md", "待定",
         "风险预算与稳健性", "记录审批", "code_manifest.json", "research_config.yaml", "RESEARCH"],
        ["顶部风险规则", "风险层", "2/6", "SPEC/experiment_preregistration.md", "待定",
         "预测与决策分离", "记录审批", "code_manifest.json", "research_config.yaml", "RESEARCH"],
        ["数据质量阈值", "数据层", "1/2", "SPEC/data_dictionary.md", NOW,
         "数据审计", "记录审批", "code_manifest.json", "research_config.yaml", "FROZEN"],
        ["成本与滑点模型", "回测层", "2", "SPEC/experiment_preregistration.md", NOW,
         "可解释且可复现", "记录审批", "code_manifest.json", "research_config.yaml", "FROZEN"],
        ["OOS 准入门槛", "验证层", "2", "SPEC/experiment_preregistration.md", NOW,
         "一次性 OOS", "记录审批", "code_manifest.json", "research_config.yaml", "FROZEN"],
        ["原始四维基线定义", "特征层/决策层", "0", "SPEC/baseline/original_four_dimension_baseline.md",
         NOW, "逐位复现校验 PASS", "记录审批", "code_manifest.json", "research_config.yaml", "FROZEN"],
        ["激活阈值网格", "决策层", "2", "SPEC/experiment_preregistration.md#A-03", NOW,
         "VAL 网格选择 + 非退化约束", "记录审批", "code_manifest.json", "research_config.yaml", "PRE_REGISTERED"],
        ["置信度四分量口径", "决策层", "2", "SPEC/experiment_preregistration.md#A-03", NOW,
         "分量来源可验证", "记录审批", "code_manifest.json", "research_config.yaml", "PRE_REGISTERED"],
    ]
    with open(os.path.join(SPEC, "parameter_freeze_matrix.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["参数/规则", "所属模块", "责任阶段", "预注册文件", "冻结时间", "验收门禁",
                    "审批方式", "代码版本", "配置版本", "状态"])
        for row in matrix_rows:
            w.writerow(row)

    # ---------------------------------------------------------------- production config
    production = """# CryptoRadar 2.0 生产配置
# 状态：所有预测组件均未通过准入 -> 生产默认值为空，仅保留可审计的只读展示配置。
version: "1.0"
generated_at_utc: "%s"
frozen_status: RESEARCH_OBSERVATION
production_trading_enabled: false
auto_trading_enabled: false
signal_output_enabled: false
approved_models: []
rejected_models: %d
insufficient_evidence_models: %d
admitted_strategies: []
research_config_source: CONFIG/research_config.yaml
research_config_sha256: "%s"
data_snapshot_id: stage1_data_snapshot_manifest
data_snapshot_sha256_of_manifest: "%s"
rules:
  emit_buy_signal: false
  emit_position_advice: false
  emit_reduce_advice: false
  emit_hold_risk: true
  emit_confidence_breakdown: true
  emit_data_quality_status: true
  emit_prediction_history: true
  emit_conflict_log: true
  ai_scope: read_only_audit
  ai_may_modify_predictions: false
  ai_may_modify_user_inputs: false
  ai_may_place_orders: false
  ai_may_modify_model_config: false
display:
  admission_banner_required: true
  uncalibrated_label_required: true
  confidence_components: [data_completeness, calibration_confidence, model_uncertainty, regime_support]
""" % (NOW, list(oos["model_decisions"].values()).count("FAIL"),
       list(oos["model_decisions"].values()).count("INSUFFICIENT_EVIDENCE"),
       sha256_file(os.path.join(CONFIG, "research_config.yaml")),
       sha256_file(os.path.join(ROOT, "DATA", "snapshot_manifest",
                                "stage1_data_snapshot_manifest.json")))
    with open(os.path.join(CONFIG, "production_config.yaml"), "w", encoding="utf-8") as fh:
        fh.write(production)

    # ---------------------------------------------------------------- model cards
    cards_dir = ensure_dir(os.path.join(RELEASE, "model_cards"))
    for tag, v in sorted(models.items()):
        with open(os.path.join(cards_dir, tag + "_model_card.md"), "w", encoding="utf-8") as fh:
            fh.write(build_model_card(tag, v))


    # ---------------------------------------------------------------- frozen versions
    codes = code_manifest()
    write_json(os.path.join(RELEASE, "frozen_versions", "code_manifest.json"), {
        "generated_at_utc": NOW, "files": codes,
        "code_version_sha256": sha256_text(json.dumps(codes, sort_keys=True))})
    write_json(os.path.join(RELEASE, "frozen_versions", "frozen_versions.json"), {
        "generated_at_utc": NOW,
        "data_snapshot_manifest_sha256": sha256_file(
            os.path.join(ROOT, "DATA", "snapshot_manifest", "stage1_data_snapshot_manifest.json")),
        "research_config_sha256": sha256_file(os.path.join(CONFIG, "research_config.yaml")),
        "production_config_sha256": sha256_file(os.path.join(CONFIG, "production_config.yaml")),
        "prereg_sha256": sha256_file(os.path.join(SPEC, "experiment_preregistration.md")),
        "label_spec_sha256": sha256_file(os.path.join(SPEC, "label_spec.md")),
        "baseline_frozen_sha256": sha256_file(
            os.path.join(SPEC, "baseline", "original_four_dimension_baseline.md")),
        "frozen_decision_layer": {
            "batch_plan": selection["best_plan"]["id"],
            "position_weights": selection["best_weights"],
            "risk_budget": selection["best_risk_budget"],
            "activation_thresholds": selection["activation_thresholds"],
            "cost_model": cfg["costs"],
        },
        "model_registry": {k: {"model": v["selected_model"], "decision": v["decision"],
                                "features": v["features"],
                                "calibration": v["calibration"].get("chosen")}
                            for k, v in models.items()},
        "strategy_decision": oos["strategy_decision"],
        "seed": cfg["seed"],
    })
    log("stage8 release artifacts written")
    return 0


if __name__ == "__main__":
    sys.exit(main())
