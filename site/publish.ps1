<#
.SYNOPSIS
  发布介绍页到 https://afunnypersonlol0.site/junrei_navi/

.EXAMPLE
  .\publish.ps1            # 检查、生成、上传、上线
  .\publish.ps1 -Rollback  # 退回上一次发布的版本
  .\publish.ps1 -Setup     # 让服务器认得 /junrei_navi/，只在第一次或重装主页的 nginx 配置后需要

.NOTES
  需要 ~/.ssh/config 里的 selfpage。
#>
[CmdletBinding()]
param([switch]$Rollback, [switch]$Setup)

$ErrorActionPreference = 'Stop'
$SshHost = 'selfpage'
$RemoteScript = '/tmp/junrei-remote.sh'
# Windows' own bsdtar: Git's GNU tar would read "C:\..." as a remote host.
$Tar = Join-Path $env:SystemRoot 'System32\tar.exe'

function Invoke-Step {
  param([string]$Name, [scriptblock]$Command)
  Write-Host "==> $Name" -ForegroundColor Cyan
  # Native tools print progress on stderr, which PowerShell 5.1 turns into errors under 'Stop'.
  $previous = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  try { & $Command } finally { $ErrorActionPreference = $previous }
  if ($LASTEXITCODE -ne 0) { throw "$Name 失败（$LASTEXITCODE）" }
}

Push-Location $PSScriptRoot
try {
  Invoke-Step '连接服务器' { scp -q deploy/remote.sh "${SshHost}:$RemoteScript" }

  if ($Rollback) {
    Invoke-Step '退回上一版' { ssh $SshHost "bash $RemoteScript rollback" }
    return
  }
  if ($Setup) {
    Invoke-Step '上传 nginx 配置' { scp -q deploy/nginx.conf "${SshHost}:/tmp/junrei-nginx.conf" }
    Invoke-Step '设置 /junrei_navi/' { ssh $SshHost "bash $RemoteScript setup /tmp/junrei-nginx.conf" }
    return
  }

  if (-not (Test-Path node_modules)) { Invoke-Step '安装字体' { npm ci --ignore-scripts --no-audit --no-fund } }
  Invoke-Step '检查' { node --test }
  Invoke-Step '生成' { node site.mjs build }

  $id = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss')
  $archive = Join-Path $env:TEMP "junrei-$id.tgz"
  try {
    Invoke-Step '打包' { & $Tar -czf $archive -C dist . }
    Invoke-Step '上传' { scp -q $archive "${SshHost}:/tmp/junrei-$id.tgz" }
    Invoke-Step '上线' { ssh $SshHost "bash $RemoteScript activate /tmp/junrei-$id.tgz $id" }
  }
  finally {
    Remove-Item $archive -ErrorAction SilentlyContinue
  }
  Write-Host "已发布：https://afunnypersonlol0.site/junrei_navi/" -ForegroundColor Green
}
finally {
  Pop-Location
}
