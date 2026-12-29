$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

python -c "import PyInstaller" 2>$null
if ($LASTEXITCODE -ne 0) {
  Write-Host "Đang cài PyInstaller..." -ForegroundColor Cyan
  python -m pip install pyinstaller -r requirements.txt
}

$publicDir = Resolve-Path (Join-Path $PSScriptRoot "..\public") -ErrorAction SilentlyContinue
if (-not $publicDir) {
  New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot "..\public") | Out-Null
  $publicDir = Resolve-Path (Join-Path $PSScriptRoot "..\public")
}

try { Invoke-RestMethod -Uri "http://127.0.0.1:18765/quit" -Method Post -TimeoutSec 1 | Out-Null } catch {}
Start-Sleep -Milliseconds 300
Stop-Process -Name "EduZoomHelper" -Force -ErrorAction SilentlyContinue

python -m PyInstaller --noconfirm --onefile --noconsole --name EduZoomHelper --distpath $publicDir --workpath ".\build" eduzoom_helper.py

Write-Host "`nĐã đóng gói thành công: $(Join-Path $publicDir 'EduZoomHelper.exe')" -ForegroundColor Green
