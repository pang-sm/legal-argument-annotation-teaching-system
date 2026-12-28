# 构建并验证交付源码包，支持仅打包源码（用于清单回归）。
param([switch]$SkipTests, [switch]$SourceOnly, [string]$OutputPath)
. "$PSScriptRoot\common.ps1"
# 源码包也必须能初始化空库和升级旧库，缺少任一已发布迁移都应在构建前报错。
foreach ($relative in @('.gitattributes', 'backend/.dockerignore', 'frontend/.dockerignore',
        'backend/src/main/resources/application-production.yml', 'backend/src/main/resources/seed/guide-v1.2.json',
        'backend/src/main/resources/seed/synthetic-ordinary.txt', 'backend/src/main/resources/seed/synthetic-guiding.txt')) {
    if (-not (Test-Path -LiteralPath (Join-Path $Root $relative) -PathType Leaf)) {
        throw "源码交付文件缺失：$relative"
    }
}
$migrations = Get-ChildItem -LiteralPath (Join-Path $BackendDir 'src/main/resources/db/migration') -Filter '*.sql' -File
foreach ($version in 1..21) {
    if (@($migrations | Where-Object { $_.Name -clike "V${version}__*.sql" }).Count -ne 1) {
        throw "Flyway 迁移 V$version 缺失或重复"
    }
}

if (-not $SourceOnly) {
    Assert-Java21
    Assert-Node
    Assert-Npm
    $mvn = Ensure-Maven
    Write-Step '构建后端'
    Push-Location $BackendDir
    try {
        $mvnArgs = @('-B', 'package')
        if ($SkipTests) { $mvnArgs += '-DskipTests' }
        & $mvn @mvnArgs
        if ($LASTEXITCODE -ne 0) { throw '后端构建或测试失败' }
    } finally { Pop-Location }
    Write-Step '测试与构建前端'
    Push-Location $FrontendDir
    try {
        & npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'npm ci 失败，未生成交付包' }
        if (-not $SkipTests) {
            & npm test
            if ($LASTEXITCODE -ne 0) { throw '前端测试失败，未生成交付包' }
        }
        & npm run build
        if ($LASTEXITCODE -ne 0) { throw '前端构建失败，未生成交付包' }
    } finally { Pop-Location }
}
if (-not $OutputPath) {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $OutputPath = Join-Path $Root "dist-package\lawarg-source-$stamp.zip"
}
Write-Step '生成源码包（包含隐藏配置示例，排除私有配置、原始文书、依赖、工具与运行数据）'
Export-LawargSourceArchive -SourceRoot $Root -Destination $OutputPath
Write-Ok "源码包：$([IO.Path]::GetFullPath($OutputPath))"
Write-Ok "大小：$((Get-Item -LiteralPath $OutputPath).Length) bytes"
