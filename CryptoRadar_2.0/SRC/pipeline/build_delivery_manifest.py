"""Final deliverable manifest: every artifact with its size and SHA-256."""
from __future__ import annotations

import hashlib
import os
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
PROJECT = os.path.join(ROOT, "")
SKIP_DIRS = {".git", "build", ".gradle", ".kotlin", ".toolchain", "__pycache__", "processed"}
SKIP_NAMES = {"_patch_app.py", "_patch_app2.py", "_patch1.py", "_patch2.py", "_patch3.py",
              "_patch4.py", "_patch5.py", "_patch6.py", "_patch7.py", "_patch8.py", "_patch9.py",
              "_patch10.py", "_patch11.py", "_patch12.py", "_smoke.py", "_mk.py", "_collect.py",
              "_collect2.py"}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    lines = []
    lines.append("# CryptoRadar 2.0 交付清单")
    lines.append("")
    lines.append("生成时间: " + datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
    lines.append("")
    lines.append("| 文件 | 字节 | SHA-256 (前 16) |")
    lines.append("|---|---|---|")
    total = 0
    count = 0
    for base, dirs, files in os.walk(PROJECT):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for name in sorted(files):
            if name in SKIP_NAMES or name.endswith(".pyc"):
                continue
            path = os.path.join(base, name)
            rel = os.path.relpath(path, PROJECT).replace("\\", "/")
            size = os.path.getsize(path)
            total += size
            count += 1
            lines.append("| " + rel + " | " + str(size) + " | " + sha256_file(path)[:16] + " |")
    lines.append("")
    lines.append("文件数: **%d**，合计 **%.2f MB**（不含原始行情快照与构建产物）" % (count, total / 1048576.0))
    lines.append("")
    lines.append("## 核心结论")
    lines.append("")
    lines.append("- 18 个独立任务（3 币种 x 3 周期 x 2 任务）中 **0 个**通过预注册准入门槛。")
    lines.append("- 原始四维共振基线**逐位复现成功**（30 天 x 3 币种校验 0 处不一致）。")
    lines.append("- OOS 一次性评估：模型策略 -1.43% / Sharpe -0.50 / 回撤 -3.50% / 0 约束违规；")
    lines.append("  买入并持有 -66.83%；**策略判定 FAIL**（底层模型 0 准入）。")
    lines.append("- 验证窗口 Sharpe +2.09 的表现未在样本外延续，这是本研究最重要的负面发现。")
    lines.append("- 系统状态：**研究观察（RESEARCH OBSERVATION）**，不产生任何买入信号。")
    lines.append("")
    with open(os.path.join(PROJECT, "DELIVERY_MANIFEST.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")
    print("manifest written:", count, "files", round(total / 1048576.0, 2), "MB")


if __name__ == "__main__":
    main()
