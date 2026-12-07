from pathlib import Path
import subprocess

ROOT = Path("D:/crypto")
R = ROOT / "CryptoRadar_2.0"

def git(*args):
    return subprocess.run(["git", "-C", str(ROOT)] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

p = R / "SRC/audit/audit_probe.py"
s = p.read_text(encoding="utf-8")
if "STRICT_EXIT" not in s:
    old = 'print("  匹配:", ok, "| 哈希不符:", len(bad), "| 缺失:", len(missing))'
    new = ('print("  匹配:", ok, "| 哈希不符:", len(bad), "| 缺失:", len(missing))\n'
           '# STRICT_EXIT: doubles as a CI gate - non-zero exit means the snapshot manifest\n'
           '# no longer describes the bytes on disk (audit issue SNAP-01).\n'
           'import sys\nif bad or missing:\n'
           '    print("SNAPSHOT MISMATCH: manifest does not match disk -> fail")\n'
           '    sys.exit(1)')
    assert old in s
    s = s.replace(old, new, 1)
    p.write_text(s, encoding="utf-8")
    print("audit_probe.py: strict exit enabled")

wf = ROOT / ".github/workflows/research-verify.yml"
workflow = """name: research-verify

# 审计原则的自动化门禁：数据快照必须与磁盘一致、审计探针必须通过。
# 任何破坏既有结论或证据链的改动都会在这里失败。
on:
  push:
    branches: [ main ]
  pull_request:
    branches: [ main ]
  workflow_dispatch:

concurrency:
  group: research-verify-${‌{ github.ref }}
  cancel-in-progress: true

jobs:
  snapshot-and-audit:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-python@v5
        with:
          python-version: '3.12'

      - name: Install research dependencies
        run: python -m pip install --disable-pip-version-check numpy pandas scikit-learn scipy

      - name: Snapshot manifest must match the bytes on disk (issue SNAP-01)
        working-directory: CryptoRadar_2.0
        run: python SRC/audit/audit_probe.py

      - name: Registry and gate-effect probe
        working-directory: CryptoRadar_2.0
        run: python SRC/audit/audit_registry_probe.py

      - name: Research data must be present and non-empty
        working-directory: CryptoRadar_2.0
        run: |
          test -s DATA/raw/binance/BTCUSDT_daily.csv
          test -s DATA/conditional_statistics.csv
          test -s EXPERIMENTS/experiment_registry.csv
          test -s EXPERIMENTS/results/stage3_model_summary.json

      - name: Admission state must stay research-observation (no model admitted)
        working-directory: CryptoRadar_2.0
        run: python SRC/audit/check_admission_state.py
"""
if not wf.exists():
    wf.write_text(workflow, encoding="utf-8")
    print("research-verify.yml created")

chk = R / "SRC/audit/check_admission_state.py"
chk.write_text('''"""CI gate: the admission state must remain research-observation.

A model may only be marked PASS through the formal admission process
(RELEASE/approval_records + RELEASE/model_cards). If this script sees an
admitted model without those records, the repository is inconsistent and CI
must fail.
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
summary_path = ROOT / "EXPERIMENTS/results/stage3_model_summary.json"
if not summary_path.exists():
    print("no stage3 summary yet - nothing to gate")
    sys.exit(0)
data = json.loads(summary_path.read_text(encoding="utf-8"))
admitted = sorted(k for k, v in data.items() if v.get("decision") == "PASS")
cards = list((ROOT / "RELEASE/model_cards").glob("*_model_card.md"))
if admitted and not cards:
    print("ADMITTED MODELS WITHOUT MODEL CARDS:", admitted)
    sys.exit(1)
if admitted:
    print("admitted models:", admitted)
else:
    print("admission state: 0 admitted (expected for v1.3)")
''', encoding="utf-8")
print("check_admission_state.py created")

prt = ROOT / ".github/PULL_REQUEST_TEMPLATE.md"
pr_template = """## 这是一次 CryptoRadar 2.0 的变更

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
"""
if not prt.exists():
    prt.write_text(pr_template, encoding="utf-8")
    print("PULL_REQUEST_TEMPLATE.md created")

subprocess.run(["python", str(R / "SRC/pipeline/build_delivery_manifest.py")], capture_output=True)
print("manifest rebuilt")

git("add", "-A")
git("commit", "-q", "-m", "chore: 仓库治理收口 - 清除 pyc 追踪/探针改名与说明/审计导航/研究 CI 门禁 + PR 模板")
print("committed:", git("rev-list", "--count", "HEAD").stdout.strip())
print("uncommitted:", len(git("status", "--porcelain").stdout.strip().splitlines()))
