# 公共函数：环境检查、日志、Maven 引导。被其它脚本 dot-source 引入。

# 原生命令退出码由调用方显式检查；PowerShell 文件/压缩/配置错误必须终止。
$ErrorActionPreference = 'Stop'

try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    $OutputEncoding = [System.Text.Encoding]::UTF8
} catch { }
$Script:Root = Split-Path -Parent $PSScriptRoot
$Script:BackendDir = Join-Path $Root 'backend'
$Script:FrontendDir = Join-Path $Root 'frontend'
$Script:ToolsDir = Join-Path $Root '.tools'

function Write-Step([string]$Message) {
    Write-Host ""
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Write-Ok([string]$Message) {
    Write-Host "    [OK] $Message" -ForegroundColor Green
}

function Write-Warn2([string]$Message) {
    Write-Host "    [!]  $Message" -ForegroundColor Yellow
}

function Write-Err([string]$Message) {
    Write-Host "    [X]  $Message" -ForegroundColor Red
}

function Test-Command([string]$Name) {
    return [bool](Get-Command $Name -ErrorAction SilentlyContinue)
}

function Get-JavaMajorVersion {
    try {
        # 通过 cmd 合并 stderr，避免 PowerShell 5.1 把 java 的版本文本当成错误
        $output = (& cmd /c 'java -version 2>&1') | Out-String
        if ($output -match 'version "(\d+)') {
            return [int]$Matches[1]
        }
        if ($output -match 'version (\d+)') {
            return [int]$Matches[1]
        }
        return 0
    } catch {
        return 0
    }
}

function Assert-Java21 {
    if (-not (Test-Command 'java')) {
        Write-Err '未找到 java。请安装 JDK 21（Temurin 或 Oracle）并加入 PATH。'
        exit 1
    }
    $major = Get-JavaMajorVersion
    if ($major -lt 21) {
        Write-Err "当前 Java 主版本为 $major，本项目需要 JDK 21 及以上。"
        exit 1
    }
    Write-Ok "Java $major"
}

function Assert-Node {
    if (-not (Test-Command 'node')) {
        Write-Err '未找到 Node.js。请安装 Node.js 20 或 22 并加入 PATH。'
        exit 1
    }
    $nodeVersion = (& node --version).TrimStart('v')
    $major = [int]($nodeVersion.Split('.')[0])
    if ($major -lt 20) {
        Write-Err "当前 Node.js 为 $nodeVersion，需要 20 及以上。"
        exit 1
    }
    Write-Ok "Node.js $nodeVersion"
}

function Assert-Npm {
    if (-not (Test-Command 'npm')) {
        Write-Err '未找到 npm。请重新安装 Node.js（包含 npm）。'
        exit 1
    }
}

function Assert-Docker {
    if (-not (Test-Command 'docker')) {
        Write-Err '未找到 docker。请安装 Docker Desktop 并启动。'
        return $false
    }
    try {
        & docker info 2>$null | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'daemon' }
        Write-Ok 'Docker 守护进程可用'
        return $true
    } catch {
        Write-Warn2 'Docker 已安装但守护进程未运行，请启动 Docker Desktop。'
        return $false
    }
}

function Invoke-LawargDownload([string]$Url, [string]$Destination) {
    if (Test-Command 'curl.exe') {
        # Windows curl also honours HTTPS_PROXY; .NET Framework uses system proxy settings.
        & curl.exe --fail --location --silent --show-error --connect-timeout 15 --max-time 120 --retry 1 --output $Destination $Url
        if ($LASTEXITCODE -ne 0) { throw '依赖下载失败，请检查网络和代理设置。' }
    } else {
        Invoke-WebRequest -Uri $Url -OutFile $Destination -UseBasicParsing -TimeoutSec 90
    }
}

