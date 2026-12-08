# 公共函数：环境检查、日志、Maven 引导。被其它脚本 dot-source 引入。

# 使用 Continue：原生命令（java/docker/npm）写 stderr 时不会终止脚本；
# 所有失败分支都显式检查 $LASTEXITCODE 或使用 Test-Path。
$ErrorActionPreference = 'Continue'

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
            Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
            Expand-Archive -Path $zip -DestinationPath $ToolsDir -Force
            Remove-Item $zip -Force
        } catch {
            Write-Err "Maven 下载失败：$($_.Exception.Message)。请手动安装 Maven 3.9 或使用 Docker 方式启动。"
            exit 1
        }
    }
    Write-Ok "Maven 位于 $mvn"
    return $mvn
}

function Ensure-DotEnv {
    $envFile = Join-Path $Root '.env'
    $example = Join-Path $Root '.env.example'
    if (-not (Test-Path $envFile) -and (Test-Path $example)) {
        Copy-Item $example $envFile
        Write-Ok '已根据 .env.example 创建 .env（本地演示配置）'
    }
}
