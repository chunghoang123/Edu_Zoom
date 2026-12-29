param(
  [string]$BackendUrl = "http://localhost:8080",
  [int]$SessionId = 1,
  [string]$Email = "student01@eduroom.vn"
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

python -c "import websocket" 2>$null
if ($LASTEXITCODE -ne 0) {
  Write-Host "Đang cài thư viện websocket-client..." -ForegroundColor Cyan
  python -m pip install -r requirements.txt
}

python eduzoom_helper.py --backend $BackendUrl --session-id $SessionId --email $Email
