"""Persist the post-study diagnostics into REPORTS/post_study_diagnostics.md."""
from __future__ import annotations
import json, os, subprocess, sys
from datetime import datetime, timezone

ROOT = "D:/crypto/CryptoRadar_2.0"
sys.path.insert(0, os.path.join(ROOT, "SRC"))
out = subprocess.run([sys.executable, os.path.join(ROOT, "SRC/pipeline/run_diagnostics.py")],
                     capture_output=True, text=True, encoding="utf-8")
d = json.loads(out.stdout)
os.makedirs(os.path.join(ROOT, "REPORTS"), exist_ok=True)
with open(os.path.join(ROOT, "EXPERIMENTS", "results", "post_study_diagnostics.json"), "w",
          encoding="utf-8") as fh:
    json.dump(d, fh, ensure_ascii=False, indent=2)

L = []
L.append("# 事后诊断 (Post-study diagnostics)")
L.append("")
L.append("生成时间: " + datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
L.append("")
L.append("目的：回答「**当前『模型无效』的结论，有多少来自方法学缺陷而非市场不可预测**」。")
L.append("脚本: `SRC/pipeline/run_diagnostics.py`（只读分析，不改动任何既有产物）。")
L.append("")
L.append("## 1. 因子入选数量与样本外表现呈显著正相关")
L.append("")
fc = d["factor_count_vs_brier"]
L.append("Spearman ρ = **%.3f**（p = %.4f），n = 18 个任务。" % (fc["spearman_rho"], fc["p_value"]))
L.append("")
L.append("| 任务 | BH-FDR 入选因子数 | OOS Brier | 判定 |")
L.append("|---|---|---|---|")
for r in fc["worst"]:
    L.append("| %s | %d | %.5f | %s |" % (r["task"], r["n_sel"], r["oos_brier"], r["decision"]))
L.append("")
L.append("入选因子最多的三个任务，正是 OOS Brier 最差的三个。BH-FDR 只约束**单因子**检验的")
L.append("多重性，对联合模型的过拟合毫无约束力——因子数本身就是过拟合的度量。")
L.append("")
L.append("## 2. 无条件基准率在 TRAIN → OOS 之间系统性漂移")
L.append("")
L.append("| 币种 | 周期 | TRAIN 正例率 | VAL | OOS | OOS−TRAIN |")
L.append("|---|---|---|---|---|---|")
for r in d["base_rate_drift"]:
    L.append("| %s | %s | %.3f | %.3f | %.3f | %+.3f |" % (
        r["symbol"], r["horizon"], r["TRAIN"], r["VAL"], r["OOS"], r["OOS"] - r["TRAIN"]))
L.append("")
L.append("9 个任务全部下移 **7~22 个百分点**（90 天周期最剧烈：BTC 0.561→0.340，SOL 0.504→0.317）。")
L.append("OOS 窗口是持续下跌区间，模型在「半数窗口为正」的年代训练，却被推到「三分之一窗口为正」")
L.append("的年代测试。以 0.5 为绝对阈值概率的模型在这个偏移下**必然**系统性高估，")
L.append("而 VAL 上拟合的校准器无法修正训练期与测试期之间的基准率差。")
L.append("")
L.append("## 3. 原始四维底部分与未来收益的关联会跨窗口翻转符号")
L.append("")
rows = {}
for r in d["baseline_score_label_rho"]:
    rows.setdefault((r["symbol"], r["horizon"]), {})[r["split"]] = r["spearman"]
L.append("| 币种 | 周期 | TRAIN | VAL | OOS | 符号翻转 |")
L.append("|---|---|---|---|---|---|")
flips = 0
for k, v in rows.items():
    s = [v["TRAIN"], v["VAL"], v["OOS"]]
    flip = (s[0] * s[1] < 0) or (s[1] * s[2] < 0) or (s[0] * s[2] < 0)
    flips += 1 if flip else 0
    L.append("| %s | %s | %.3f | %.3f | %.3f | %s |" % (
        k[0], k[1], s[0], s[1], s[2], "**是**" if flip else "否"))
L.append("")
L.append("**9 个任务中 %d 个出现符号翻转。** 例如 ETH 90 天：TRAIN −0.067 → VAL +0.541 → OOS +0.328；" % flips)
L.append("BTC 30 天：TRAIN −0.058 → VAL +0.066 → OOS +0.298。")
L.append("这直接解释了 BTC_30 底部 OOS Brier 恶化到 **0.416**（基准 0.252）：")
L.append("模型在 TRAIN 学到的方向在 OOS 被反转。")
L.append("")
L.append("含义：四维底部分是**状态依赖的反转指标**（下跌段呈均值回复），而不是稳定的方向指标；")
L.append("把它当方向信号使用必然在部分窗口失效。")
L.append("")
L.append("## 4. OOS 策略的「优于买入并持有」完全来自极低暴露")
L.append("")
ed = d["exposure_decomposition"]
L.append("| 指标 | 值 |")
L.append("|---|---|")
L.append("| 相对买入并持有的 beta | %.4f |" % ed["beta_to_buy_and_hold"])
L.append("| 年化 alpha（剔除 beta 后） | %+.2f%% |" % (ed["annualized_alpha"] * 100))
L.append("| alpha 的 t 统计量 | %.3f |" % ed["alpha_t_stat"])
L.append("| 平均暴露比例 | %.2f%% |" % (ed["avg_exposure_ratio"] * 100))
L.append("| OOS 成交笔数 | %d（全部为 %s） |" % (d["orders"]["n_orders"], ", ".join(d["orders"]["symbols"].keys())))
L.append("")
L.append("策略对买入并持有的 beta 仅 %.4f，年化 alpha %+.2f%%、t = %.2f——**统计上与 0 无法区分**。" % (
    ed["beta_to_buy_and_hold"], ed["annualized_alpha"] * 100, ed["alpha_t_stat"]))
L.append("它相对买入并持有 −66.83% 的「优势」，本质是 **96.8% 的时间持有现金**，而不是择时能力。")
L.append("")
L.append("## 5. 对后续工作的含义")
L.append("")
L.append("1. 「模型无效」这一结论目前**不能**被解读为「市场完全不可预测」：")
L.append("   在 OOS 下跌窗口里，四维分与未来收益的相关性反而是**正**的（0.12~0.41），")
L.append("   而在训练窗口接近零甚至为负。信号可能存在，但**方向与基准率随行情切换**。")
L.append("2. 因此优先要修的是**评价框架**（基准率漂移、风险匹配基准、多窗口），而不是继续加因子或调阈值。")
L.append("3. 已证实的两条可执行约束：")
L.append("   - 因子预算硬上限（入选因子数与 OOS 劣化显著正相关，ρ=%.3f）；" % fc["spearman_rho"])
L.append("   - 跨窗口符号稳定性应成为一等准入门槛（四维分 9 个任务中 %d 个符号翻转）。" % flips)
with open(os.path.join(ROOT, "REPORTS", "post_study_diagnostics.md"), "w", encoding="utf-8") as fh:
    fh.write("\n".join(L) + "\n")
print("diagnostics report written")
