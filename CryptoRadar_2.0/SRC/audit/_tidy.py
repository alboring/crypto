from pathlib import Path
import subprocess, os

ROOT = Path("D:/crypto")
R = ROOT / "CryptoRadar_2.0"

def git(*args):
    return subprocess.run(["git", "-C", str(ROOT)] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

# --- 1) .gitignore: general python cache rules -------------------------------------
gi = ROOT / ".gitignore"
t = gi.read_text(encoding="utf-8")
if "__pycache__/" not in t:
    t = t.rstrip("\n") + "\n\n# Python bytecode caches (never commit)\n__pycache__/\n*.pyc\n*.pyo\n"
    gi.write_text(t, encoding="utf-8")
    print("gitignore: __pycache__ rules added")

# --- 2) untrack the committed .pyc files -------------------------------------------
out = git("ls-files", "--", "*.pyc").stdout.split()
if out:
    git("rm", "-r", "--cached", "--quiet", *out)
    print("untracked", len(out), "*.pyc files from the index")

# --- 3) rename the second probe to a meaningful name ------------------------------
old = R / "SRC/audit/audit_probe2.py"
new = R / "SRC/audit/audit_registry_probe.py"
if old.exists() and not new.exists():
    old.rename(new)
    print("renamed audit_probe2.py -> audit_registry_probe.py")

# --- 4) update references in the audit docs ---------------------------------------
for path in list((R / "REPORTS/audit").glob("*.md")) + [R / "SPEC/preregistration_v2_draft.md",
                                                      R / "STATUS.md"]:
    if not path.exists():
        continue
    s = path.read_text(encoding="utf-8")
    if "audit_probe2.py" in s:
        path.write_text(s.replace("audit_probe2.py", "audit_registry_probe.py"), encoding="utf-8")
        print("updated refs in", path.name)

# --- 5) SRC/audit/README.md --------------------------------------------------------
audit_readme = """# SRC/audit - 审计与归因层

| 文件 | 作用 |
|---|---|
| `audit_probe.py` | **数据快照与制品一致性探针**（只读）：重算 `DATA/raw/**` 的 SHA-256 与快照清单比对、原始日线实际覆盖、登记表行数与状态分布、当前模型结果与报告表格抽样对照、门控表覆盖范围。审计报告中的 SNAP-01 / REPORT-01 / REG-01 等结论均由它产出。 |
| `audit_registry_probe.py` | **登记表与门控效果探针**（只读）：experiment_id 重复与两轮 SELECTED 混存、SELECTED 时间分布、framework v2 逐窗暴露与成交、门控表 scope 构成与关键阈值行号。 |
| `attribution.py` | alpha 归因：Newey-West(10) 回归、beta、alpha 的 95% CI、暴露分解。 |
| `statistics.py` | 过拟合控制：Deflated Sharpe Ratio、White Reality Check、CSCV-PBO。 |

## 用法

```powershell
cd D:\crypto\CryptoRadar_2.0
python SRC\audit\audit_probe.py            # 快照/制品一致性
python SRC\audit\audit_registry_probe.py  # 登记表与门控效果
```

两个探针都是**只读**的：不写任何文件、不改动实验产物，可随时重跑复现审计结论。

> 审计报告：`REPORTS/audit/01_audit_report.md`；问题登记册：`REPORTS/audit/02_issue_register.md`。
"""
(R / "SRC/audit/README.md").write_text(audit_readme, encoding="utf-8")
print("SRC/audit/README.md written")

# --- 6) research README: audit & governance section --------------------------------
rd = R / "README.md"
s = rd.read_text(encoding="utf-8")
if "REPORTS/audit" not in s:
    s = s.replace("## 目录", """## 审计与治理（先读 STATUS）

| 交付物 | 位置 |
|---|---|
| **结论看板**（含审计状态横幅） | `STATUS.md` |
| **独立审计**（6 份：报告/问题登记册/能力评估/下一阶段方案/任务清单/索引） | `REPORTS/audit/` |
| **新版预注册草案**（未生效，A-07…A-11） | `SPEC/preregistration_v2_draft.md` |
| 只读取证探针 | `SRC/audit/README.md` |

> 2026-12-07 独立审计判定：现有报告处于**证据链待修复**状态（快照哈希失效、报告早于最后一次重训、
> 门控使用含评估窗口的全样本统计、VAL 与 OOS 之间隔离带方向错误）。
> 修复清单见 `REPORTS/audit/05_task_backlog.md`；**在修复前，报告数字仅作历史记录，不得用于准入或投资判断。**

## 目录""", 1)
    rd.write_text(s, encoding="utf-8")
    print("research README: audit section added")

# --- 7) root README: audit entry in the workspace routing -------------------------
rr = ROOT / "README.md"
s2 = rr.read_text(encoding="utf-8")
if "REPORTS/audit" not in s2:
    s2 = s2.replace("| CryptoRadar 2.0 研究系统 | CryptoRadar_2.0\\ |",
                    "| CryptoRadar 2.0 研究系统 | CryptoRadar_2.0\\ |", 1)
    s2 = s2.replace("两者关系：", "研究系统结论与状态：CryptoRadar_2.0/STATUS.md（含独立审计状态横幅）、"
                    "CryptoRadar_2.0/REPORTS/audit/（6 份审计交付物）。\n\n两者关系：", 1)
    rr.write_text(s2, encoding="utf-8")
    print("root README: audit pointer added")

# --- 8) what is inside .github? ----------------------------------------------------
ci = ROOT / ".github/workflows/ci.yml"
if ci.exists():
    print("--- .github/workflows/ci.yml (existing) ---")
    print(ci.read_text(encoding="utf-8")[:700])

subprocess.run(["python", str(R / "SRC/pipeline/build_delivery_manifest.py")], capture_output=True)
print("manifest rebuilt")
