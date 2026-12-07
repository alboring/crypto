from pathlib import Path
import subprocess

script = r"""# CryptoRadar 工作区 GitHub 授权与推送（在 PC 上运行一次）
# 用法：在 PowerShell 里执行  powershell -File D:cryptoauthorize.ps1
# 令牌在本地被遮蔽输入，只进入 Windows 凭据管理器（DPAPI 保护），不进入命令历史。

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

Write-Host ''
Write-Host '  步骤 1/3  检查远程仓库' -ForegroundColor Cyan
$remote = (git remote get-url origin)
Write-Host ("  origin = " + $remote)
try {
    $head = git ls-remote --heads origin 2>&1
} catch { $head = '' }

Write-Host ''
Write-Host '  步骤 2/3  输入 GitHub Personal Access Token（输入内容不显示）' -ForegroundColor Cyan
Write-Host '    需要 Fine-grained token，勾选 Contents: Read and write'
Write-Host '    若仓库还不存在，先在手机浏览器打开 https://github.com/new 建一个空的 Private 仓库'
Write-Host ''
$secure = Read-Host -AsSecureString '  粘贴令牌后回车'
$plain = [System.Net.NetworkCredential]::new('', $secure).Password
if ([string]::IsNullOrWhiteSpace($plain)) {
    Write-Host '  未输入令牌，已取消。' -ForegroundColor Yellow
    exit 1
}
$cred = "protocol=https" + [Environment]::NewLine +
        "host=github.com" + [Environment]::NewLine +
        "username=alboring" + [Environment]::NewLine +
        "password=$plain" + [Environment]::NewLine
$cred | git credential approve
Remove-Variable plain -ErrorAction SilentlyContinue
Write-Host '  令牌已存入 Windows 凭据管理器。' -ForegroundColor Green

Write-Host ''
Write-Host '  步骤 3/3  推送工作区' -ForegroundColor Cyan
git push -u origin main --tags
if ($LASTEXITCODE -ne 0) {
    Write-Host ''
    Write-Host '  推送失败。常见原因：' -ForegroundColor Yellow
    Write-Host '   - 仓库 alboring/crypto 尚未创建 -> 手机浏览器打开 https://github.com/new 建一个空的 Private 仓库后重跑本脚本'
    Write-Host '   - 令牌缺少 Contents: Read and write 权限 -> 重新生成后重跑本脚本'
    exit $LASTEXITCODE
}
Write-Host ''
Write-Host '  推送完成。' -ForegroundColor Green
Write-Host '  手机查看：GitHub App 或浏览器；提建议用 Issue / PR 评论。'
Write-Host '  若用完本机上的凭据，可执行： git credential reject'
"""

p = Path("D:/crypto/authorize.ps1")
p.write_text(script, encoding="utf-8-sig")
print("authorize.ps1 written")

def git(*args):
    return subprocess.run(["git", "-C", "D:/crypto"] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

git("add", "-A")
git("commit", "-m", "docs: add authorize.ps1 - phone-created PAT stored via GCM without touching shell history")
print("commits:", git("rev-list", "--count", "HEAD").stdout.strip())
print("uncommitted:", len(git("status", "--porcelain").stdout.strip().splitlines()))
print("file exists:", p.exists(), p.stat().st_size, "bytes")
