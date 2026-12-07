from pathlib import Path
import subprocess, os

ROOT = Path("D:/crypto")

# ---- 1) hardened .gitignore -------------------------------------------------------
gitignore = """# ---- secrets: never commit -------------------------------------------------------
*.jks
*.keystore
keystore.properties
/local.properties
*.p12
*.pem
*.env
.env*

# ---- build toolchain (project-local JDK, 300MB, not project content) --------------
/.toolchain/

# ---- Gradle build outputs (regenerable) --------------------------------------------
.gradle/
.kotlin/
/build/
/app/build/
/captures/
.externalNativeBuild/
.cxx/

# ---- research caches (regenerable) -------------------------------------------------
/CryptoRadar_2.0/DATA/processed/
/CryptoRadar_2.0/EXPERIMENTS/results/__pycache__/

# ---- large binaries: keep the signed release APK, drop debug builds ----------------
/CryptoRadar_2.0/RELEASE/apk/app-debug.apk
*.apk
!/CryptoRadar_2.0/RELEASE/apk/app-release.apk
*.zip
*.jar
!gradle/wrapper/gradle-wrapper.jar

# ---- editor / OS --------------------------------------------------------------------
.idea/
*.iml
.vscode/
.DS_Store
Thumbs.db
"""
(ROOT / ".gitignore").write_text(gitignore, encoding="utf-8")
print(".gitignore hardened")

# ---- 2) .gitattributes: protect snapshot hashes from CRLF conversion ----------------
gitattributes = """# Normalise text to LF in the repository; check out CRLF on Windows.
* text=auto eol=lf

# Batch and PowerShell must keep CRLF to run on Windows.
*.bat text eol=crlf
*.cmd text eol=crlf
*.ps1 text eol=crlf

# Source and documentation.
*.kt text
*.kts text
*.java text
*.py text
*.md text
*.xml text
*.yml text
*.yaml text
*.json text
*.toml text
*.properties text

# Data snapshots are hashed byte-for-byte: never convert line endings.
*.csv -text
*.gz binary
*.apk binary
*.zip binary
*.jar binary
"""
(ROOT / ".gitattributes").write_text(gitattributes, encoding="utf-8")
print(".gitattributes written (CSV pinned to -text so snapshot hashes stay valid)")

# ---- 3) SYNC.md: collaboration & sync guide at the workspace root ------------------
sync = """# 工作区同步与协作指南（SYNCHRONISE.md）

> 面向「把这个工作区放到云端，让多端（手机 / 平板 / 另一台电脑）都能查看、修改、提建议」。

## 0. 当前状态

本工作区（D:\crypto）**已初始化为 Git 仓库**（2026-12-07），提交历史、标签与哈希清单齐备。
**推送到远端需要你自己的账号与凭证**，本文档给出可直接执行的命令。

## 1. 为什么是 Git 而不是网盘同步

| 需求 | Git | 网盘 / Syncthing |
|---|---|---|
| 多人提建议 | Issues / PR / 行内评论，可追溯 | 无 |
| 避免互相覆盖 | 合并冲突可见 | 静默覆盖 |
| 审计与复现 | 每次变更都有哈希与作者 | 无 |
| 手机查看 | 网页 / GitHub App 直接读 | 需要装客户端 |
| 大文件 | 本项目已把大件排除或 LFS 化 | 随意 |

## 2. 推送到 GitHub（推荐）

### 2.1 在 GitHub 上建仓
1. 打开 https://github.com/new
2. 仓库名建议 `cryptoradar`（或你的私有仓库名）
3. **选 Private**（含签名密钥配置与研究数据）
4. **不要**勾选 "Add a README"（本地已有）

### 2.2 本机推送
```powershell
cd D:\crypto
git remote add origin https://github.com/<你的账号>/<仓库名>.git
git push -u origin main
```
凭证：GitHub 已不支持密码，用 **Personal Access Token**（Settings → Developer settings →
Personal access tokens → Fine-grained，勾选 Contents: read & write）。
或先 `gh auth login`（若已装 GitHub CLI）。

### 2.3 推送到 Gitee（国内更快）
```powershell
cd D:\crypto
git remote add gitee https://gitee.com/<你的账号>/<仓库名>.git
git push -u gitee main
```
实测本机 github.com / api.github.com / codeload.github.com / gitee.com 均可达；
gitlab.com 与 huggingface.co 在本网络超时，优先 GitHub 或 Gitee。

## 3. 多端怎么用

| 端 | 怎么做 | 能做什么 |
|---|---|---|
| 手机（看 + 提建议） | 装 **GitHub App** 或用浏览器打开仓库 | 读全部报告、在文件上评论、提 Issue、对 PR 评审 |
| 手机（真改代码） | **Termux** + `git` + `python` | 拉取、编辑、提交（适合改参数/文档，不适合跑流水线） |
| 平板/另一台电脑 | `git clone` 或 **GitHub Codespaces** | 全功能开发 |
| 离线查看 | 把 `CryptoRadar_2.0/REPORTS/` 与 `RELEASE/app_research_bundle.json` 同步到网盘 | 只读 |

## 4. 大文件与密钥的处理（已内置）

| 内容 | 处理 | 原因 |
|---|---|---|
| `keystore.properties` / `*.jks` | **已在 .gitignore 排除** | 签名密钥，绝不能进仓库 |
| `local.properties` | 已排除 | 本机 SDK 路径 |
| `.toolchain/`（300MB JDK） | 已排除 | 构建工具链，不是项目内容 |
| `app/build/`、`DATA/processed/` | 已排除 | 可再生 |
| `app-debug.apk`（14MB） | 已排除 | 体积大；release 版保留在仓库 |
| `RELEASE/apk/app-release.apk`（2.2MB） | **保留** | 交付物 |
| `DATA/raw/*.csv` | **保留** | 原始证据，SHA-256 已登记 |
| `*.csv` 行尾 | `.gitattributes` 固定 `-text` | **防止 CRLF 转换破坏快照哈希** |

> 若日后需要把 `DATA/raw` 移出 Git，改用 **Git LFS** 或对象存储（S3 / OSS / COS），
> 并保留 `DATA/snapshot_manifest/` 中的哈希作为等价性凭证。

## 5. 分支与协作建议

```
main          冻结产物与已准入结论（只接受带预注册 amendment 的变更）
feat/<主题>   实验与改造分支，改动附 amendment 与报告
fix/<主题>    缺陷修复
```
提交信息沿用现有风格：`类型: 说明`（例如 `feat: A-06 漂移监控规则`）。

## 6. 移动端只读看板（可选）

把 `REPORTS/*.md` 与 `RELEASE/app_research_bundle.json` 发布成静态站点
（GitHub Pages / Gitee Pages），手机浏览器即可打开结论看板与条件概率表。
需要时可在 `docs/` 下生成一个自包含 HTML 看板并挂到 Pages。

## 7. 恢复与校验

```powershell
cd D:\crypto
git status                 # 工作区是否干净
git log --oneline -20      # 变更史
git tag                    # 版本标签
python CryptoRadar_2.0\SRC\pipeline\build_delivery_manifest.py   # 重新生成文件级哈希清单
```
"""
(ROOT / "SYNC.md").write_text(sync, encoding="utf-8")
print("SYNC.md written")