# 项目未内置 Maven；若本机没有 mvn，则按需下载到 .tools 目录（不进入交付压缩包）
function Ensure-Maven {
    if (Test-Command 'mvn') {
        Write-Ok "Maven $(& mvn -v 2>$null | Select-Object -First 1)"
        return 'mvn'
    }
    $target = Join-Path $ToolsDir 'apache-maven-3.9.9'
    $mvn = Join-Path $target 'bin\mvn.cmd'
    if (-not (Test-Path $mvn)) {
        Write-Step '本机未安装 Maven，下载 Apache Maven 3.9.9 到 .tools'
        New-Item -ItemType Directory -Force -Path $ToolsDir | Out-Null
        $zip = Join-Path $ToolsDir 'apache-maven-3.9.9-bin.zip'
        $url = 'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip'
        try {
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            Invoke-LawargDownload $url $zip
            $checksumFile = $zip + '.sha512'
            Invoke-LawargDownload ($url + '.sha512') $checksumFile
            $checksum = ([IO.File]::ReadAllText($checksumFile)).Trim().Split(' ')[0]
            if ($checksum -notmatch '^[a-fA-F0-9]{128}$' -or (Get-FileHash -LiteralPath $zip -Algorithm SHA512).Hash -ne $checksum) {
                throw 'Maven SHA-512 校验失败'
            }
            Expand-Archive -Path $zip -DestinationPath $ToolsDir -Force
            Remove-Item $zip -Force
            Remove-Item -LiteralPath $checksumFile -Force
        } catch {
            Write-Err "Maven 下载失败：$($_.Exception.Message)。请手动安装 Maven 3.9 或使用 Docker 方式启动。"
            exit 1
        }
    }
    Write-Ok "Maven 位于 $mvn"
    return $mvn
}

function Import-LawargEnvironment([string]$Path = (Join-Path $Root '.env')) {
    if (-not (Test-Path -LiteralPath $Path)) { return }
    foreach ($raw in Get-Content -LiteralPath $Path -Encoding UTF8) {
        $line = $raw.Trim()
        if (-not $line -or $line.StartsWith('#')) { continue }
        if ($line -notmatch '^([A-Za-z_][A-Za-z0-9_]*)=(.*)$') { throw '环境配置包含非法键值行' }
        $key = $Matches[1]
        $value = $Matches[2].Trim()
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
                ($value.StartsWith("'") -and $value.EndsWith("'")))) { $value = $value.Substring(1, $value.Length - 2) }
        [Environment]::SetEnvironmentVariable($key, $value, 'Process')
    }
}

function Wait-LawargHealth([string]$Url, [int]$Seconds = 90) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        try {
            $body = Invoke-RestMethod -Uri $Url -TimeoutSec 3
            if ($body.status -eq 'UP' -and $body.database -eq 'UP') { return $true }
        } catch { }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Test-LawargOwnedProcess($Record) {
    try {
        $process = Get-Process -Id ([int]$Record.processId) -ErrorAction Stop
        return $process.StartTime.ToUniversalTime().Ticks.ToString() -eq [string]$Record.startTicks -and
            $process.Path -eq [string]$Record.executable
    } catch { return $false }
}

function Read-LawargProcessRecords([string]$Path) {
    $parsed = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
    # PowerShell 5.1 emits JSON arrays as one pipeline object; enumerate explicitly.
    foreach ($record in $parsed) {
        if ($record -is [Array]) { foreach ($nested in $record) { Write-Output $nested } }
        else { Write-Output $record }
    }
}

function Save-LawargProcess($Process, [string]$Kind) {
    $manifestPath = Join-Path $ToolsDir 'processes.json'
    $records = @()
    if (Test-Path -LiteralPath $manifestPath) {
        $records = @(Read-LawargProcessRecords $manifestPath | Where-Object { Test-LawargOwnedProcess $_ })
    }
    $Process.Refresh()
    $records += [pscustomobject]@{ processId = $Process.Id; startTicks = $Process.StartTime.ToUniversalTime().Ticks.ToString(); executable = $Process.Path; kind = $Kind }
    ConvertTo-Json -InputObject @($records) | Set-Content -LiteralPath $manifestPath -Encoding UTF8
}

function Stop-LawargLocalProcesses {
    $manifestPath = Join-Path $ToolsDir 'processes.json'
    if (-not (Test-Path -LiteralPath $manifestPath)) { Write-Ok '无本项目登记的本地进程'; return }
    $remaining = @()
    foreach ($record in (Read-LawargProcessRecords $manifestPath)) {
        if (Test-LawargOwnedProcess $record) {
            # 仅终止登记且身份吻合的进程树，不扫描或终止其他端口占用者。
            & taskkill.exe /PID ([string]$record.processId) /T /F | Out-Null
            if ($LASTEXITCODE -ne 0) { $remaining += $record; Write-Warn2 "无法停止 $($record.kind)，请查看 PID $($record.processId)" }
            else { Write-Ok "已停止 $($record.kind)，PID $($record.processId)" }
        }
    }
    if ($remaining.Count) {
        ConvertTo-Json -InputObject @($remaining) | Set-Content -LiteralPath $manifestPath -Encoding UTF8
        throw '部分本地进程未能停止；登记清单已保留。请检查进程权限与日志。'
    }
    else { Remove-Item -LiteralPath $manifestPath -Force }
}

