from pathlib import Path
import subprocess

ROOT = Path("D:/crypto")
def git(*args):
    return subprocess.run(["git", "-C", str(ROOT)] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

git("add", "-A")
git("commit", "-m", "docs: add push_remote.ps1 helper for one-command remote setup")
print("commits:", git("rev-list", "--count", "HEAD").stdout.strip())
print("uncommitted:", len(git("status", "--porcelain").stdout.strip().splitlines()))
print("tag:", git("tag").stdout.strip())
print("tracked:", len(git("ls-files").stdout.strip().splitlines()))
size = subprocess.run(["powershell", "-NoProfile", "-Command",
     "(Get-ChildItem D:\\crypto\\.git -Recurse -File | Measure-Object Length -Sum).Sum"],
    capture_output=True, text=True)
print("git dir MB:", round(int(size.stdout.strip())/1048576, 2))
print("log:")
print(git("log", "--oneline").stdout.strip())
