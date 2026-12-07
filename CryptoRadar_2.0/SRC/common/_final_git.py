
cd D:\crypto
# .workbuddy 是工具自身状态，不是项目内容 -> 从仓库移除但保留本地文件
$gi = Get-Content .gitignore -Raw
if ($gi -notmatch '\.workbuddy/') {
  Add-Content .gitignore "`n# tool-local state (not project content)`n/.workbuddy/`n"
}
git rm -r --cached .workbuddy -q 2>&1 | Out-Null
git add -A
git commit -q -m "chore: 排除工具本地状态目录 .workbuddy" 2>&1 | Out-Null

# 写一个可直接执行的推送脚本
$push = @'
# 一键推送到 GitHub 或 Gitee（先在网页上建好空仓库，再运行本脚本）
# 用法：powershell -File push_remote.ps1 github <你的账号> <仓库名>
#       powershell -File push_remote.ps1 gitee  <你的账号> <仓库名>
param(
  [Parameter(Mandatory=$true)][string]$platform,
  [Parameter(Mandatory=$true)][string]$account,
  [Parameter(Mandatory=$true)][string]$repo
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if ($platform -eq 'github') { $url = "https://github.com/$account/$repo.git" }
elseif ($platform -eq 'gitee') { $url = "https://gitee.com/$account/$repo.git" }
else { throw "platform 只能是 github 或 gitee" }

if (-not (git remote | Select-String -SimpleMatch 'origin')) {
  git remote add origin $url
} else {
  git remote set-url origin $url
}
git add -A
git commit -m "chore: workspace sync $(Get-Date -Format yyyy-MM-dd)" 2>&1 | Out-Null
git push -u origin main
Write-Host "已推送到 $url" -ForegroundColor Green
Write-Host "手机查看：GitHub/Gitee 网页或官方 App；提建议用 Issue 或 PR 评论。"
'@
[System.IO.File]::WriteAllText('D:\crypto\push_remote.ps1', $push, (New-Object System.Text.UTF8Encoding($true)))

Write-Output '=== 最终仓库状态 ==='
Write-Output ('分支: ' + (git branch --show-current))
Write-Output ('提交数: ' + (git rev-list --count HEAD))
Write-Output ('标签: ' + ((git tag) -join ', '))
Write-Output ('跟踪文件: ' + (git ls-files | Measure-Object -Line).Lines)
Write-Output ('未提交变更: ' + ((git status --porcelain | Measure-Object -Line).Lines))
Write-Output ('远端: ' + ((git remote) -join ', '))
Write-Output ('仓库大小: ' + [math]::Round(((Get-ChildItem D:\crypto\.git -Recurse -File | Measure-Object Length -Sum).Sum/1MB),2) + ' MB')
Write-Output '=== 工作区顶层 ==='
Get-ChildItem D:\crypto -Force | Where-Object { $_.Name -notmatch '^\.' } | Select-Object -ExpandProperty Name
