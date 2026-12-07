param(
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
