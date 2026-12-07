"""Repo tidiness probe: orphan files, scratch names, empty dirs, navigation gaps."""
import os, re, subprocess
from pathlib import Path

ROOT = Path("D:/crypto")
R = ROOT / "CryptoRadar_2.0"

tracked = subprocess.run(["git", "-C", str(ROOT), "ls-files"], capture_output=True, text=True,
                         encoding="utf-8").stdout.splitlines()
print("tracked files:", len(tracked))

# 1) scratch-looking names
scratch = [f for f in tracked if Path(f).name.startswith("_") or Path(f).name.startswith("tmp")
           or Path(f).name.startswith("~")]
print("scratch-named tracked files:", len(scratch))
for f in scratch: print("   ", f)

# 2) orphan files: not mentioned in any top-level doc
docs = []
for name in ("README.md", "AGENTS.md", "SYNC.md", "STATUS.md", "CHANGELOG.md"):
    p = ROOT / name
    if p.exists(): docs.append((name, p.read_text(encoding="utf-8")))
for p in R.rglob("*.md"):
    docs.append((str(p.relative_to(ROOT)), p.read_text(encoding="utf-8")))
blob = "\n".join(t for _, t in docs)
orphans = []
for f in tracked:
    if f.endswith(".md") or f.startswith(".git") or f.endswith(".jar"):
        continue
    base = Path(f).name
    stem = Path(f).stem
    if base not in blob and stem not in blob:
        orphans.append(f)
print("files not referenced by any doc:", len(orphans))
for f in orphans[:25]: print("   ", f)

# 3) empty tracked dirs
print("top-level layout:")
for p in sorted(ROOT.iterdir()):
    if p.name.startswith("."): continue
    n = len([t for t in tracked if t.startswith(p.name + "/")])
    print("   %-26s tracked=%d" % (p.name, n))

# 4) research project nav: does README mention the audit dir?
rd = (R / "README.md").read_text(encoding="utf-8")
print("research README mentions REPORTS/audit:", "REPORTS/audit" in rd)
print("research README mentions SPEC/preregistration_v2_draft:", "preregistration_v2_draft" in rd)
print("root README mentions CryptoRadar_2.0/REPORTS/audit:", "REPORTS/audit" in (ROOT/"README.md").read_text(encoding="utf-8"))
print("SRC/audit has README:", (R / "SRC/audit/README.md").exists())
print(".github tracked:", [t for t in tracked if t.startswith(".github/")])
