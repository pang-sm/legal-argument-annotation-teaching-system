# 停止系统。默认保留数据库卷与文件存储，不删除任何业务数据。
#
#   .\scripts\stop.ps1
#   .\scripts\stop.ps1 -RemoveVolumes   # 同时删除数据库与存储卷（谨慎）
#
param(
    [switch]$RemoveVolumes
)

. "$PSScriptRoot\common.ps1"

Write-Step '停止 Docker 服务'
if (Test-Command 'docker') {
    try {
        Push-Location $Root
        if ($RemoveVolumes) {
            & docker compose down -v
        } else {
            & docker compose down
        }
        Pop-Location
        Write-Ok 'Docker 服务已停止'
    } catch {
        Write-Warn2 'docker compose 停止失败或未启动'
    }
} else {
    Write-Warn2 '未安装 Docker，跳过'
}

Write-Step '停止本地进程'
$ports = 8080, 5173
foreach ($port in $ports) {
    $connections = netstat -ano | Select-String ":$port\s+.*LISTENING"
    foreach ($line in $connections) {
        $pid = ($line.ToString().Trim() -split '\s+')[-1]
        if ($pid -and $pid -ne '0') {
            try {
                Stop-Process -Id ([int]$pid) -Force -ErrorAction Stop
                Write-Ok "已停止监听 $port 的进程 PID $pid"
            } catch {
                Write-Warn2 "无法停止 PID $pid"
            }
        }
    }
}

if ($RemoveVolumes) {
    Write-Warn2 '已按参数删除数据库与存储卷。'
} else {
    Write-Ok '数据库与上传文件均保留，可再次 start 继续使用。'
}
