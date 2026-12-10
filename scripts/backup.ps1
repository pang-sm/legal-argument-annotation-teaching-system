param(
    [Parameter(Mandatory = $true)][string]$PgDataDirectory,
    [Parameter(Mandatory = $true)][string]$StorageDirectory,
    [Parameter(Mandatory = $true)][string]$OutputDirectory,
    [string]$ConfigurationFile
)
. "$PSScriptRoot\backup-common.ps1"
$pgSource = Get-BackupPath $PgDataDirectory
$storageSource = Get-BackupPath $StorageDirectory
$destination = Get-BackupPath $OutputDirectory
Assert-DisjointBackupPaths @($pgSource, $storageSource, $destination)
if (-not (Test-Path -LiteralPath (Join-Path $pgSource 'PG_VERSION')) -or -not (Test-Path -LiteralPath $storageSource -PathType Container)) {
    throw '需要现有 PostgreSQL 数据目录（PG_VERSION）和应用文件目录。'
}
if (Test-Path -LiteralPath (Join-Path $pgSource 'postmaster.pid')) { throw 'PostgreSQL 正在运行或未干净停止；禁止复制在线数据目录。' }
if (Test-Path -LiteralPath $destination) { throw '输出目录已存在；禁止覆盖备份。' }
$pgVersion = (Get-Content -LiteralPath (Join-Path $pgSource 'PG_VERSION') -Raw).Trim()
$beforePg = @(Get-BackupHashes $pgSource)
$beforeFiles = @(Get-BackupHashes $storageSource)
$configuration = $null
if ($ConfigurationFile) {
    $configSource = Get-BackupPath $ConfigurationFile
    if (-not (Test-Path -LiteralPath $configSource -PathType Leaf)) { throw '配置文件不存在。' }
    $configuration = [pscustomobject]@{ sha256 = (Get-FileHash -LiteralPath $configSource -Algorithm SHA256).Hash;
        bytes = (Get-Item -LiteralPath $configSource).Length }
}
New-Item -ItemType Directory -Path $destination | Out-Null
Copy-Item -LiteralPath $pgSource -Destination (Join-Path $destination 'postgres') -Recurse -Force
Copy-Item -LiteralPath $storageSource -Destination (Join-Path $destination 'storage') -Recurse -Force
Assert-BackupHashes (Join-Path $destination 'postgres') $beforePg
Assert-BackupHashes (Join-Path $destination 'storage') $beforeFiles
Assert-BackupHashes $pgSource $beforePg
Assert-BackupHashes $storageSource $beforeFiles
if (Test-Path -LiteralPath (Join-Path $pgSource 'postmaster.pid')) { throw '备份过程中 PostgreSQL 已启动；备份不可用。' }
if ($configuration) {
    $configCopy = Join-Path $destination 'configuration.env'
    Copy-Item -LiteralPath $configSource -Destination $configCopy
    if ((Get-FileHash -LiteralPath $configCopy -Algorithm SHA256).Hash -ne $configuration.sha256) { throw '备份期间配置发生变化。' }
}
$manifest = [pscustomobject]@{ format = 'LAWARG_OFFLINE_BACKUP_V1'; createdAt = [DateTime]::UtcNow.ToString('o');
    postgresMajor = $pgVersion; postgres = $beforePg; storage = $beforeFiles; configuration = $configuration }
$manifest | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $destination 'manifest.json') -Encoding UTF8
Write-Host "离线备份已完成（PG $pgVersion），数据库与文件 SHA-256 已核对：$destination"
