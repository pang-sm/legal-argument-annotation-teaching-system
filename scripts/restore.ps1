param(
    [Parameter(Mandatory = $true)][string]$BackupDirectory,
    [Parameter(Mandatory = $true)][string]$PgDataDirectory,
    [Parameter(Mandatory = $true)][string]$StorageDirectory,
    [string]$ConfigurationDestination
)
. "$PSScriptRoot\backup-common.ps1"
$backup = Get-BackupPath $BackupDirectory
$pgTarget = Get-BackupPath $PgDataDirectory
$storageTarget = Get-BackupPath $StorageDirectory
Assert-DisjointBackupPaths @($backup, $pgTarget, $storageTarget)
if ((Test-Path -LiteralPath $pgTarget) -or (Test-Path -LiteralPath $storageTarget)) { throw '恢复目标必须不存在，禁止覆盖任何现有数据库或文件。' }
$manifest = Get-Content -LiteralPath (Join-Path $backup 'manifest.json') -Raw -Encoding UTF8 | ConvertFrom-Json
if ($manifest.format -ne 'LAWARG_OFFLINE_BACKUP_V1') { throw '备份格式不支持。' }
Assert-BackupHashes (Join-Path $backup 'postgres') $manifest.postgres
Assert-BackupHashes (Join-Path $backup 'storage') $manifest.storage
if (Test-Path -LiteralPath (Join-Path $backup 'postgres/postmaster.pid')) { throw '备份包含运行锁，不允许恢复。' }
$pgVersion = (Get-Content -LiteralPath (Join-Path $backup 'postgres/PG_VERSION') -Raw).Trim()
if ($pgVersion -ne $manifest.postgresMajor) { throw 'PostgreSQL 主版本与清单不符。' }
if ($manifest.configuration) {
    if (-not $ConfigurationDestination) { throw '备份包含配置，请明确指定新的 ConfigurationDestination。' }
    $configTarget = Get-BackupPath $ConfigurationDestination
    Assert-DisjointBackupPaths @($backup, $pgTarget, $storageTarget, $configTarget)
    if (Test-Path -LiteralPath $configTarget) { throw '配置恢复目标已存在，禁止覆盖。' }
    $configSource = Join-Path $backup 'configuration.env'
    if ((Get-FileHash -LiteralPath $configSource -Algorithm SHA256).Hash -ne $manifest.configuration.sha256 -or
        (Get-Item -LiteralPath $configSource).Length -ne $manifest.configuration.bytes) { throw '配置备份摘要不符。' }
}
Copy-Item -LiteralPath (Join-Path $backup 'postgres') -Destination $pgTarget -Recurse -Force
Copy-Item -LiteralPath (Join-Path $backup 'storage') -Destination $storageTarget -Recurse -Force
Assert-BackupHashes $pgTarget $manifest.postgres
Assert-BackupHashes $storageTarget $manifest.storage
if ($manifest.configuration) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $configTarget) | Out-Null
    Copy-Item -LiteralPath $configSource -Destination $configTarget
    if ((Get-FileHash -LiteralPath $configTarget -Algorithm SHA256).Hash -ne $manifest.configuration.sha256) { throw '恢复后配置摘要不符。' }
}
Write-Host "已恢复并核对摘要；请使用兼容的 PostgreSQL $pgVersion 二进制启动，配置匹配的文件路径。"
