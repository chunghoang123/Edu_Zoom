param(
  [string]$AgoraAppId = $env:EDUROOM_AGORA_APP_ID,
  [string]$AgoraCert = $env:EDUROOM_AGORA_APP_CERTIFICATE
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

Write-Host "=== Khởi động EduRoom chia sẻ qua Mạng Nội Bộ (LAN) ===" -ForegroundColor Cyan

if (-not $AgoraAppId) {
  Write-Host "Lưu ý: Chưa đặt EDUROOM_AGORA_APP_ID trong biến môi trường (sẽ dùng chế độ dev nếu không truyền)." -ForegroundColor Yellow
}

$backendDir = Join-Path $PSScriptRoot "backend"
$jarPath = Join-Path $backendDir "target\eduroom-backend-0.0.1-SNAPSHOT.jar"

Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$backendDir'; `$env:EDUROOM_AGORA_APP_ID='$AgoraAppId'; `$env:EDUROOM_AGORA_APP_CERTIFICATE='$AgoraCert'; java -jar '$jarPath'"
Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$PSScriptRoot'; npm run dev"
Start-Process powershell -ArgumentList "-NoExit", "-Command", "Set-Location '$PSScriptRoot'; npm run lan:https"

$ips = Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notmatch "^127\.|^169\.254\." } | Select-Object -ExpandProperty IPAddress
Write-Host "`nĐã mở 3 dịch vụ (Backend 8080, Vite HTTP 5173, LAN HTTPS 5443)!" -ForegroundColor Green
foreach ($ip in $ips) {
  Write-Host "  - Máy khác cùng mạng mở (có Camera/Mic/Share màn): https://$($ip):5443" -ForegroundColor Green
}
