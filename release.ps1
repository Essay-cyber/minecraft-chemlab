<#
.SYNOPSIS
    ChemLab 一键自动发版到 GitHub 脚本（审计 -> 同步版本号 -> 构建校验 -> 提交推标签 -> 创建/更新 Release 并上传附件）

.EXAMPLE
    .\release.ps1 -Version 1.0.1 -Notes "新增某某化合物与反应路线"
    .\release.ps1 -Version 1.0.1 -DryRun
    .\release.ps1 -Version 1.0.0 -Force -Notes "重新发布 v1.0.0"
#>
param(
    [string]$Version = "",
    [string]$Notes = "",
    [string]$NotesFile = "",
    [string]$MapZip = "maps\Essay的有机实验室.zip",
    [switch]$NoMap,
    [switch]$SkipAudit,
    [switch]$SkipBuild,
    [switch]$Online,
    [switch]$Draft,
    [switch]$Prerelease,
    [switch]$Force,
    [switch]$DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# 切换到脚本所在仓库根目录
$RepoRoot = $PSScriptRoot
Set-Location $RepoRoot

function Write-Step($msg) {
    Write-Host "`n==> $msg" -ForegroundColor Cyan
}

function Write-Ok($msg) {
    Write-Host "    [OK] $msg" -ForegroundColor Green
}

function Write-Warn($msg) {
    Write-Host "    [WARN] $msg" -ForegroundColor Yellow
}

function Invoke-Git {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GitArgs)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & git @GitArgs 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    return [pscustomobject]@{
        ExitCode = $code
        Output   = @($output | ForEach-Object { $_.ToString() })
    }
}

function Get-CurrentModVersion {
    $propsPath = Join-Path $RepoRoot "gradle.properties"
    if (-not (Test-Path $propsPath)) {
        throw "未找到 gradle.properties：$propsPath"
    }
    $lines = [System.IO.File]::ReadAllLines($propsPath, [System.Text.Encoding]::UTF8)
    foreach ($line in $lines) {
        if ($line -match '^\s*mod_version\s*=\s*(.+?)\s*$') {
            return $Matches[1].Trim()
        }
    }
    return ""
}

function Find-JavaHome {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
        return $env:JAVA_HOME
    }
    $candidates = @(
        "C:\Users\96913\.jdks\temurin-17",
        "$env:USERPROFILE\.jdks\temurin-17"
    )
    $jdksRoot = Join-Path $env:USERPROFILE ".jdks"
    if (Test-Path $jdksRoot) {
        $jdks17 = Get-ChildItem $jdksRoot -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '17' } |
            Select-Object -ExpandProperty FullName
        $candidates += $jdks17
    }
    foreach ($c in $candidates) {
        if ($c -and (Test-Path (Join-Path $c "bin\java.exe"))) {
            return $c
        }
    }
    $javaCmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCmd) {
        return (Split-Path (Split-Path $javaCmd.Source -Parent) -Parent)
    }
    return ""
}

function Find-PythonWithRdkit {
    $candidates = @()
    $pyCmd = Get-Command python.exe -ErrorAction SilentlyContinue
    if ($pyCmd) { $candidates += $pyCmd.Source }
    $localAppData = $env:LOCALAPPDATA
    if ($localAppData) {
        foreach ($ver in @("Python312", "Python311", "Python313", "Python310", "Python39")) {
            $p = Join-Path $localAppData "Programs\Python\$ver\python.exe"
            if (Test-Path $p) { $candidates += $p }
        }
    }
    foreach ($py in ($candidates | Select-Object -Unique)) {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & $py -c "import rdkit" 2>$null
            $code = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prev
        }
        if ($code -eq 0) {
            return $py
        }
    }
    return ""
}

function Parse-GitHubSlug($remoteUrl) {
    if ($remoteUrl -match 'github\.com[:/]([^/\s]+)/([^/\s]+?)(?:\.git)?$') {
        return "$($Matches[1])/$($Matches[2])"
    }
    return ""
}

function Get-GitHubTokenSilent {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $credOut = "protocol=https`nhost=github.com`n`n" | & git credential fill 2>$null
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    if ($code -ne 0 -or -not $credOut) {
        return ""
    }
    $tokenLine = ($credOut | Where-Object { $_ -like 'password=*' } | Select-Object -First 1)
    if (-not $tokenLine) { return "" }
    return $tokenLine.Substring(9).Trim()
}

