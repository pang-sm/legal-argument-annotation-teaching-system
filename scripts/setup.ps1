# 环境检查与依赖准备。首次使用请先运行本脚本，再运行 start.ps1。
#
#   powershell -ExecutionPolicy Bypass -File .\scripts\setup.ps1
#
param(
    [switch]$SkipInstall
)

. "$PSScriptRoot\common.ps1"

Write-Host "法律论证标注与教学支持系统 —— 环境准备" -ForegroundColor White
Write-Host "项目目录：$Root"

Write-Step '检查运行时'
Assert-Java21
Assert-Node
Assert-Npm
$dockerReady = Assert-Docker

Write-Step '准备 Maven'
$mvn = Ensure-Maven

Write-Step '准备环境变量'
Ensure-DotEnv
if (-not (Test-Path (Join-Path $Root '.env'))) {
    Write-Warn2 '未找到 .env，请手动复制 .env.example 并修改数据库口令。'
}

if (-not $SkipInstall) {
    Write-Step '安装前端依赖（npm ci）'
    Push-Location $FrontendDir
    try {
        if (-not (Test-Path 'node_modules')) {
            & npm ci --no-audit --no-fund
            if ($LASTEXITCODE -ne 0) {
                Write-Warn2 'npm ci 失败，尝试 npm install'
                & npm install --no-audit --no-fund
            }
        } else {
            Write-Ok 'node_modules 已存在，跳过安装'
        }
    } finally {
        Pop-Location
    }

    Write-Step '预取后端依赖（Maven）'
    Push-Location $BackendDir
    try {
        if ($mvn -eq 'mvn') { & mvn -B -q -DskipTests dependency:go-offline }
        else { & $mvn -B -q -DskipTests dependency:go-offline }
        Write-Ok '后端依赖已就绪'
    } finally {
        Pop-Location
    }
}

Write-Step '准备完成'
if ($dockerReady) {
    Write-Ok '推荐运行： .\scripts\start.ps1          （Docker Compose 一键启动）'
} else {
    Write-Warn2 'Docker 不可用，将使用本地模式：需要本机已有 PostgreSQL 16'
    Write-Ok '本地运行： .\scripts\start.ps1 -Mode local'
}
Write-Host "    测试：     .\scripts\test.ps1"
Write-Host "    停止：     .\scripts\stop.ps1"
