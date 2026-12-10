# 从项目 .env 启动；失败返回非零，后台日志保存在 .tools/logs。
param([ValidateSet('auto', 'docker', 'local')][string]$Mode = 'auto', [int]$HealthTimeout = 90)
. "$PSScriptRoot\common.ps1"
Ensure-DotEnv
Import-LawargEnvironment
if ($Mode -eq 'auto') { $Mode = if (Assert-Docker) { 'docker' } else { 'local' } }
$webPort = if ($env:LAWARG_WEB_PORT) { $env:LAWARG_WEB_PORT } else { '8080' }
$backendPort = if ($env:LAWARG_PORT) { $env:LAWARG_PORT } else { '8080' }
$frontendPort = if ($env:LAWARG_FRONTEND_PORT) { $env:LAWARG_FRONTEND_PORT } else { '5173' }
if ($Mode -eq 'docker') {
    if (-not (Assert-Docker)) { throw 'Docker 不可用。请启动 Docker Desktop，或配置 PostgreSQL 后使用 -Mode local。' }
    Push-Location $Root
    try {
        & docker compose up -d --build
        if ($LASTEXITCODE -ne 0) { throw 'Docker Compose 构建或启动失败，请检查上方日志。' }
        $debugPort = if ($env:LAWARG_BACKEND_DEBUG_PORT) { $env:LAWARG_BACKEND_DEBUG_PORT } else { '8081' }
        if (-not (Wait-LawargHealth "http://localhost:$debugPort/api/v1/health" $HealthTimeout)) {
            throw '后端或数据库健康检查超时。请运行 docker compose logs backend db；容器保留以便排障。'
        }
        if (-not (Wait-LawargHealth "http://localhost:$webPort/api/v1/health" $HealthTimeout)) {
            throw '前端代理健康检查超时。请运行 docker compose logs frontend。'
        }
    } finally { Pop-Location }
    Write-Ok "系统已启动：http://localhost:$webPort"
    exit 0
}
Assert-Java21
Assert-Node
Assert-Npm
$manifestPath = Join-Path $ToolsDir 'processes.json'
if (Test-Path -LiteralPath $manifestPath) {
    $running = @(Read-LawargProcessRecords $manifestPath | Where-Object { Test-LawargOwnedProcess $_ })
    if ($running.Count) { throw '本项目已有登记的本地进程；请先运行 stop.ps1 -Mode local。' }
}
foreach ($port in @($backendPort, $frontendPort)) {
    $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, [int]$port)
    try { $listener.Start() } catch { throw "端口 $port 已被占用，请修改 .env 或先停止对应服务。" }
    finally { $listener.Stop() }
}
if ($backendPort -eq $frontendPort) { throw '后端和前端端口必须不同。' }
$dbUrl = if ($env:LAWARG_DB_URL) { $env:LAWARG_DB_URL } else {
    $dbName = if ($env:LAWARG_DB_NAME) { $env:LAWARG_DB_NAME } else { 'lawarg' }
    $dbPort = if ($env:LAWARG_DB_PORT) { $env:LAWARG_DB_PORT } else { '5432' }
    "jdbc:postgresql://localhost:$dbPort/$dbName"
}
try { $dbUri = [Uri]($dbUrl -replace '^jdbc:', '') } catch { throw 'LAWARG_DB_URL 不是有效的 PostgreSQL JDBC URL。' }
$connectPort = if ($dbUri.Port -gt 0) { $dbUri.Port } else { 5432 }
$tcp = New-Object Net.Sockets.TcpClient
try {
    $connect = $tcp.ConnectAsync($dbUri.Host, $connectPort)
    if (-not $connect.Wait(3000) -or -not $tcp.Connected) { throw 'unavailable' }
} catch {
    throw "无法连接 PostgreSQL $($dbUri.Host):$connectPort。请先创建数据库与账号；Docker 模式可自动初始化数据库。"
} finally { $tcp.Dispose() }
$env:LAWARG_DB_URL = $dbUrl
$env:LAWARG_BACKEND_URL = "http://localhost:$backendPort"
$storageDir = if ($env:LAWARG_STORAGE_DIR) { $env:LAWARG_STORAGE_DIR } else { './data/storage' }
if (-not [IO.Path]::IsPathRooted($storageDir)) { $storageDir = Join-Path $BackendDir $storageDir }
$env:LAWARG_STORAGE_DIR = [IO.Path]::GetFullPath($storageDir)
$mvn = Ensure-Maven
Write-Step '构建后端'
Push-Location $BackendDir
try {
    & $mvn -B -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw '后端构建失败，未启动服务。' }
} finally { Pop-Location }
if (-not (Test-Path -LiteralPath (Join-Path $FrontendDir 'node_modules'))) {
    Push-Location $FrontendDir
    try {
        & npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw '前端 npm ci 失败，未启动服务。' }
    } finally { Pop-Location }
}
$logDir = Join-Path $ToolsDir 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
try {
    $jar = Get-ChildItem -LiteralPath (Join-Path $BackendDir 'target') -Filter 'law-argument-annotation-*.jar' | Select-Object -First 1
    if (-not $jar) { throw '未找到后端 JAR。' }
    $backend = Start-Process -FilePath 'java' -ArgumentList @('-jar', ('"' + $jar.FullName + '"')) -WorkingDirectory $BackendDir -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logDir 'backend.out.log') -RedirectStandardError (Join-Path $logDir 'backend.err.log')
    Save-LawargProcess $backend 'backend'
    if (-not (Wait-LawargHealth "http://localhost:$backendPort/api/v1/health" $HealthTimeout)) {
        throw "后端健康检查失败。请查看 $logDir\backend.*.log（检查数据库认证与 Flyway）。"
    }
    $frontend = Start-Process -FilePath $env:ComSpec -ArgumentList '/d /s /c "npm.cmd run dev -- --host 127.0.0.1 --strictPort"' -WorkingDirectory $FrontendDir -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logDir 'frontend.out.log') -RedirectStandardError (Join-Path $logDir 'frontend.err.log')
    Save-LawargProcess $frontend 'frontend'
    if (-not (Wait-LawargHealth "http://localhost:$frontendPort/api/v1/health" $HealthTimeout)) {
        throw "前端及代理健康检查失败。请查看 $logDir\frontend.*.log。"
    }
} catch {
    Stop-LawargLocalProcesses
    throw
}
Write-Ok "系统已启动，前端：http://localhost:$frontendPort，后端：http://localhost:$backendPort"
Write-Ok "停止命令：.\scripts\stop.ps1 -Mode local；日志：$logDir"