function Get-AutoNotes($targetTag) {
    $lastTagRes = Invoke-Git describe --tags --abbrev=0
    if ($lastTagRes.ExitCode -eq 0 -and $lastTagRes.Output.Count -gt 0) {
        $lastTag = $lastTagRes.Output[0].Trim()
        if ($lastTag -eq $targetTag) {
            $logRes = Invoke-Git log -n 10 --pretty=format:"- %s (%h)"
        } else {
            $logRes = Invoke-Git log "$lastTag..HEAD" --pretty=format:"- %s (%h)"
        }
    } else {
        $logRes = Invoke-Git log -n 10 --pretty=format:"- %s (%h)"
    }
    $lines = @($logRes.Output | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($lines.Count -eq 0) {
        return "常规更新与问题修复。"
    }
    return ($lines -join "`n")
}

# ---------------- 1. 版本号与更新说明 ----------------
Write-Step "1/7 参数校验与版本信息准备"
$CurrentVersion = Get-CurrentModVersion
Write-Host "    当前 mod_version: $CurrentVersion"

if ([string]::IsNullOrWhiteSpace($Version)) {
    $Version = (Read-Host "请输入要发布的新版本号（例如 1.0.1，直接回车取消）").Trim()
}
if ([string]::IsNullOrWhiteSpace($Version)) {
    throw "未输入版本号，已取消发版。"
}
if ($Version.StartsWith("v") -or $Version.StartsWith("V")) {
    $Version = $Version.Substring(1)
}
if ($Version -notmatch '^\d+\.\d+\.\d+([\-+][0-9A-Za-z.\-]+)?$') {
    throw "版本号格式不合法：$Version（应为类似 1.0.1 或 1.1.0-beta.1）"
}
$TagName = "v$Version"
Write-Ok "目标版本: $Version (标签: $TagName)"

if ($DryRun) {
    Write-Warn "当前处于 -DryRun 演练模式：不会修改文件、不会提交推送、不会调用 GitHub 写入接口。"
}

if (-not [string]::IsNullOrWhiteSpace($NotesFile)) {
    if (-not (Test-Path $NotesFile)) {
        throw "未找到更新日志文件：$NotesFile"
    }
    $Notes = [System.IO.File]::ReadAllText($NotesFile, [System.Text.Encoding]::UTF8).Trim()
} elseif ([string]::IsNullOrWhiteSpace($Notes)) {
    if (-not $DryRun) {
        $inputNotes = (Read-Host "请输入简短更新说明（留空则自动使用 Git 提交记录）").Trim()
        if (-not [string]::IsNullOrWhiteSpace($inputNotes)) {
            $Notes = $inputNotes
        }
    }
}
if ([string]::IsNullOrWhiteSpace($Notes)) {
    $Notes = Get-AutoNotes $TagName
}

# ---------------- 2. 环境与仓库检查 ----------------
Write-Step "2/7 检查本地环境、Git 远端与 GitHub 凭证"
if (-not (Test-Path (Join-Path $RepoRoot ".git"))) {
    throw "当前目录不是 Git 仓库：$RepoRoot"
}

$branchRes = Invoke-Git rev-parse --abbrev-ref HEAD
if ($branchRes.ExitCode -ne 0 -or $branchRes.Output.Count -eq 0) {
    throw "无法获取当前 Git 分支名称。"
}
$CurrentBranch = $branchRes.Output[0].Trim()
if ($CurrentBranch -eq "HEAD") {
    throw "当前处于游离 HEAD 状态，请先切换到 main 分支。"
}
Write-Ok "当前分支: $CurrentBranch"

$remoteRes = Invoke-Git remote get-url origin
if ($remoteRes.ExitCode -ne 0 -or $remoteRes.Output.Count -eq 0) {
    throw "未配置 origin 远程仓库。"
}
$RemoteUrl = $remoteRes.Output[0].Trim()
$RepoSlug = Parse-GitHubSlug $RemoteUrl
if (-not $RepoSlug) {
    throw "无法从 origin 地址解析 GitHub 仓库：$RemoteUrl"
}
Write-Ok "目标仓库: $RepoSlug"

$JavaHome = Find-JavaHome
if (-not $JavaHome) {
    if (-not $SkipBuild) { throw "未找到可用的 JDK 17，请设置 JAVA_HOME。" }
    Write-Warn "未检测到 JAVA_HOME（已启用 -SkipBuild）。"
} else {
    $env:JAVA_HOME = $JavaHome
    Write-Ok "JAVA_HOME: $JavaHome"
}

$PythonExe = Find-PythonWithRdkit
if (-not $PythonExe) {
    if (-not $SkipAudit) { throw "未找到安装 RDKit 的 Python，可安装 RDKit 或添加 -SkipAudit 参数。" }
    Write-Warn "未检测到带 RDKit 的 Python（已启用 -SkipAudit）。"
} else {
    Write-Ok "Python (RDKit): $PythonExe"
}

$Token = Get-GitHubTokenSilent
if ([string]::IsNullOrWhiteSpace($Token)) {
    throw "未能从 Git Credential Manager 读取 GitHub 登录凭证。请先在终端执行一次 'git push' 或使用 GitHub Desktop 登录。"
}
Write-Ok "GitHub 凭证已就绪（已隐藏）"

# ---------------- 3. 数据库守恒与残留检查 ----------------
Write-Step "3/7 审计内置反应库与检查 WAL/SHM 残留"
if ($SkipAudit) {
    Write-Warn "已跳过数据库审计 (-SkipAudit)。"
} else {
    $dbDir = Join-Path $RepoRoot "src\main\resources\data\chemlab"
    $walFiles = @(Get-ChildItem $dbDir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '-(wal|shm)$' })
    if ($walFiles.Count -gt 0) {
        $names = ($walFiles | Select-Object -ExpandProperty Name) -join ", "
        throw "检测到 SQLite WAL/SHM 残留文件：$names。请先执行 VACUUM 并清理残留后再发版。"
    }
    $dbPath = Join-Path $dbDir "reactions.db"
    $auditScript = Join-Path $RepoRoot "tools\audit_db.py"
    if (-not (Test-Path $dbPath)) { throw "未找到数据库：$dbPath" }
    if (-not (Test-Path $auditScript)) { throw "未找到审计脚本：$auditScript" }

    $tmpCsv = Join-Path ([System.IO.Path]::GetTempPath()) ("chemlab_audit_" + [System.Guid]::NewGuid().ToString("N") + ".csv")
    try {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $auditOut = & $PythonExe $auditScript $dbPath $tmpCsv 2>&1
        $auditCode = $LASTEXITCODE
        $ErrorActionPreference = $prev
        $auditText = ($auditOut | ForEach-Object { $_.ToString() }) -join "`n"
        if ($auditCode -ne 0) {
            throw "audit_db.py 执行失败（exit $auditCode）：`n$auditText"
        }
        if ($auditText -notmatch 'unbalanced\s+0\b') {
            throw "数据库存在未配平反应，已中止发版！输出：`n$auditText"
        }
        Write-Ok "数据库审计通过：$($auditText.Trim())"
    } finally {
        if (Test-Path $tmpCsv) { Remove-Item $tmpCsv -Force -ErrorAction SilentlyContinue }
    }
}

