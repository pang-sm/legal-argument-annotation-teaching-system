# 启动系统。
#
#   .\scripts\start.ps1                 # 自动选择：Docker 可用则一键启动，否则本地模式
#   .\scripts\start.ps1 -Mode docker    # 强制 Docker Compose
#   .\scripts\start.ps1 -Mode local     # 本机 PostgreSQL + 本地后端与前端开发服务器
#
param(
    [ValidateSet('auto', 'docker', 'local')]
    [string]$Mode = 'auto'
)

. "$PSScriptRoot\common.ps1"

Ensure-DotEnv

# 读取 .env 到当前进程环境
$envFile = Join-Path $Root '.env'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith('#') -and $line.Contains('=')) {
            $parts = $line.Split('=', 2)
            [Environment]::SetEnvironmentVariable($parts[0].Trim(), $parts[1].Trim(), 'Process')
        }
    }
}

$webPort = if ($env:LAWARG_WEB_PORT) { $env:LAWARG_WEB_PORT } else { '8080' }

if ($Mode -eq 'auto') {
    $dockerReady = Assert-Docker
    $Mode = if ($dockerReady) { 'docker' } else { 'local' }
    Write-Ok "启动模式：$Mode"
}

function Wait-Health([string]$Url, [int]$Seconds = 90) {
    for ($i = 0; $i -lt $Seconds; $i++) {
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($response.StatusCode -eq 200) { return $true }
        } catch { }
        Start-Sleep -Seconds 1
    }
    return $false
}

if ($Mode -eq 'docker') {
    if (-not (Assert-Docker)) {
        Write-Err 'Docker 守护进程不可用。请启动 Docker Desktop，或使用 -Mode local。'
        exit 1
    }
    Write-Step '构建并启动容器（首次构建需要下载依赖，可能数分钟）'
    & docker compose up -d --build
    if ($LASTEXITCODE -ne 0) {
        Write-Err 'docker compose 启动失败，请查看上方日志。'
        exit 1
    }
    Write-Step '等待后端健康检查'
    if (Wait-Health 'http://localhost:8081/api/v1/health') {
        Write-Ok '后端已就绪'
    } else {
        Write-Warn2 '后端健康检查超时，请运行 docker compose logs backend 查看原因'
    }
    Write-Step '系统已启动'
    Write-Host "    访问地址： http://localhost:$webPort" -ForegroundColor Green
    Write-Host "    演示账号： admin / creator / annotator_a / annotator_b / adjudicator / student_a / student_b"
    $seedPassword = if ($env:LAWARG_SEED_PASSWORD) { $env:LAWARG_SEED_PASSWORD } else { 'demo1234' }
    Write-Host "    演示口令： $seedPassword（仅本地演示）"
    Write-Host "    停止服务： .\scripts\stop.ps1"
    exit 0
}

# ---------------------------------------------------------------- 本地模式
Assert-Java21
Assert-Node
$mvn = Ensure-Maven

$dbHost = 'localhost'
if ($env:LAWARG_DB_URL -match '//([^:/]+)') { $dbHost = $Matches[1] }
Write-Step "检查数据库 $dbHost"

$dockerAvailable = Assert-Docker
$dbRunning = $false
try {
    $tcp = New-Object System.Net.Sockets.TcpClient
    $dbPort = if ($env:LAWARG_DB_PORT) { [int]$env:LAWARG_DB_PORT } else { 5432 }
    $tcp.Connect($dbHost, $dbPort)
    $dbRunning = $tcp.Connected
    $tcp.Close()
} catch { $dbRunning = $false }

if (-not $dbRunning) {
    if ($dockerAvailable) {
        Write-Step '仅启动 PostgreSQL 容器'
        & docker compose up -d db
        if ($LASTEXITCODE -ne 0) { Write-Err '数据库启动失败'; exit 1 }
        Start-Sleep -Seconds 5
    } else {
        Write-Err "无法连接数据库 $dbHost。请先安装 PostgreSQL 16 并创建数据库，或启动 Docker Desktop。"
        exit 1
    }
} else {
    Write-Ok '数据库端口可连接'
}

Write-Step '构建后端'
Push-Location $BackendDir
try {
    if ($mvn -eq 'mvn') { & mvn -B -q -DskipTests package }
    else { & $mvn -B -q -DskipTests package }
    if ($LASTEXITCODE -ne 0) { Write-Err '后端构建失败'; exit 1 }
} finally { Pop-Location }

Write-Step '启动后端（新窗口）'
$jar = Get-ChildItem (Join-Path $BackendDir 'target\law-argument-annotation-*.jar') | Select-Object -First 1
if (-not $jar) { Write-Err '未找到后端 jar'; exit 1 }
$backendArgs = @(
    '-jar', $jar.FullName
)
$backend = Start-Process -FilePath 'java' -ArgumentList $backendArgs -WorkingDirectory $BackendDir -PassThru -WindowStyle Minimized
Write-Ok "后端进程 PID $($backend.Id)"

if (-not (Wait-Health 'http://localhost:8080/api/v1/health')) {
    Write-Warn2 '后端健康检查超时，请查看后端窗口日志'
}

Write-Step '启动前端开发服务器（新窗口）'
$frontend = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', 'npm run dev' -WorkingDirectory $FrontendDir -PassThru
Write-Ok "前端进程 PID $($frontend.Id)"

Write-Step '系统已启动'
$frontendPort = if ($env:LAWARG_FRONTEND_PORT) { $env:LAWARG_FRONTEND_PORT } else { '5173' }
Write-Host "    前端地址： http://localhost:$frontendPort" -ForegroundColor Green
Write-Host "    后端地址： http://localhost:8080/api/v1/health"
Write-Host "    停止服务： .\scripts\stop.ps1"
