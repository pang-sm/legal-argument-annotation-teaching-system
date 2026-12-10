# 环境检查与依赖准备。首次使用请先运行本脚本，再运行 start.ps1。
#
#   powershell -ExecutionPolicy Bypass -File .\scripts\setup.ps1
#
param(
    [switch]$SkipInstall,
    [ValidateSet('auto', 'docker', 'local')][string]$Mode = 'auto'
)

. "$PSScriptRoot\common.ps1"

Write-Host "法律论证标注与教学支持系统 —— 环境准备" -ForegroundColor White
Write-Host "项目目录：$Root"

$dockerReady = Assert-Docker
if ($Mode -eq 'docker' -or ($Mode -eq 'auto' -and $dockerReady)) {
    if (-not $dockerReady) { throw 'Docker Desktop 未运行，无法准备 Docker 模式。' }
    & docker compose version
    if ($LASTEXITCODE -ne 0) { throw '需要 Docker Compose v2。' }
    Ensure-DotEnv
    Write-Ok 'Docker 模式已就绪；宿主机无需安装 JDK、Node.js 或 Maven。运行 start.ps1 -Mode docker。'
    exit 0
}

Write-Step '检查运行时'
Assert-Java21
Assert-Node
Assert-Npm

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
        & npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'npm ci 失败；请检查锁文件与网络连接。未完成环境准备。' }
    } finally {
        Pop-Location
    }

    Write-Step '准备后端编译与测试依赖（Maven test-compile，不运行测试）'
    Push-Location $BackendDir
    try {
        if ($mvn -eq 'mvn') { & mvn -B -DskipTests test-compile }
        else { & $mvn -B -DskipTests test-compile }
        if ($LASTEXITCODE -ne 0) { throw 'Maven 依赖下载失败；请检查网络、镜像配置与上方日志。未完成环境准备。' }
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