# ---------------- 4. 同步版本号 ----------------
Write-Step "4/7 同步版本号到配置文件与文档"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

# 4.1 gradle.properties
$propsPath = Join-Path $RepoRoot "gradle.properties"
$propsRaw = [System.IO.File]::ReadAllText($propsPath, [System.Text.Encoding]::UTF8)
$propsNew = [System.Text.RegularExpressions.Regex]::Replace($propsRaw, '(?m)^(\s*mod_version\s*=\s*).*?(\r?)$', "`${1}$Version`${2}")
if ($propsRaw -ne $propsNew) {
    if ($DryRun) {
        Write-Host "    [DRY-RUN] 将更新 gradle.properties: mod_version=$Version"
    } else {
        [System.IO.File]::WriteAllText($propsPath, $propsNew, $utf8NoBom)
        Write-Ok "已更新 gradle.properties -> mod_version=$Version"
    }
} else {
    Write-Ok "gradle.properties 已是 $Version"
}

# 4.2 仪器操作手册.md
$manualPath = Join-Path $RepoRoot "仪器操作手册.md"
if (Test-Path $manualPath) {
    $manualRaw = [System.IO.File]::ReadAllText($manualPath, [System.Text.Encoding]::UTF8)
    $manualNew = [System.Text.RegularExpressions.Regex]::Replace($manualRaw, '(?m)^(# ChemLab 有机化学实验室 · 仪器操作手册（v)[^）]+(）)', "`${1}$Version`${2}")
    if ($manualRaw -ne $manualNew) {
        if ($DryRun) {
            Write-Host "    [DRY-RUN] 将更新 仪器操作手册.md 标题版本 -> v$Version"
        } else {
            [System.IO.File]::WriteAllText($manualPath, $manualNew, $utf8NoBom)
            Write-Ok "已更新 仪器操作手册.md -> v$Version"
        }
    } else {
        Write-Ok "仪器操作手册.md 已是 v$Version"
    }
}

