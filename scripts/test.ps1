# 运行全部自动化测试。
#
#   .\scripts\test.ps1              # 后端 + 前端
#   .\scripts\test.ps1 -BackendOnly
#   .\scripts\test.ps1 -FrontendOnly
#
param(
    [switch]$BackendOnly,
    [switch]$FrontendOnly
)

. "$PSScriptRoot\common.ps1"

if ($BackendOnly -and $FrontendOnly) { throw '不能同时指定 BackendOnly 和 FrontendOnly。' }

$failed = $false

if (-not $FrontendOnly) {
    Write-Step '后端单元测试、集成测试与 API 测试'
    Write-Host '    集成测试使用真实 PostgreSQL（嵌入式实例），不依赖 Docker 或本机数据库。'
    Push-Location $BackendDir
    try {
        $mvn = Ensure-Maven
        if ($mvn -eq 'mvn') { & mvn -B test }
        else { & $mvn -B test }
        if ($LASTEXITCODE -ne 0) { $failed = $true }
    } finally { Pop-Location }
}

if (-not $BackendOnly) {
    Write-Step '前端组件与工具测试'
    Push-Location $FrontendDir
    try {
        if (-not (Test-Path 'node_modules')) {
            & npm ci --no-audit --no-fund
            if ($LASTEXITCODE -ne 0) { throw 'npm ci 失败，无法执行前端测试。' }
        }
        & npm test
        if ($LASTEXITCODE -ne 0) { $failed = $true }
    } finally { Pop-Location }
}

Write-Step '测试结果'
if ($failed) {
    Write-Err '存在失败的测试，请查看上方输出。'
    exit 1
}
Write-Ok '全部测试通过'
