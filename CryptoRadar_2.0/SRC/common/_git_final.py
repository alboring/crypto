from pathlib import Path
import subprocess

ROOT = Path("D:/crypto")

def git(*args, capture=True):
    return subprocess.run(["git", "-C", str(ROOT)] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

gi = ROOT / ".gitignore"
text = gi.read_text(encoding="utf-8")
if ".workbuddy/" not in text:
    gi.write_text(text.rstrip("\n") + "\n\n# tool-local state (not project content)\n/.workbuddy/\n",
                  encoding="utf-8")
git("rm", "-r", "--cached", ".workbuddy")
git("add", "-A")
git("commit", "-m", "chore: exclude tool-local state directory .workbuddy")

push_script = """param(
  [Parameter(Mandatory=$true)][string]$platform,
  [Parameter(Mandatory=$true)][string]$account,
  [Parameter(Mandatory=$true)][string]$repo
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if ($platform -eq 'github') { $url = "https://github.com/$account/$repo.git" }
elseif ($platform -eq 'gitee') { $url = "https://gitee.com/$account/$repo.git" }
else { throw "platform must be github or gitee" }
if (-not (git remote | Select-String -SimpleMatch 'origin')) { git remote add origin $url }
else { git remote set-url origin $url }
git add -A
git commit -m "chore: workspace sync" 2>&1 | Out-Null
git push -u origin main
Write-Host "pushed to $url" -ForegroundColor Green
Write-Host "Mobile: open the repo in the official app or a browser; suggest via Issue or PR comments."
"""
(ROOT / "push_remote.ps1").write_text(push_script, encoding="utf-8-sig")

print("branch:", git("branch", "--show-current").stdout.strip())
print("commits:", git("rev-list", "--count", "HEAD").stdout.strip())
print("tags:", git("tag").stdout.strip().replace("\n", ", "))
print("tracked files:", len(git("ls-files").stdout.strip().splitlines()))
print("uncommitted:", len(git("status", "--porcelain").stdout.strip().splitlines()))
print("remotes:", git("remote").stdout.strip() or "(none yet)")
print("secrets tracked:", [f for f in git("ls-files").stdout.split()
                           if f in ("keystore.properties", "local.properties")
                           or f.endswith(".jks")])