# 4.3 README.md
$readmePath = Join-Path $RepoRoot "README.md"
if (Test-Path $readmePath) {
    $readmeRaw = [System.IO.File]::ReadAllText($readmePath, [System.Text.Encoding]::UTF8)
    $readmeNew = [System.Text.RegularExpressions.Regex]::Replace($readmeRaw, '(?m)^(# ChemLab 有机化学实验室 v)\d+\.\d+\.\d+([\-+][0-9A-Za-z.\-]+)?', "`${1}$Version")
    $readmeNew = [System.Text.RegularExpressions.Regex]::Replace($readmeNew, 'chemlab-\d+\.\d+\.\d+([\-+][0-9A-Za-z.\-]+)?\.jar', "chemlab-$Version.jar")
    $readmeNew = [System.Text.RegularExpressions.Regex]::Replace($readmeNew, '(?m)^(## v)\d+\.\d+\.\d+([\-+][0-9A-Za-z.\-]+)?( 核心特性)', "`${1}$Version`${3}")
    $readmeNew = [System.Text.RegularExpressions.Regex]::Replace($readmeNew, '(Release `)v\d+\.\d+\.\d+([\-+][0-9A-Za-z.\-]+)?(`)', "`${1}v$Version`${3}")
    if ($readmeRaw -ne $readmeNew) {
        if ($DryRun) {
            Write-Host "    [DRY-RUN] 将更新 README.md 中版本号与 JAR 文件名 -> $Version"
        } else {
            [System.IO.File]::WriteAllText($readmePath, $readmeNew, $utf8NoBom)
            Write-Ok "已更新 README.md -> $Version"
        }
    } else {
        Write-Ok "README.md 已是 $Version"
    }
}

