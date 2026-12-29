# 发行流水线主动同步开发实时看板：使用管理后台签发的长效账号令牌（scope=dev-board:sync），
# 不依赖会过期的 JWT。未配置 Secret 或同步失败都只发 warning，不阻断发行。
param(
  [string]$Endpoint = 'https://admin.sql-visualizer.jvtools.cn/api/v1/admin/dev-board/sync'
)

$ErrorActionPreference = 'Stop'
$token = $env:DEV_BOARD_SYNC_TOKEN
if (-not $token) {
  Write-Host '::warning::未配置 DEV_BOARD_SYNC_TOKEN 仓库 Secret，跳过开发看板同步'
  exit 0
}
try {
  $resp = Invoke-RestMethod -Method Post -Uri $Endpoint `
    -Headers @{ Authorization = "Bearer $token" } -TimeoutSec 45
  Write-Host "开发看板同步完成：code=$($resp.code) generatedAt=$($resp.data.generatedAt) calls=$($resp.data.calls)"
} catch {
  Write-Host "::warning::开发看板同步失败（不阻断发行）：$($_.Exception.Message)"
}
