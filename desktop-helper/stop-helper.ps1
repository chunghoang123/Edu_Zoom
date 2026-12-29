$ErrorActionPreference = "SilentlyContinue"
Set-Location $PSScriptRoot

python eduzoom_helper.py --quit 2>$null
Start-Sleep -Milliseconds 300

Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -match "eduzoom_helper\.py" } | ForEach-Object {
  Stop-Process -Id $_.ProcessId -Force
  Write-Host "Đã đóng EduZoom Helper (PID $($_.ProcessId))" -ForegroundColor Green
}
Write-Host "Hoàn tất đóng EduZoom Helper." -ForegroundColor Cyan
