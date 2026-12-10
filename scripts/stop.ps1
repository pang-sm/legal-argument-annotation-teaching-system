# 默认仅停止服务，保留全部数据库和文件卷。
param([switch]$RemoveVolumes, [ValidateSet('auto', 'docker', 'local')][string]$Mode = 'auto')
. "$PSScriptRoot\common.ps1"
if ($Mode -eq 'docker' -and -not (Assert-Docker)) { throw 'Docker 不可连接，无法确认容器停止状态。' }
if ($Mode -ne 'local' -and (Assert-Docker)) {
    Write-Step '停止 Docker Compose 服务'
    Push-Location $Root
    try {
        if ($RemoveVolumes) { & docker compose down -v }
        else { & docker compose down }
        if ($LASTEXITCODE -ne 0) {
            if ($Mode -eq 'docker') { throw 'Docker 停止失败；未确认容器状态。' }
            Write-Warn2 'Docker 不可连接或未启动；继续停止本项目登记的本地进程。'
        } else { Write-Ok 'Docker 服务已停止' }
    } finally { Pop-Location }
}
Write-Step '停止本项目登记的本地进程'
Stop-LawargLocalProcesses
if ($RemoveVolumes) { Write-Warn2 '已请求删除 Docker 数据卷；以 Docker 执行结果为准。' }
else { Write-Ok '未请求删除数据库与文件卷。' }
