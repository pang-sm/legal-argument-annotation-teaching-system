# 维护窗口离线备份工具。必须先停止应用和 PostgreSQL；不备份到源码目录。
$ErrorActionPreference = 'Stop'
function Get-BackupPath([string]$Path) {
    $full = [IO.Path]::GetFullPath($Path).TrimEnd('\', '/')
    $cursor = $full
    while ($cursor) {
        if (Test-Path -LiteralPath $cursor) {
            $entry = Get-Item -LiteralPath $cursor -Force
            if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '备份路径及其祖先不能是符号链接或目录联接。' }
        }
        $parent = [IO.Directory]::GetParent($cursor)
        $cursor = if ($parent) { $parent.FullName } else { $null }
    }
    return $full
}
function Assert-DisjointBackupPaths([string[]]$Paths) {
    for ($i = 0; $i -lt $Paths.Count; $i++) {
        for ($j = $i + 1; $j -lt $Paths.Count; $j++) {
            $a = (Get-BackupPath $Paths[$i]) + [IO.Path]::DirectorySeparatorChar
            $b = (Get-BackupPath $Paths[$j]) + [IO.Path]::DirectorySeparatorChar
            if ($a.StartsWith($b, [StringComparison]::OrdinalIgnoreCase) -or $b.StartsWith($a, [StringComparison]::OrdinalIgnoreCase)) {
                throw '备份、数据库和文件目录必须互不相同且不能互相嵌套。'
            }
        }
    }
}
function Get-BackupHashes([string]$Directory) {
    $base = Get-BackupPath $Directory
    $entries = @(Get-ChildItem -LiteralPath $base -Force -Recurse)
    if (@($entries | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }).Count) {
        throw '备份目录含符号链接/目录联接，不能保证数据库和文件集完整性。'
    }
    return @($entries | Where-Object { -not $_.PSIsContainer } | Sort-Object FullName | ForEach-Object {
        [pscustomobject]@{ path = $_.FullName.Substring($base.Length + 1).Replace('\', '/');
            bytes = $_.Length; sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash }
    })
}
function Assert-BackupHashes([string]$Directory, $Expected) {
    $actual = @(Get-BackupHashes $Directory)
    if ($actual.Count -ne @($Expected).Count) { throw '备份文件清单数量不符。' }
    $map = @{}
    foreach ($entry in $actual) { $map[$entry.path] = $entry }
    $seen = @{}
    foreach ($entry in @($Expected)) {
        if ($seen.ContainsKey([string]$entry.path) -or -not $map.ContainsKey([string]$entry.path)) { throw '备份清单路径非法、重复或文件缺失。' }
        $seen[[string]$entry.path] = $true
        $item = $map[[string]$entry.path]
        if ($item.sha256 -ne $entry.sha256 -or $item.bytes -ne $entry.bytes) { throw "备份摘要不符：$($entry.path)" }
    }
}