function Export-LawargSourceArchive([string]$SourceRoot, [string]$Destination) {
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $sourceBase = [IO.Path]::GetFullPath($SourceRoot).TrimEnd('\', '/')
    $archivePath = [IO.Path]::GetFullPath($Destination)
    $archiveParent = Split-Path -Parent $archivePath
    $requiredFiles = @('README.md', '.env.example', 'docker-compose.yml', 'backend/pom.xml', 'backend/Dockerfile',
        'backend/src/main/resources/application.yml', 'backend/src/main/resources/db/migration/V1__schema.sql',
        'frontend/package.json', 'frontend/package-lock.json', 'frontend/Dockerfile', 'frontend/nginx.conf',
        'scripts/common.ps1', 'scripts/setup.ps1', 'scripts/start.ps1', 'scripts/stop.ps1', 'scripts/test.ps1', 'scripts/package.ps1')
    foreach ($relative in $requiredFiles) {
        if (-not (Test-Path -LiteralPath (Join-Path $sourceBase $relative) -PathType Leaf)) { throw "源码交付文件缺失：$relative" }
    }
    New-Item -ItemType Directory -Force -Path $archiveParent | Out-Null
    if (Test-Path -LiteralPath $archivePath) { throw "压缩包已存在：$archivePath" }
    $excludedDirs = @('.git', '.tools', '.m2', '.npm', 'node_modules', 'target', 'dist', 'dist-package', '.vite', '.venv', 'venv',
        '__pycache__', '.pytest_cache', '.idea', '.vscode', 'data', 'uploads', 'logs', '.cache', 'coverage')
    $rootFiles = @('README.md', 'AGENTS.md', '.gitignore', '.gitattributes', '.env.example', 'docker-compose.yml')
    $files = New-Object 'System.Collections.Generic.List[string]'
    function Add-SourceFiles([string]$Directory) {
        foreach ($entry in Get-ChildItem -LiteralPath $Directory -Force) {
            if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
            if ($entry.PSIsContainer) {
                if ($entry.Name -notin $excludedDirs) { Add-SourceFiles $entry.FullName }
            } else {
                if (($entry.Name -like '.env*' -and $entry.Name -ne '.env.example') -or
                    $entry.Name -in @('case-ordinary.txt', 'case-guiding.txt', 'Thumbs.db', '.DS_Store') -or
                    $entry.Name -match '\.(key|pem|p12|pfx|keystore|jks|log(\..*)?|tmp|temp|dump|backup|db|sqlite3?|pyc|zip|7z|tar|gz|jar|exe|dll|msi|class|iml|swp)$' -or
                    $entry.Name.EndsWith('~')) { continue }
                $files.Add($entry.FullName)
            }
        }
    }
    foreach ($name in $rootFiles) {
        $path = Join-Path $sourceBase $name
        if (Test-Path -LiteralPath $path -PathType Leaf) { $files.Add($path) }
    }
    foreach ($name in @('backend', 'frontend', 'scripts', 'docs')) {
        $path = Join-Path $sourceBase $name
        if (Test-Path -LiteralPath $path -PathType Container) { Add-SourceFiles $path }
    }
    $zip = [IO.Compression.ZipFile]::Open($archivePath, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($path in $files) {
            $relative = $path.Substring($sourceBase.Length + 1).Replace('\', '/')
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $path, $relative,
                [IO.Compression.CompressionLevel]::Optimal) | Out-Null
        }
    } finally { $zip.Dispose() }
    $verifyZip = [IO.Compression.ZipFile]::OpenRead($archivePath)
    try {
        $entryNames = @($verifyZip.Entries | ForEach-Object { $_.FullName })
        foreach ($relative in $requiredFiles) {
            if ($entryNames -notcontains $relative) { throw "压缩包清单缺失：$relative" }
        }
    } finally { $verifyZip.Dispose() }
}

function Ensure-DotEnv {
    $envFile = Join-Path $Root '.env'
    $example = Join-Path $Root '.env.example'
    if (-not (Test-Path $envFile) -and (Test-Path $example)) {
        Copy-Item $example $envFile
        Write-Ok '已根据 .env.example 创建 .env（本地演示配置）'
    }
}