# ---------------- 5. Gradle 构建与 JAR 校验 ----------------
Write-Step "5/7 构建并校验 chemlab-$Version.jar"
$JarPath = Join-Path $RepoRoot "build\libs\chemlab-$Version.jar"
if ($DryRun) {
    $modeText = if ($Online) { "联网构建" } else { "离线构建 (--offline)" }
    Write-Host "    [DRY-RUN] 将执行: .\gradlew.bat build --no-daemon ($modeText)"
    if (Test-Path $JarPath) {
        $info = Get-Item $JarPath
        Write-Ok "已发现现有 JAR: $($info.Name) ($($info.Length) B)"
    } else {
        Write-Warn "当前尚无 $JarPath（正式运行时将自动构建生成）。"
    }
} else {
    if (-not $SkipBuild) {
        $gradleArgs = @("build", "--no-daemon")
        if (-not $Online) { $gradleArgs += "--offline" }
        & (Join-Path $RepoRoot "gradlew.bat") @gradleArgs
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle 构建失败（exit $LASTEXITCODE）。若因依赖缓存缺失，可加 -Online 重试。"
        }
    } else {
        Write-Warn "已跳过构建 (-SkipBuild)。"
    }

    if (-not (Test-Path $JarPath)) {
        throw "未找到构建产物：$JarPath"
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
    try {
        $badEntries = @($zip.Entries | Where-Object { $_.FullName -match '-(wal|shm)$' } | ForEach-Object { $_.FullName })
        if ($badEntries.Count -gt 0) {
            throw "JAR 内发现 WAL/SHM 残留文件：$($badEntries -join ', ')"
        }
        $tomlEntry = $zip.GetEntry("META-INF/mods.toml")
        if (-not $tomlEntry) {
            throw "JAR 内缺失 META-INF/mods.toml"
        }
        $sr = New-Object System.IO.StreamReader($tomlEntry.Open(), [System.Text.Encoding]::UTF8)
        $tomlText = $sr.ReadToEnd()
        $sr.Dispose()
        if ($tomlText -notmatch ("(?m)^version\s*=\s*`"" + [System.Text.RegularExpressions.Regex]::Escape($Version) + "`"")) {
            throw "JAR 内 META-INF/mods.toml 的版本号与 $Version 不一致！请勿使用 -SkipBuild 或检查 gradle.properties。"
        }
        $entryCount = $zip.Entries.Count
    } finally {
        $zip.Dispose()
    }
    $jarSize = (Get-Item $JarPath).Length
    Write-Ok "JAR 校验通过: chemlab-$Version.jar ($jarSize B, $entryCount 条目, version=`"$Version`", 无 WAL/SHM)"
}

# 检查待上传地图包
$ResolvedMapPath = ""
if (-not $NoMap -and -not [string]::IsNullOrWhiteSpace($MapZip)) {
    $candidate = if ([System.IO.Path]::IsPathRooted($MapZip)) { $MapZip } else { Join-Path $RepoRoot $MapZip }
    if (Test-Path $candidate) {
        $ResolvedMapPath = $candidate
        $mapSize = (Get-Item $ResolvedMapPath).Length
        Write-Ok "待上传地图包: $(Split-Path $ResolvedMapPath -Leaf) ($mapSize B)"
    } else {
        Write-Warn "未找到地图包：$candidate（本次将仅上传 JAR，可用 -MapZip 指定路径或 -NoMap 显式关闭）。"
    }
} elseif ($NoMap) {
    Write-Ok "已指定 -NoMap，本次不上传地图包。"
}

# ---------------- 6. Git 提交、打标签与推送 ----------------
Write-Step "6/7 提交改动、打标签并推送到 GitHub"
$statusRes = Invoke-Git status --porcelain
$hasChanges = @($statusRes.Output | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }).Count -gt 0

$tagCheckRes = Invoke-Git tag -l $TagName
$tagExists = @($tagCheckRes.Output | Where-Object { $_.Trim() -eq $TagName }).Count -gt 0
if ($tagExists -and -not $Force) {
    if ($DryRun) {
        Write-Warn "本地标签 $TagName 已存在；正式发版同一版本号需追加 -Force，或改用新版本号。"
    } else {
        throw "标签 $TagName 已存在！请使用新版本号，或明确传入 -Force 覆盖发布。"
    }
}

if ($DryRun) {
    Write-Host "    [DRY-RUN] 工作区是否有未提交改动: $hasChanges"
    if ($hasChanges) {
        Write-Host "    [DRY-RUN] 将执行: git add -A && git commit -m `"Release $TagName`""
    }
    $tagCmd = if ($Force) { "git tag -fa $TagName -m `"ChemLab $TagName`"" } else { "git tag -a $TagName -m `"ChemLab $TagName`"" }
    Write-Host "    [DRY-RUN] 将执行: $tagCmd"
    $pushTagCmd = if ($Force) { "git push --force origin $TagName" } else { "git push origin $TagName" }
    Write-Host "    [DRY-RUN] 将执行: git push origin $CurrentBranch && $pushTagCmd"
} else {
    if ($hasChanges) {
        $r = Invoke-Git add -A
        if ($r.ExitCode -ne 0) { throw "git add 失败：$($r.Output -join "`n")" }
        $r = Invoke-Git commit -m "Release $TagName"
        if ($r.ExitCode -ne 0) { throw "git commit 失败：$($r.Output -join "`n")" }
        Write-Ok "已创建提交: Release $TagName"
    } else {
        Write-Ok "工作区无新改动，跳过 git commit。"
    }

    if ($Force) {
        $r = Invoke-Git tag -fa $TagName -m "ChemLab $TagName"
    } else {
        $r = Invoke-Git tag -a $TagName -m "ChemLab $TagName"
    }
    if ($r.ExitCode -ne 0) { throw "创建标签 $TagName 失败：$($r.Output -join "`n")" }
    Write-Ok "已创建标签: $TagName"

    $r = Invoke-Git push origin $CurrentBranch
    if ($r.ExitCode -ne 0) { throw "推送分支 $CurrentBranch 失败：$($r.Output -join "`n")" }
    Write-Ok "已推送分支: $CurrentBranch"

    if ($Force) {
        $r = Invoke-Git push --force origin $TagName
    } else {
        $r = Invoke-Git push origin $TagName
    }
    if ($r.ExitCode -ne 0) { throw "推送标签 $TagName 失败：$($r.Output -join "`n")" }
    Write-Ok "已推送标签: $TagName"
}

# ---------------- 7. 创建/更新 GitHub Release 并上传附件 ----------------
Write-Step "7/7 创建/更新 GitHub Release 并上传附件"
$ReleaseBody = @"
## ChemLab 有机化学实验室 $TagName

### 更新说明
$Notes

### 附件说明
- ``chemlab-$Version.jar``：模组本体，放入 ``.minecraft/mods/`` 目录。
$(if ($ResolvedMapPath) { "- 配套地图包：解压后放入 ``.minecraft/saves/`` 目录即可体验。" } else { "" })
"@

if ($DryRun) {
    Write-Host "    [DRY-RUN] 目标 API: https://api.github.com/repos/$RepoSlug/releases (tag=$TagName, draft=$Draft, prerelease=$Prerelease)"
    Write-Host "    [DRY-RUN] 待上传附件: $JarPath"
    if ($ResolvedMapPath) {
        Write-Host "    [DRY-RUN] 待上传附件: $ResolvedMapPath"
    }
    Write-Host "`n    [DRY-RUN] Release 正文预览:`n$ReleaseBody"
    Write-Host "`n=== 演练完成，一切正常！去掉 -DryRun 即可正式发版 ===" -ForegroundColor Green
    exit 0
}

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$headers = @{
    Authorization          = "Bearer $Token"
    Accept                 = "application/vnd.github+json"
    "User-Agent"           = "chemlab-release-script"
    "X-GitHub-Api-Version" = "2022-11-28"
}

$existingRelease = $null
try {
    $existingRelease = Invoke-RestMethod -Method Get `
        -Uri "https://api.github.com/repos/$RepoSlug/releases/tags/$TagName" `
        -Headers $headers
} catch {
    $statusCode = $null
    if ($_.Exception.Response -and $_.Exception.Response.StatusCode) {
        $statusCode = [int]$_.Exception.Response.StatusCode
    }
    if ($statusCode -ne 404) {
        throw "查询 GitHub Release 失败（HTTP $statusCode）：$($_.Exception.Message)"
    }
}

$payload = @{
    tag_name   = $TagName
    name       = "ChemLab $TagName"
    body       = $ReleaseBody
    draft      = [bool]$Draft
    prerelease = [bool]$Prerelease
}
$payloadBytes = [System.Text.Encoding]::UTF8.GetBytes(($payload | ConvertTo-Json -Depth 4))

if ($existingRelease) {
    $release = Invoke-RestMethod -Method Patch `
        -Uri "https://api.github.com/repos/$RepoSlug/releases/$($existingRelease.id)" `
        -Headers $headers `
        -ContentType "application/json; charset=utf-8" `
        -Body $payloadBytes
    Write-Ok "已更新现有 Release: $($release.html_url)"
} else {
    $release = Invoke-RestMethod -Method Post `
        -Uri "https://api.github.com/repos/$RepoSlug/releases" `
        -Headers $headers `
        -ContentType "application/json; charset=utf-8" `
        -Body $payloadBytes
    Write-Ok "已创建新 Release: $($release.html_url)"
}

$uploadBase = ($release.upload_url -replace '\{\?name,label\}$', '')

function Send-ReleaseAsset($filePath, $uploadName, $contentType) {
    # GitHub 会自动剥离附件名中的非 ASCII 字符（如 Essay的有机实验室.zip -> Essay.zip），同步匹配避免 -Force 报 HTTP 422
    $asciiFallback = ([System.Text.RegularExpressions.Regex]::Replace($uploadName, '[^\x20-\x7E]', '')).Trim()
    $asciiFallback = [System.Text.RegularExpressions.Regex]::Replace($asciiFallback, '^\.+', '')
    foreach ($asset in @($release.assets)) {
        if ($asset.name -eq $uploadName -or ($asciiFallback -and $asset.name -eq $asciiFallback)) {
            Invoke-RestMethod -Method Delete `
                -Uri "https://api.github.com/repos/$RepoSlug/releases/assets/$($asset.id)" `
                -Headers $headers | Out-Null
            Write-Ok "已清理同名旧附件: $($asset.name)"
        }
    }
    $encName = [System.Uri]::EscapeDataString($uploadName)
    $resp = Invoke-RestMethod -Method Post `
        -Uri "${uploadBase}?name=${encName}" `
        -Headers $headers `
        -ContentType $contentType `
        -InFile $filePath
    Write-Ok "已上传附件: $($resp.name) ($($resp.size) B) -> $($resp.browser_download_url)"
    if ($resp.name -ne $uploadName) {
        Write-Warn "提示：GitHub 自动将中文附件名 '$uploadName' 规范化为 '$($resp.name)'。"
    }
}

Send-ReleaseAsset $JarPath "chemlab-$Version.jar" "application/java-archive"
if ($ResolvedMapPath) {
    $mapFileName = Split-Path $ResolvedMapPath -Leaf
    Send-ReleaseAsset $ResolvedMapPath $mapFileName "application/zip"
}

Write-Host "`n=== 发版完成！ ===" -ForegroundColor Green
Write-Host "Release 页面: $($release.html_url)" -ForegroundColor Green