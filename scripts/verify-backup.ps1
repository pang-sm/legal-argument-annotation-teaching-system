$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\common.ps1"
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('lawarg-backup-test-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $testRoot | Out-Null
try {
    $pgData = Join-Path $testRoot 'pg'
    $storage = Join-Path $testRoot 'storage'
    New-Item -ItemType Directory -Path $pgData,$storage | Out-Null
    Set-Content -LiteralPath (Join-Path $pgData 'PG_VERSION') -Value '16'
    Set-Content -LiteralPath (Join-Path $pgData 'fake.control') -Value 'db-checksum-fixture'
    Set-Content -LiteralPath (Join-Path $storage 'result.json') -Value '{"snapshot":"fixture"}'
    $config = Join-Path $testRoot 'test.env'
    Set-Content -LiteralPath $config -Value 'LAWARG_TEST=DEMO_CONFIG_ONLY'
    $backup = Join-Path $testRoot 'backup'
    & "$PSScriptRoot\backup.ps1" -PgDataDirectory $pgData -StorageDirectory $storage -OutputDirectory $backup -ConfigurationFile $config
    $restoredPg = Join-Path $testRoot 'restored-pg'
    $restoredFiles = Join-Path $testRoot 'restored-files'
    $restoredConfig = Join-Path $testRoot 'restored.env'
    & "$PSScriptRoot\restore.ps1" -BackupDirectory $backup -PgDataDirectory $restoredPg -StorageDirectory $restoredFiles -ConfigurationDestination $restoredConfig
    if ((Get-FileHash (Join-Path $storage 'result.json')).Hash -ne (Get-FileHash (Join-Path $restoredFiles 'result.json')).Hash) { throw 'FAIL: restored file bytes' }
    Write-Host 'PASS: offline database + file copy and hashes'
    if ((Get-FileHash $config).Hash -ne (Get-FileHash $restoredConfig).Hash) { throw 'FAIL: configuration restore' }
    Write-Host 'PASS: matching application configuration restored'
    $rejected = $false
    try { & "$PSScriptRoot\restore.ps1" -BackupDirectory $backup -PgDataDirectory $restoredPg -StorageDirectory $restoredFiles } catch { $rejected = $true }
    if (-not $rejected) { throw 'FAIL: refused overwrite' }
    Write-Host 'PASS: existing destination cannot be overwritten'
    Set-Content -LiteralPath (Join-Path $backup 'storage/result.json') -Value 'corruption'
    $rejected = $false
    try { & "$PSScriptRoot\restore.ps1" -BackupDirectory $backup -PgDataDirectory (Join-Path $testRoot 'bad-pg') -StorageDirectory (Join-Path $testRoot 'bad-storage') -ConfigurationDestination (Join-Path $testRoot 'bad.env') } catch { $rejected = $true }
    if (-not $rejected -or (Test-Path (Join-Path $testRoot 'bad-pg'))) { throw 'FAIL: corruption rejected before writes' }
    Write-Host 'PASS: corruption rejected before creating restore destinations'
    Set-Content -LiteralPath (Join-Path $pgData 'postmaster.pid') -Value '123'
    $rejected = $false
    try { & "$PSScriptRoot\backup.ps1" -PgDataDirectory $pgData -StorageDirectory $storage -OutputDirectory (Join-Path $testRoot 'running') } catch { $rejected = $true }
    if (-not $rejected) { throw 'FAIL: refuses running PostgreSQL' }
    Write-Host 'PASS: active PostgreSQL cannot be cold copied'
} finally {
    $resolvedTest = [IO.Path]::GetFullPath($testRoot)
    if ($resolvedTest.StartsWith([IO.Path]::GetFullPath([IO.Path]::GetTempPath()), [StringComparison]::OrdinalIgnoreCase) -and
        ([IO.Path]::GetFileName($resolvedTest)).StartsWith('lawarg-backup-test-')) {
        Remove-Item -LiteralPath $resolvedTest -Recurse -Force
    }
}
