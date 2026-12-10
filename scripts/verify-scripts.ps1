# 独立行为回归；不依赖 Pester，兼容 Windows PowerShell 5.1。
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\common.ps1"
$ErrorActionPreference = 'Stop'
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('lawarg-script-test-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $testRoot | Out-Null
$passed = 0
function Assert-True([bool]$Condition, [string]$Name) {
    if (-not $Condition) { throw "FAIL: $Name" }
    $script:passed++
    Write-Host "PASS: $Name"
}
try {
    foreach ($relative in @('backend/src/main/resources/seed', 'backend/src/main/resources/db/migration', 'frontend/src', 'scripts', 'docs',
            'frontend/node_modules', 'backend/target', 'backend/.m2/repository', '.tools', '.venv', 'logs', 'data')) {
        New-Item -ItemType Directory -Path (Join-Path $testRoot $relative) -Force | Out-Null
    }
    foreach ($relative in @('README.md', '.gitignore', '.env.example', 'docker-compose.yml',
            'backend/pom.xml', 'backend/Dockerfile', 'frontend/package.json', 'frontend/package-lock.json',
            'frontend/Dockerfile', 'frontend/nginx.conf', 'frontend/src/App.vue', 'scripts/start.ps1', 'scripts/common.ps1',
            'scripts/setup.ps1', 'scripts/stop.ps1', 'scripts/test.ps1', 'scripts/package.ps1', 'docs/architecture.md',
            'backend/src/main/resources/db/migration/V1__schema.sql',
            'backend/src/main/resources/application.yml', 'backend/src/main/resources/seed/synthetic-ordinary.txt')) {
        Set-Content -LiteralPath (Join-Path $testRoot $relative) -Value 'source fixture'
    }
    foreach ($relative in @('.env', 'frontend/.env.local', 'backend/src/main/resources/seed/case-ordinary.txt',
            'backend/src/main/resources/seed/case-guiding.txt', 'backend/target/app.jar',
            'frontend/node_modules/secret.js', '.tools/maven.exe', '.venv/python.exe', 'logs/server.log',
            'data/postgresql.conf', 'frontend/src/debug.log', 'docs/private.key', 'backend/client.p12', 'backend/.m2/repository/cache.xml')) {
        Set-Content -LiteralPath (Join-Path $testRoot $relative) -Value 'PRIVATE_SENTINEL_DO_NOT_PACKAGE'
    }
    $archive = Join-Path $testRoot 'source.zip'
    Export-LawargSourceArchive -SourceRoot $testRoot -Destination $archive
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        $names = @($zip.Entries | ForEach-Object { $_.FullName.Replace('\', '/') })
        foreach ($required in @('.env.example', '.gitignore', 'backend/pom.xml', 'frontend/package-lock.json',
                'backend/src/main/resources/application.yml', 'scripts/start.ps1', 'docs/architecture.md')) {
            Assert-True ($names -contains $required) "ZIP includes $required"
        }
        Assert-True ($names.Count -eq 21) 'ZIP excludes all private/runtime sentinel files'
        foreach ($entry in $zip.Entries) {
            $reader = New-Object IO.StreamReader($entry.Open())
            try { Assert-True (-not $reader.ReadToEnd().Contains('PRIVATE_SENTINEL')) "No private bytes in $($entry.FullName)" }
            finally { $reader.Dispose() }
        }
    } finally { $zip.Dispose() }
    $emptySource = Join-Path $testRoot 'empty-source'
    New-Item -ItemType Directory -Path $emptySource | Out-Null
    $refused = $false
    try { Export-LawargSourceArchive -SourceRoot $emptySource -Destination (Join-Path $testRoot 'invalid.zip') }
    catch { $refused = $true }
    Assert-True ($refused -and -not (Test-Path (Join-Path $testRoot 'invalid.zip'))) 'Missing delivery files fail before archive creation'

    $envPath = Join-Path $testRoot 'config.env'
    Set-Content -LiteralPath $envPath -Value @('# comment', 'LAWARG_TEST_VALUE="path with spaces"', "LAWARG_TEST_SINGLE='value # literal'")
    Import-LawargEnvironment -Path $envPath
    Assert-True ($env:LAWARG_TEST_VALUE -eq 'path with spaces') 'dotenv strips double quotes'
    Assert-True ($env:LAWARG_TEST_SINGLE -eq 'value # literal') 'dotenv preserves quoted hash'

    $current = Get-Process -Id $PID
    $record = [pscustomobject]@{ processId = $PID; startTicks = $current.StartTime.ToUniversalTime().Ticks.ToString(); executable = $current.Path }
    Assert-True (Test-LawargOwnedProcess $record) 'Owned process identity matches start time and executable'
    $record.startTicks = '1'
    Assert-True (-not (Test-LawargOwnedProcess $record)) 'Reused PID identity is rejected'
    $originalToolsDir = $ToolsDir
    $ToolsDir = Join-Path $testRoot '.tools'
    $ownedChild = Start-Process powershell.exe -ArgumentList '-NoProfile -Command "Start-Sleep -Seconds 120"' -WindowStyle Hidden -PassThru
    $secondOwnedChild = Start-Process powershell.exe -ArgumentList '-NoProfile -Command "Start-Sleep -Seconds 120"' -WindowStyle Hidden -PassThru
    $unrelatedChild = Start-Process powershell.exe -ArgumentList '-NoProfile -Command "Start-Sleep -Seconds 120"' -WindowStyle Hidden -PassThru
    try {
        Save-LawargProcess $ownedChild 'test-owned'
        Save-LawargProcess $secondOwnedChild 'test-owned-second'
        Stop-LawargLocalProcesses
        $ownedChild.WaitForExit(5000) | Out-Null
        $secondOwnedChild.WaitForExit(5000) | Out-Null
        $unrelatedChild.Refresh()
        Assert-True $ownedChild.HasExited 'Stop terminates the recorded project process'
        Assert-True $secondOwnedChild.HasExited 'Stop terminates the second recorded project process on PowerShell 5.1'
        Assert-True (-not $unrelatedChild.HasExited) 'Stop preserves unrelated processes'
        Assert-True (-not (Test-Path (Join-Path $ToolsDir 'processes.json'))) 'Stopped process manifest is cleared'
    } finally {
        $ToolsDir = $originalToolsDir
        foreach ($child in @($ownedChild, $secondOwnedChild, $unrelatedChild)) {
            $child.Refresh()
            if (-not $child.HasExited) { Stop-Process -Id $child.Id -Force }
        }
    }
    # 在独立 PATH 与项目副本里模拟依赖命令失败，验证退出码与失败提示。
    $fixtureRoot = Join-Path $testRoot 'failure-fixture'
    $fixtureScripts = Join-Path $fixtureRoot 'scripts'
    $fakeBin = Join-Path $testRoot 'fake-bin'
    New-Item -ItemType Directory -Path $fixtureScripts,$fakeBin,(Join-Path $fixtureRoot 'backend'),(Join-Path $fixtureRoot 'frontend') -Force | Out-Null
    Copy-Item -LiteralPath "$PSScriptRoot\common.ps1","$PSScriptRoot\setup.ps1","$PSScriptRoot\start.ps1" -Destination $fixtureScripts
    Set-Content -LiteralPath (Join-Path $fakeBin 'java.cmd') -Value @('@echo off', 'echo openjdk version "21.0.1"', 'exit /b 0')
    Set-Content -LiteralPath (Join-Path $fakeBin 'node.cmd') -Value @('@echo off', 'echo v22.0.0', 'exit /b 0')
    Set-Content -LiteralPath (Join-Path $fakeBin 'docker.cmd') -Value @('@echo off', 'exit /b 1')
    Set-Content -LiteralPath (Join-Path $fakeBin 'npm.cmd') -Value @('@echo off', 'exit /b 17')
    Set-Content -LiteralPath (Join-Path $fakeBin 'mvn.cmd') -Value @('@echo off', 'echo Maven fixture', 'exit /b 0')
    Set-Content -LiteralPath (Join-Path $fixtureRoot '.env.example') -Value 'LAWARG_DB_URL=jdbc:postgresql://127.0.0.1:1/unavailable'
    $originalPath = $env:PATH
    $powershellPath = (Get-Command powershell.exe).Source
    try {
        $env:PATH = "$fakeBin;$env:SystemRoot\System32;$env:SystemRoot\System32\WindowsPowerShell\v1.0"
        function Invoke-Fixture([string]$File) {
            $outLog = Join-Path $testRoot ($File + '.out.log')
            $errLog = Join-Path $testRoot ($File + '.err.log')
            $childArgs = '-NoProfile -ExecutionPolicy Bypass -File "' + (Join-Path $fixtureScripts $File) + '" -Mode local'
            $child = Start-Process -FilePath $powershellPath -ArgumentList $childArgs -WindowStyle Hidden -Wait -PassThru -RedirectStandardOutput $outLog -RedirectStandardError $errLog
            return [pscustomobject]@{ code = $child.ExitCode; output = [IO.File]::ReadAllText($outLog) + [IO.File]::ReadAllText($errLog) }
        }
        $failedInstall = Invoke-Fixture 'setup.ps1'
        Assert-True ($failedInstall.code -ne 0 -and $failedInstall.output.Contains('npm ci')) 'Setup fails when npm ci fails'
        Set-Content -LiteralPath (Join-Path $fakeBin 'npm.cmd') -Value @('@echo off', 'exit /b 0')
        Set-Content -LiteralPath (Join-Path $fakeBin 'mvn.cmd') -Value @('@echo off', 'if "%1"=="-v" (echo Maven fixture & exit /b 0)', 'exit /b 23')
        $failedMaven = Invoke-Fixture 'setup.ps1'
        Assert-True ($failedMaven.code -ne 0 -and $failedMaven.output.Contains('Maven')) 'Setup fails when Maven dependency download fails'
        $failedStart = Invoke-Fixture 'start.ps1'
        Assert-True ($failedStart.code -ne 0 -and $failedStart.output.Contains('PostgreSQL')) 'Start fails clearly for unavailable database'
    } finally { $env:PATH = $originalPath }
    Write-Host "Script behavior checks: $passed passed"
} finally {
    Remove-Item Env:LAWARG_TEST_VALUE,Env:LAWARG_TEST_SINGLE -ErrorAction SilentlyContinue
    $resolvedTest = [IO.Path]::GetFullPath($testRoot)
    $tempBase = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    if ($resolvedTest.StartsWith($tempBase, [StringComparison]::OrdinalIgnoreCase) -and
            ([IO.Path]::GetFileName($resolvedTest)).StartsWith('lawarg-script-test-')) {
        Remove-Item -LiteralPath $resolvedTest -Recurse -Force
    }
}
