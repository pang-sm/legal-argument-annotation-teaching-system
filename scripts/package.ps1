# 构建交付包：后端 jar、前端静态资源，并生成不含依赖与构建产物的 zip。
#
#   .\scripts\package.ps1
#   .\scripts\package.ps1 -SkipTests
#
param(
    [switch]$SkipTests
)

. "$PSScriptRoot\common.ps1"

$mvn = Ensure-Maven

Write-Step '构建后端'
Push-Location $BackendDir
try {
    $mvnArgs = @('-B', 'package')
    if ($SkipTests) { $mvnArgs += '-DskipTests' }
    if ($mvn -eq 'mvn') { & mvn @mvnArgs } else { & $mvn @mvnArgs }
    if ($LASTEXITCODE -ne 0) { Write-Err '后端构建失败'; exit 1 }
    Write-Ok '后端 jar 已生成'
} finally { Pop-Location }

Write-Step '构建前端'
Push-Location $FrontendDir
try {
    if (-not (Test-Path 'node_modules')) { & npm ci --no-audit --no-fund }
    & npm run build
    if ($LASTEXITCODE -ne 0) { Write-Err '前端构建失败'; exit 1 }
    Write-Ok '前端静态资源已生成'
} finally { Pop-Location }

Write-Step '生成源码压缩包（排除依赖与构建产物）'
$stamp = Get-Date -Format 'yyyyMMdd-HHmm'
$outDir = Join-Path $Root 'dist-package'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$zipPath = Join-Path $outDir "lawarg-source-$stamp.zip"

$exclude = @(
    'backend\target\*',
    'frontend\node_modules\*',
    'frontend\dist\*',
    'frontend\.vite\*',
    '.tools\*',
    'data\*',
    'dist-package\*',
    '.git\*',
    '*.log'
)

$staging = Join-Path $env:TEMP "lawarg-package-$stamp"
if (Test-Path $staging) { Remove-Item $staging -Recurse -Force }
New-Item -ItemType Directory -Force -Path $staging | Out-Null

# 显式排除依赖与构建产物目录
$dirExcludes = @(
    (Join-Path $Root 'backend\target'),
    (Join-Path $Root 'frontend\node_modules'),
    (Join-Path $Root 'frontend\dist'),
    (Join-Path $Root 'frontend\.vite'),
    (Join-Path $Root '.tools'),
    (Join-Path $Root 'data'),
    (Join-Path $Root 'dist-package'),
    (Join-Path $Root '.git')
)
$args2 = @($Root, $staging, '/E', '/NFL', '/NDL', '/NJH', '/NJS', '/NP', '/XD') + $dirExcludes
& robocopy @args2 | Out-Null
if ($LASTEXITCODE -ge 8) { Write-Err '复制源码失败'; exit 1 }

if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipPath -CompressionLevel Optimal
Remove-Item $staging -Recurse -Force
Write-Ok "已生成 $zipPath"
Write-Host "    源码包不包含 node_modules、target、dist、数据库数据与本地工具。"
