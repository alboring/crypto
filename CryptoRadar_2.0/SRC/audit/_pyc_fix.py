from pathlib import Path
import subprocess, time

ROOT = "D:/crypto"
def git(*args):
    return subprocess.run(["git", "-C", ROOT] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

print("--- ignore rules now match? (--no-index) ---")
print(git("check-ignore", "-v", "--no-index",
          "CryptoRadar_2.0/SRC/audit/__pycache__/attribution.cpython-312.pyc").stdout.strip() or "(no)")

paths = [p for p in git("ls-files").stdout.splitlines() if "__pycache__" in p or p.endswith(".pyc")]
if paths:
    git("rm", "-r", "--cached", "--quiet", "--", *paths)
    print("untracked:", len(paths))
git("add", "-A")
remaining = [p for p in git("ls-files").stdout.splitlines() if "__pycache__" in p or p.endswith(".pyc")]
print("still tracked:", len(remaining))
git("commit", "-q", "-m", "chore: 停止跟踪 Python 字节码缓存并补齐忽略规则")
for i in range(5):
    r = git("push")
    if r.returncode == 0:
        print("push ok attempt", i + 1)
        break
    print("push failed", i + 1)
    time.sleep(6)
allf = git("ls-files").stdout.splitlines()
print("tracked files:", len(allf))
print("pyc tracked:", len([p for p in allf if p.endswith(".pyc")]))
print("scratch-name tracked:", len([p for p in allf if p.split("/")[-1].startswith("_")]))
print(git("status", "-sb").stdout.splitlines()[0] if git("status", "-sb").stdout else "")
