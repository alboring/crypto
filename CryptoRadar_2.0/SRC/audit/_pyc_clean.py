from pathlib import Path
import subprocess

ROOT = "D:/crypto"

def git(*args):
    return subprocess.run(["git", "-C", ROOT] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

gi = Path(ROOT) / ".gitignore"
txt = gi.read_text(encoding="utf-8")
if "__pycache__" not in txt:
    gi.write_text(txt.rstrip("\n") + "\n\n# Python bytecode caches (never commit)\n__pycache__/\n*.pyc\n*.pyo\n",
                  encoding="utf-8")
    print("gitignore: pycache rules added")
else:
    print("gitignore: rules already present")

paths = [p for p in git("ls-files").stdout.splitlines() if "__pycache__" in p or p.endswith(".pyc")]
if paths:
    r = git("rm", "-r", "--cached", "--quiet", "--", *paths)
    print("git rm --cached:", r.returncode, len(paths), "paths")

git("add", "-A")
remaining = [p for p in git("ls-files").stdout.splitlines() if "__pycache__" in p or p.endswith(".pyc")]
print("still tracked:", len(remaining))
git("commit", "-q", "-m", "chore: 停止跟踪 Python 字节码缓存并加入忽略规则")
print("commits:", git("rev-list", "--count", "HEAD").stdout.strip())
print("uncommitted:", len(git("status", "--porcelain").stdout.strip().splitlines()))
for i in range(5):
    r = git("push")
    if r.returncode == 0:
        print("push ok attempt", i + 1)
        break
    print("push failed attempt", i + 1)
    import time; time.sleep(6)
allf = git("ls-files").stdout.splitlines()
print("tracked files:", len(allf))
print("scratch-name tracked:", len([p for p in allf if p.split("/")[-1].startswith("_")]))
