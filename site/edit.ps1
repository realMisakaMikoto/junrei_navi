<#
.SYNOPSIS
  在浏览器里改介绍页的文案。点一句话就能改，自动存进 content.json；按 Ctrl+C 结束。
#>
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
  if (-not (Test-Path node_modules)) { npm ci --ignore-scripts --no-audit --no-fund }
  Start-Process 'http://localhost:4173'
  node site.mjs edit
}
finally {
  Pop-Location
}
